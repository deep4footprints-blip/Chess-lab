"""How good are the phone-sized networks on real games? One position from each of N rated Lichess
games (average rating about 1600): does the model name the move that was played, and how close are
its win/draw/loss chances to what happened?"""
import csv, json, random, sys
from pathlib import Path
import chess, numpy as np
from export import TMP, dsc_index, dsc_inputs, maia_index, maia_inputs, read, run, session

out, n = Path(sys.argv[1]), int(sys.argv[3])
random.seed(11)
rows = [r for r in csv.DictReader(open(sys.argv[2])) if r["rated"] == "TRUE" and int(r["turns"]) >= 12]
rows = list({r["game_id"]: r for r in rows}.values()); random.shuffle(rows)
items, played, res = [], [], []
for r in rows[:n]:
    mv = r["moves"].split(); k = random.randint(8, max(8, len(mv) - 2)); b = chess.Board()
    try:
        for m in mv[:k]: b.push_san(m)
        p = b.parse_san(mv[k]).uci()
    except Exception: continue
    items.append((b, int(r["white_rating"]), int(r["black_rating"]))); played.append(p)
    res.append({"white": 0, "draw": 1, "black": 2}[r["winner"]])
res = np.array(res); E = {}; keep = {}
base = np.bincount(res, minlength=3) / len(res)
E["base_rate_logloss"] = float(-np.log(base[res]).mean())
d = np.array([(w - k) / 400 for _, w, k in items])
for tag, path, feedf, idx in (("players_phone", out / "players.onnx", maia_inputs, maia_index),
                              ("players_fp32", TMP / "players-fp32.onnx", maia_inputs, maia_index),
                              ("masters_phone", out / "masters.onnx", dsc_inputs, dsc_index),
                              ("masters_fp32", TMP / "masters-fp32.onnx", dsc_inputs, dsc_index)):
    P, V = run(session(path), feedf(items), 1); t1 = t3 = 0; W = []
    for i, (b, _, _) in enumerate(items):
        p, v = read(b, P[i], V[i], idx); o = sorted(p, key=p.get, reverse=True)
        t1 += o[0] == played[i]; t3 += played[i] in o[:3]; W.append(v if b.turn else v[::-1])
    W = np.array(W); keep[tag] = W
    if tag.replace("phone", "fp32") in keep or tag.replace("fp32", "phone") in keep:
        o = tag.replace("phone", "fp32") if "phone" in tag else tag.replace("fp32", "phone")
        if o in keep: print("odds moved by shrinking:", tag, "mean", np.abs(W - keep[o]).max(1).mean().round(4), "p95", np.quantile(np.abs(W - keep[o]).max(1), .95).round(4))
    c = np.clip(W, 1e-3, 1); c /= c.sum(1, keepdims=True)
    cal = []
    for a, z in zip(np.arange(0, 1, .1), np.arange(.1, 1.01, .1)):
        m = (W >= a) & (W < z + 1e-9); hit = np.stack([res == j for j in range(3)], 1)
        if m.sum() > 20: cal.append([round(float(W[m].mean()), 3), round(float(hit[m].mean()), 3), int(m.sum())])
    E[tag] = dict(n=len(items), top1=t1 / len(items), top3=t3 / len(items), wdl_logloss=float(-np.log(c[np.arange(len(res)), res]).mean()),
                  mean_wdl=W.mean(0).round(3).tolist(), actual_wdl=base.round(3).tolist(), calibration_pred_actual_n=cal)
    print(tag, json.dumps(E[tag]), flush=True)
(out / "evaluation.json").write_text(json.dumps(E, indent=1)); print("base", E["base_rate_logloss"])
