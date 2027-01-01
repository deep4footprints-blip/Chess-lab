"""Downloads the two human-move networks, exports them to ONNX, shrinks them to int8 and checks
that the small versions still say the same thing as the originals.

  players.onnx  Maia-3 79M   (CSSLab, AGPL-3.0)  human moves at a given Lichess rating
  masters.onnx  DSC-79M      (ChessDS, CC BY 4.0) the same kind of network, tuned on 2400+ classical games

Both read the last 8 positions and both players' ratings. Neither searches and neither sees an
engine evaluation. Output: one score per possible move, and [loss, draw, win] for the side to move.
"""
import hashlib, json, math, os, sys, time
from pathlib import Path

import chess
import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn.functional as F
from huggingface_hub import hf_hub_download
from onnxruntime.quantization import QuantType, quantize_dynamic
from onnx import TensorProto, helper, numpy_helper
from torch import nn

OUT = Path(sys.argv[1]); OUT.mkdir(parents=True, exist_ok=True)
TMP = Path("/tmp/onnx"); TMP.mkdir(exist_ok=True)
MAIA_SHA = "3fc6181d5db789b45a15305732148757ae74efa3e0028e81ba335b462dac45c2"
DSC_SHA = "883d7ec3b90c210ad9e2aa1b415db117955c8dded3e63ec45e464e8f89dfd233"


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


# ---------------------------------------------------------------- Maia-3, plain forward pass
class MaiaNet(nn.Module):
    """Same arithmetic as maia3.models.MAIA3Model, written without nn.MultiheadAttention so that the
    exported graph accepts any batch size."""

    def __init__(self, m):
        super().__init__()
        self.m = m
        self.heads = m.cfg.num_heads

    def attn(self, a, x):
        b = x.shape[0]
        y = a.sm1(x).reshape(b, -1) if a.sm1 is not None else x.mean(1)
        y = a.ln1(F.gelu(a.sm2(y)))
        y = a.ln2(F.gelu(a.sm3(y))).reshape(b, self.heads, a.gen_size)
        bias = torch.matmul(y, self.m.gab_shared_weight.t()).reshape(b, self.heads, 64, 64)
        d = x.shape[2] // self.heads
        w = a.mha.in_proj_weight
        q, k, v = [F.linear(x, p).reshape(b, 64, self.heads, d).transpose(1, 2) for p in w.chunk(3, 0)]
        s = torch.matmul(q, k.transpose(2, 3)) / math.sqrt(d) + bias
        o = torch.matmul(torch.softmax(s, -1), v).transpose(1, 2).reshape(b, 64, self.heads * d)
        return F.linear(o, a.mha.out_proj.weight)

    @staticmethod
    def rms(n, x):
        eps = n.eps if n.eps is not None else torch.finfo(torch.float32).eps
        return x * torch.rsqrt(x.pow(2).mean(-1, keepdim=True) + eps) * n.weight

    def elo(self, e):
        t = (torch.clamp(e, 0, 5000) / 5000).unsqueeze(1)
        return t * self.m.elo_embedding_low.weight + (1 - t) * self.m.elo_embedding_high.weight

    def forward(self, tokens, elo_self, elo_opp):
        m = self.m
        n = tokens.shape[0]
        e = torch.cat([self.elo(elo_self), self.elo(elo_opp)], -1).unsqueeze(1).expand(n, 64, 2 * m.cfg.dim_emb)
        x = m.token_projection(torch.cat([tokens, e], -1))
        for l in m.transformer.layers:
            x = self.rms(l.norm1, x + self.attn(l.self_attn, x))
            x = self.rms(l.norm2, x + l.linear2(F.gelu(l.linear1(x))))
        x = m.transformer.norm(x)
        f, t = m.proj_sq_from(x), m.proj_sq_to(x)
        r = math.sqrt(m.cfg.head_hid_dim)
        base = torch.matmul(f, t.transpose(1, 2)) / r
        promo = m.promo_bias_proj(t[:, 56:]) * r                       # (B, to file, qrbn)
        promo = base[:, 48:56, 56:].unsqueeze(-1) + promo.unsqueeze(1)  # (B, from file, to file, qrbn)
        h = m.last_ln(x.mean(1))
        return torch.cat([base.reshape(n, 4096), promo.reshape(n, 256)], 1), m.fc_value(F.relu(m.fc_value_hid(h)))


def load_maia():
    from types import SimpleNamespace
    from maia3.models import MAIA3Model
    from maia3.model_registry import resolve_model_spec
    spec = resolve_model_spec("79m")
    p = hf_hub_download(spec.repo_id, spec.checkpoint_filename)
    assert sha(p) == MAIA_SHA, "the published weights changed"
    ck = torch.load(p, map_location="cpu", weights_only=True)
    sd = ck.get("model_state_dict", ck.get("state_dict", ck)) if isinstance(ck, dict) else ck
    sd = {k.replace("module.", "").replace("_orig_mod.", "").replace("smolgen", "gab"): v.float() for k, v in sd.items()}
    m = MAIA3Model(SimpleNamespace(**spec.config)).eval()
    print("maia load:", m.load_state_dict(sd, strict=True))
    return m, MAIA_SHA


