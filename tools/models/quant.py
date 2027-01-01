import csv, random, time, re
import chess, numpy as np, onnx
from onnxruntime.quantization import QuantType, quantize_dynamic
from export import *
random.seed(3); rows=[r for r in csv.DictReader(open("/tmp/chess.csv")) if int(r["turns"])>20]; random.shuffle(rows); items=[]
for r in rows[:150]:
    b=chess.Board(); mv=r["moves"].split()
    try:
        for m in mv[:random.randint(6,len(mv)-2)]: b.push_san(m)
    except Exception: continue
    items.append((b,int(r["white_rating"]),int(r["black_rating"])))
for name,ff,idx in (("players",maia_inputs,maia_index),("masters",dsc_inputs,dsc_index)):
    big=TMP/f"{name}-fp32.onnx"; g=onnx.load(str(big)).graph; feed=ff(items)
    init={i.name:list(i.dims) for i in g.initializer}
    mm=[(n.name,[i for i in n.input if i in init]) for n in g.node if n.op_type=="MatMul"]
    mm=[(n,i[0],init[i[0]]) for n,i in mm if i]
    print(name,len(mm)); [print("  ",x) for x in mm[:14]+mm[-5:]]
    P,V=run(session(big),feed,1); ref=[read(b,P[i],V[i],idx) for i,(b,_,_) in enumerate(items)]
    small=lambda d: np.prod(d)<1.5e6
    wide=[n for n,_,d in mm if d==[2048,1024]]
    heads=[n for n,i,d in mm if not re.search("layers|blocks",n)]
    for tag,ex in (("all",[]),("no heads/small",heads+[n for n,_,d in mm if small(d)]),("no heads/small/fc2",heads+wide+[n for n,_,d in mm if small(d)])):
        for pc in (True,False):
            out=TMP/"v.onnx"; quantize_dynamic(str(big),str(out),op_types_to_quantize=["MatMul"],per_channel=pc,weight_type=QuantType.QUInt8,nodes_to_exclude=sorted(set(ex)),extra_options={"MatMulConstBOnly":True})
            s=session(out); t=time.time(); P,V=run(s,feed,1); ms=(time.time()-t)*1000/len(items)
            got=[read(b,P[i],V[i],idx) for i,(b,_,_) in enumerate(items)]
            w=np.array([np.abs(a[1]-c[1]).max() for a,c in zip(got,ref)]); m=np.array([max(abs(a[0][u]-c[0][u]) for u in c[0]) for a,c in zip(got,ref)])
            print(f"{name:8s} {tag:20s} perch={pc} {out.stat().st_size/1e6:.0f}MB {ms:.0f}ms  wdl mean {w.mean():.4f} p95 {np.quantile(w,.95):.4f} max {w.max():.4f} | move mean {m.mean():.4f} p95 {np.quantile(m,.95):.4f}",flush=True)
