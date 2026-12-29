"""Parakeet v3 int8 -> blocos de 4 bits com M níveis por lado, com compensação de erro (GPTQ) e escalas numa grade.
Uso: quantizar.py ENCODER_INT8 PASTA_H SAIDA M_FF M_ATT M_CONV"""
import sys,time,numpy as np,onnx,os
os.environ.setdefault('OPENBLAS_NUM_THREADS','1')
from concurrent.futures import ProcessPoolExecutor
import multiprocessing as mp
from scipy.linalg import cholesky,cho_solve
from onnx import numpy_helper as h, helper as H
from threadpoolctl import threadpool_limits
threadpool_limits(1)
src,PH,dst,MF,MA,MC=*sys.argv[1:4],*map(int,sys.argv[4:7]); BL=32; GR=float(os.environ.get('GRADE','6'))
m=onnx.load(src); g=m.graph
I={t.name:t for t in g.initializer}; P={o:n for n in g.node for o in n.output}; U={}
for n in g.node:
    for i in n.input: U.setdefault(i,[]).append(n)
A=lambda n:h.to_array(I[n]); idx={x:i for i,x in enumerate(open(PH+'/nomes').read().split('\n'))}
drop=set(); reps={}; init=[]; by={}
for n in g.node:
    if n.op_type not in('MatMulInteger','ConvInteger'): continue
    dq=P[n.input[0]]; x=dq.input[0]; cast=U[n.output[0]][0]; mul=U[cast.output[0]][0]; sm=P[[i for i in mul.input if i!=cast.output[0]][0]]
    by.setdefault(x,[]).append((n,n.input[1],n.input[3],[i for i in sm.input if i in I][0],x,mul.output[0])); drop|={id(n),id(cast),id(mul),id(sm),id(dq)}
nd=list(g.node); ids={id(n):i for i,n in enumerate(nd)}
def escala(B,M):
    a=np.abs(B).max(1)+1e-9; bs=be=None
    for f in np.linspace(.4 if M<4 else .7,1,11 if M<4 else 5):
        s=np.exp2(np.round(np.log2(a*f/M)*GR)/GR); q=np.clip(np.round(B/s[:,None]),-M,M); e=((q*s[:,None]-B)**2).sum(1)
        if be is None: bs,be=s,e
        else: k=e<be; bs=np.where(k,s,bs); be=np.where(k,e,be)
    return bs.astype(np.float32)
def camada(kk):
    js=by[kk]
    R=[]; i0=idx[js[0][4]]; cu=PH+'/u%d.npy'%i0
    if os.path.exists(cu): u=np.load(cu)
    else:
        Hm=np.load(PH+'/%d.npy'%i0).astype(np.float64); K=len(Hm); d=np.diag(Hm).copy(); d0=d==0; Hm[d0,d0]=1; Hm[np.diag_indices(K)]+=.02*d.mean()+1e-8
        c=cholesky(Hm,lower=True,overwrite_a=True,check_finite=False); inv=cho_solve((c,True),np.eye(K),overwrite_b=True,check_finite=False); u=cholesky(inv,lower=False,overwrite_a=True,check_finite=False).astype(np.float32); del Hm,c,inv; np.save(cu,u)
    K=len(u)
    for n,w,zp,sc,x,out in js:
        W=(A(w).astype(np.float32)-A(zp).astype(np.float32))*A(sc); W=(W[:,:,0] if n.op_type=='ConvInteger' else W.T).copy(); N=W.shape[0]; assert W.shape[1]==K
        M=MC if 'conv' in n.name.split('/')[2] else MA if 'self_attn' in n.name else MF
        W0=W.copy(); Q=np.zeros((N,K),np.int8); S=np.zeros((N,K//BL),np.float32)
        for b in range(0,K,BL):
            s=escala(W[:,b:b+BL],M); S[:,b//BL]=s; Er=np.zeros((N,BL),np.float32)
            for i in range(b,b+BL):
                q=np.clip(np.round(W[:,i]/s),-M,M); Q[:,i]=q; e=(W[:,i]-q*s)/u[i,i]; Er[:,i-b]=e
                if i+1<b+BL: W[:,i+1:b+BL]-=np.outer(e,u[i,i+1:b+BL])
            if b+BL<K: W[:,b+BL:]-=Er@u[b:b+BL,b+BL:]
        v=(Q+8).astype(np.uint8).reshape(N,K//BL,BL); R.append((ids[id(n)],x,out,v[...,0::2]|(v[...,1::2]<<4),S,K,N))
    return R
t=time.time(); done=0
with ProcessPoolExecutor(4,mp_context=mp.get_context('fork')) as ex:
    for R in ex.map(camada,sorted(by,key=lambda k:-I[by[k][0][1]].dims[0])):
        for q0,x,out,pk,s,K,N in R:
            n=nd[q0]
            done+=1; print(done,'%.0f'%(time.time()-t),file=sys.stderr) if done%20==0 else None
            b=n.name.strip('/').replace('/','.'); init+=[h.from_array(pk,b+'_Q'),h.from_array(s,b+'_S')]
            conv=n.op_type=='ConvInteger'; i,o=(b+'_ti',b+'_to') if conv else (x,out); L=[]
            if conv: L.append(H.make_node('Transpose',[x],[i],name=b+'_t1',perm=[0,2,1]))
            L.append(H.make_node('MatMulNBits',[i,b+'_Q',b+'_S'],[o],name=b,domain='com.microsoft',K=K,N=N,bits=4,block_size=BL,accuracy_level=4))
            if conv: L.append(H.make_node('Transpose',[o],[out],name=b+'_t2',perm=[0,2,1]))
            reps[id(n)]=L
print('%.0f s'%(time.time()-t))
nodes=[]
for n in g.node:
    if id(n) in reps: nodes+=reps[id(n)]
    elif id(n) not in drop: nodes.append(n)
NP=1250; ok=0
for n in nodes:
    if n.op_type!='Constant': continue
    a=n.attribute[0]
    if list(a.t.dims)==[1,9999,1024]: a.t.CopyFrom(h.from_array(h.to_array(a.t)[:,5000-NP:5000+NP-1].copy(),a.t.name)); ok+=1
    elif n.name.startswith('/pos_enc') and a.t.data_type==7 and h.to_array(a.t).tolist()==5000: a.t.CopyFrom(h.from_array(np.array(NP,dtype=np.int64),a.t.name)); ok+=1
assert ok==3,ok
used={i for n in nodes for i in n.input}; keep=[t for t in g.initializer if t.name in used]
del g.node[:]; g.node.extend(nodes); del g.initializer[:]; g.initializer.extend(keep+init)
m.opset_import.append(H.make_opsetid('com.microsoft',1)); onnx.save(m,dst); print('fim')