class DscNet(nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, tokens, elo_self, elo_opp, context):
        m = self.m
        cond = m.conditioning(elo_self, elo_opp, context[:, 0], context[:, 1], context[:, 2], context[:, 3])
        x = m.embed(tokens, cond)
        for b in m.blocks:
            x = b(x, m.gab_shared)
        x = m.ln_f(x)
        return m.policy(x), m.wdl(x)


def load_dsc():
    from chessds_dsc import DSC
    d = DSC.load("dsc-79m", device="cpu")
    d.model.eval()
    return d


# ---------------------------------------------------------------- inputs, straight from the authors' code
def maia_inputs(items):
    from maia3.dataset import tokenize_board
    T, S, O = [], [], []
    for b, we, be in items:
        boards, w = [b.copy()], b.copy()
        while len(boards) < 8 and w.move_stack:
            w.pop(); boards.append(w.copy())
        boards = boards[::-1]
        boards = [boards[0]] * (8 - len(boards)) + boards
        T.append(torch.cat([tokenize_board(x) for x in boards], 1).numpy())
        S.append(we if b.turn else be); O.append(be if b.turn else we)
    return dict(tokens=np.stack(T).astype(np.float32), elo_self=np.array(S, np.float32), elo_opp=np.array(O, np.float32))


def dsc_inputs(items):
    from chessds_dsc import encoding as enc
    T, S, O, C = [], [], [], []
    for b, we, be in items:
        h = enc.history_boards(b)
        T.append(enc.encode_position(h, repetition=enc.repetition_flags(b)))
        S.append(we if b.turn else be); O.append(be if b.turn else we)
        C.append([4, 1, 1, enc.hist_count_of(h)])  # classical, FIDE, over the board
    return dict(tokens=np.stack(T).astype(np.float32), elo_self=np.array(S, np.float32),
                elo_opp=np.array(O, np.float32), context=np.array(C, np.int64))


def maia_index(b, m):
    f, t = (m.from_square, m.to_square) if b.turn else (m.from_square ^ 56, m.to_square ^ 56)
    if m.promotion:
        return 4096 + 32 * (f & 7) + 4 * (t & 7) + {5: 0, 4: 1, 3: 2, 2: 3}[m.promotion]
    return f * 64 + t


def dsc_index(b, m):
    from chessds_dsc import encoding as enc
    return enc.move_index(m, b.turn)


def read(b, pol, val, index):
    ms = list(b.legal_moves)
    z = np.array([pol[index(b, m)] for m in ms], np.float64)
    p = np.exp(z - z.max()); p /= p.sum()
    v = np.exp(val - val.max()); v /= v.sum()
    return dict(zip([m.uci() for m in ms], p)), v[::-1]  # win, draw, loss of the mover


def session(p):
    o = ort.SessionOptions(); o.intra_op_num_threads = os.cpu_count()
    return ort.InferenceSession(str(p), o, providers=["CPUExecutionProvider"])


def run(s, feed, bs=8):
    n = len(feed["tokens"]); P, V = [], []
    for i in range(0, n, bs):
        a, b = s.run(None, {k: v[i:i + bs] for k, v in feed.items()}); P.append(a); V.append(b)
    return np.concatenate(P), np.concatenate(V)


LINES = [  # (name, UCI moves, white rating, black rating)
    ("start", "", 1500, 1500),
    ("open", "e2e4 e7e5 g1f3 b8c6 f1b5", 1600, 1550),
    ("wcc6", "e2e4 c7c5 g1f3 g7g6 d2d4 c5d4 d1d4 g8f6 e4e5 b8c6 d4a4 f6d5 c1d2 f8g7 b1c3 d5b6 a4f4 e8g8 e1c1 f7f6 e5f6 f8f6 f4g3 d7d5 d2e3", 2710, 2782),
    ("ep", "e2e4 g8f6 e4e5 d7d5", 1200, 1900),
    ("promo", "h2h4 g7g5 h4g5 h7h6 g5h6 a7a6 h6h7 a6a5", 1400, 1400),
    ("bpromo", "a2a3 h7h5 a3a4 h5h4 a4a5 h4h3 a5a6 h3g2 a6b7", 1400, 2000),
    ("repeat", "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1 f6g8", 1800, 1750),
    ("quiet", "d2d4 d7d5 c2c4 e7e6 b1c3 g8f6 c1g5 f8e7 e2e3 e8g8 g1f3 h7h6 g5h4", 2100, 2050),
]


def board_of(moves):
    b = chess.Board()
    for u in moves.split():
        b.push_uci(u)
    return b


