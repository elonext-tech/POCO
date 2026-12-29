"""Pesos float32 grandes do Supertonic viram int8 por canal com DequantizeLinear, o mesmo recurso que o modelo já usa.
Uso: enxugar_voz.py ENTRADA SAIDA"""
import sys, numpy as np, onnx
from onnx import numpy_helper as h, helper as H, TensorProto as T
src,dst=sys.argv[1:3]; m=onnx.load(src); g=m.graph; print(m.opset_import[0].version)
use={}
for n in g.node:
    for k,i in enumerate(n.input): use.setdefault(i,[]).append((n,k))
new=[]; init=[]; 
for t in list(g.initializer):
    if t.data_type!=1 or np.prod(t.dims)<32768 or len(t.dims)<2: init.append(t); continue
    n,k=use[t.name][0]; a=h.to_array(t); ax={'Conv':0,'Gather':0,'MatMul':a.ndim-1}.get(n.op_type)
    if ax is None or (n.op_type=='MatMul' and k!=1): print('fica',n.op_type,t.name,t.dims); init.append(t); continue
    red=tuple(i for i in range(a.ndim) if i!=ax); s=np.abs(a).max(axis=red); s=np.where(s==0,1,s)/127
    sh=[1]*a.ndim; sh[ax]=-1
    q=np.clip(np.round(a/s.reshape(sh)),-127,127).astype(np.int8)
    b=t.name; init+= [h.from_array(q,b+'_q8'),h.from_array(s.astype(np.float32),b+'_s8')]
    new.append(H.make_node('DequantizeLinear',[b+'_q8',b+'_s8'],[b],name=b+'_dq8',axis=ax))
del g.initializer[:]; g.initializer.extend(init); nodes=list(g.node); del g.node[:]; g.node.extend(new+nodes)
onnx.checker.check_model(m); onnx.save(m,dst); print(len(new))
