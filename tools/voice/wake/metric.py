"""Projeção de 64 números em que a mesma palavra dita por vozes diferentes cai perto. Aprende com palavras que NÃO são os nomes de teste."""
import sys,json,numpy as np,time
sys.path.insert(0,'work')
from feat import *;from train import *;from build import scene,TRN,load,pick,tone
W=10
def data(engines,reps,cvd,cvm,rng):
    s=session(threads=1);X=[];C=[];words={}
    def ctx():
        while 1:
            m=cvm[rng.integers(len(cvm))]
            if m['n']>24000 and not m['named']: return cvd[m['at']+3000:m['at']+m['n']-3000].astype(np.float32)/32768
    for e in engines:
        d,M=load(e)
        for m in M:
            if m['split']!='train' or m['n']>16000*1.3: continue
            w=m['name'] or m['text'].strip('.!');k=words.setdefault(w,len(words))
            for _ in range(reps if e!='libri' else 1):
                a,end=scene(tone(pick(d,m)),ctx,TRN);v=embed(s,a);f=end//1280+1
                for j in range(f,f+3):
                    if W-1<=j<len(v): X.append(v[j-W+1:j+1].ravel());C.append(k)
    return np.array(X,np.float32),np.array(C),words
class Proj(Net):
    pass
def train_metric(X,C,neg,dim=64,hid=192,steps=6000,seed=2):
    """softmax por cosseno (escala 16, folga 0,2) + classe 'nada' com fala alheia"""
    rng=np.random.default_rng(seed);k=C.max()+1;mu=np.tile(X.reshape(-1,96).mean(0),W);sd=np.tile(X.reshape(-1,96).std(0)+1e-3,W)
    net=Net([X.shape[1],hid,dim],rng);net.p[-1][:]=0;P=rng.standard_normal((dim,k)).astype(np.float32);mP=np.zeros_like(P);vP=np.zeros_like(P);by=[np.nonzero(C==c)[0] for c in range(k)];by=[(c,b) for c,b in enumerate(by) if len(b)>=6]
    for st in range(steps):
        cs=rng.integers(len(by),size=512);i=np.array([rng.choice(by[c][1]) for c in cs]);y=C[i];x=(X[i]-mu)/sd
        n=neg[rng.integers(len(neg),size=128)];x=np.concatenate([x,(n-mu)/sd]).astype(np.float32);x+=rng.standard_normal(x.shape,dtype=np.float32)*.1
        z=net.fwd(x,.1,rng);nz=np.linalg.norm(z,axis=1,keepdims=True)+1e-6;u=z/nz;nP=np.linalg.norm(P,axis=0,keepdims=True)+1e-6;Q=P/nP;c=u@Q
        S=16*c;S[np.arange(512),y]-=16*.2
        q=S-S.max(1,keepdims=True);q=np.exp(q);q/=q.sum(1,keepdims=True)
        g=q.copy();g[np.arange(512),y]-=1
        g[512:]=(sig(16*(c[512:]-.35)))*.05       # fala alheia longe de toda palavra
        g*=16/len(x)
        gu=g@Q.T;gz=(gu-(gu*u).sum(1,keepdims=True)*u)/nz
        gQ=u.T@g;gP=(gQ-(gQ*Q).sum(0,keepdims=True)*Q)/nP
        lr=1.5e-3*min(1,st/200)*(.5*(1+np.cos(np.pi*st/steps))+.02);net.step(gz.astype(np.float32),lr)
        mP+=.1*(gP-mP);vP+=.001*(gP*gP-vP);P-=lr*mP/(1-.9**(st+1))/(np.sqrt(vP/(1-.999**(st+1)))+1e-8)
        if st%1000==0: print(st,'acerto',(c[:512].argmax(1)==y).mean(),flush=True)
    return net,mu.astype(np.float32),sd.astype(np.float32)
def project(net,mu,sd,X):
    z=np.concatenate([net.fwd((X[i:i+8192]-mu)/sd) for i in range(0,len(X),8192)]);return z/(np.linalg.norm(z,axis=1,keepdims=True)+1e-9)