def store_small(src, dst):
    """Weights are kept as 8-bit numbers with one scale per column and turned back into ordinary floats when
    the app loads the network; all arithmetic then runs at full precision. Same download size as int8
    arithmetic, slower, but without its error."""
    g = onnx.load(str(src)); keep = []
    nodes = []
    for t in g.graph.initializer:
        a = numpy_helper.to_array(t)
        if a.dtype != np.float32 or a.ndim != 2 or a.size < 50_000:
            keep.append(t); continue
        scale = np.maximum(np.abs(a).max(0, keepdims=True), 1e-12) / 127
        q = np.clip(np.round(a / scale), -127, 127).astype(np.int8)
        keep += [numpy_helper.from_array(q, t.name + "_q"), numpy_helper.from_array(scale.astype(np.float32), t.name + "_s")]
        nodes += [helper.make_node("Cast", [t.name + "_q"], [t.name + "_f"], to=TensorProto.FLOAT),
                  helper.make_node("Mul", [t.name + "_f", t.name + "_s"], [t.name])]
    old = list(g.graph.node); del g.graph.node[:]; g.graph.node.extend(nodes + old)
    del g.graph.initializer[:]; g.graph.initializer.extend(keep)
    onnx.checker.check_model(g); onnx.save(g, str(dst))


def main():
    print(next((l for l in open("/proc/cpuinfo") if "model name" in l), ""), "vnni" in open("/proc/cpuinfo").read())
    report, golden = {}, {}
    items = [(board_of(m), w, b) for _, m, w, b in LINES]
    for name in ("players", "masters"):
        if name == "players":
            m, h = load_maia()
            net, feed, index = MaiaNet(m).eval(), maia_inputs(items), maia_index
            with torch.no_grad():  # the authors' own forward pass is the reference
                a, v, _ = m(torch.tensor(feed["tokens"]), torch.tensor(feed["elo_self"]), torch.tensor(feed["elo_opp"]))
            ref = [read(b, a[i].double().numpy(), v[i].double().numpy(), index) for i, (b, _, _) in enumerate(items)]
        else:
            d = load_dsc(); h = DSC_SHA; net, feed, index = DscNet(d.model).eval(), dsc_inputs(items), dsc_index
            ref = []
            for b, w, k in items:
                p = d.predict(b, white_elo=w, black_elo=k)
                ref.append((p.moves, np.array(p.wdl)))
        big = TMP / f"{name}-fp32.onnx"
        names = list(feed)
        with torch.no_grad():
            torch.onnx.export(net, tuple(torch.tensor(feed[k][:2]) for k in names), str(big), input_names=names,
                              output_names=["policy", "wdl"], opset_version=17, do_constant_folding=True,
                              dynamic_axes={k: {0: "n"} for k in names + ["policy", "wdl"]}, dynamo=False)
        small = OUT / f"{name}.onnx"
        if name == "players":
            # 8-bit arithmetic: about 4x faster and within a point of the original. Unsigned weights, because with
            # signed ones x86 chips without VNNI overflow inside the multiply and the answers fall apart.
            quantize_dynamic(str(big), str(small), op_types_to_quantize=["MatMul"], per_channel=True,
                             weight_type=QuantType.QUInt8, extra_options={"MatMulConstBOnly": True})
        else:
            store_small(big, small)  # 8-bit arithmetic moved this one's win chances by up to 15 points
        r = dict(source_sha256=h, mb_fp32=big.stat().st_size / 1e6, mb_phone=small.stat().st_size / 1e6, sha256=sha(small))
        for tag, path in (("fp32", big), ("phone", small)):
            s = session(path); P, V = run(s, feed, 1)
            got = [read(b, P[i], V[i], index) for i, (b, _, _) in enumerate(items)]
            r[tag] = dict(
                max_move_diff=max(max(abs(g[0][u] - q[0][u]) for u in q[0]) for g, q in zip(got, ref)),
                max_wdl_diff=max(float(np.abs(g[1] - q[1]).max()) for g, q in zip(got, ref)),
                same_top=sum(max(g[0], key=g[0].get) == max(q[0], key=q[0].get) for g, q in zip(got, ref)))
            one = {k: v[2:3] for k, v in feed.items()}; s.run(None, one); t = time.time()
            for _ in range(5): s.run(None, one)
            r[tag]["ms"] = (time.time() - t) * 200
        assert r["phone"]["max_wdl_diff"] < (0.05 if name == "players" else 0.02) and r["phone"]["same_top"] >= len(items) - 1, r
        report[name] = r
        golden[name] = [dict(name=n, moves=mv, white=w, black=k,
                             top=[[u, round(float(x), 5)] for u, x in sorted(q[0].items(), key=lambda z: -z[1])[:5]],
                             wdl=[round(float(x), 5) for x in q[1]]) for (n, mv, w, k), q in zip(LINES, ref)]
        print(name, json.dumps(r, indent=1), flush=True)
    (OUT / "report.json").write_text(json.dumps(report, indent=1))
    (OUT / "golden.json").write_text(json.dumps(golden, indent=1))


if __name__ == "__main__":
    main()
