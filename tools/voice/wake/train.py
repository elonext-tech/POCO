"""MLP pequena em numpy: W vetores de 96 -> escondidas -> 5 saídas sigmoides. Limiar só no conjunto de ajuste."""
import numpy as np,sys,time
sys.path.insert(0,'work')
from lists import NAMES
class Net:
    def __init__(s,sz,rng):
        s.p=[]
        for a,b in zip(sz[:-1],sz[1:]): s.p+=[(rng.standard_normal((a,b))*np.sqrt(2/a)).astype(np.float32),np.zeros(b,np.float32)]
        s.p[-1][:]=-3; s.m=[np.zeros_like(x) for x in s.p];s.v=[np.zeros_like(x) for x in s.p];s.t=0
    def fwd(s,x,drop=0,rng=None):
        s.a=[x];s.d=[]
        n=len(s.p)//2
        for i in range(n):
            z=s.a[-1]@s.p[2*i]+s.p[2*i+1]
            if i<n-1:
                z=np.maximum(z,0)
                if drop: k=(rng.random(z.shape,dtype=np.float32)>drop)/(1-drop);z=z*k.astype(np.float32)
            s.a.append(z)
        return z
    def step(s,g,lr,wd=1e-4):
        n=len(s.p)//2;G=[None]*len(s.p)
        for i in range(n-1,-1,-1):
            G[2*i]=s.a[i].T@g;G[2*i+1]=g.sum(0)
            if i: g=(g@s.p[2*i].T)*(s.a[i]!=0)
        s.t+=1
        for k,(p,q) in enumerate(zip(s.p,G)):
            s.m[k]+=.1*(q-s.m[k]);s.v[k]+=.001*(q*q-s.v[k])
            p-=lr*(s.m[k]/(1-.9**s.t)/(np.sqrt(s.v[k]/(1-.999**s.t))+1e-8)+(wd*p if p.ndim==2 else 0))
def windows(L,W):
    """índice do último quadro de cada janela completa dentro de um trecho"""
    o=[];p=0
    for n in L:
        if n>=W:o.append(np.arange(p+W-1,p+n))
        p+=n
    return np.concatenate(o)
def gather(X,i,W): return X[i[:,None]+np.arange(-W+1,1)].reshape(len(i),-1)
def sig(z): return 1/(1+np.exp(-z))
def predict(net,X,i,W,mu,sd):
    return np.concatenate([net.fwd((gather(X,i[k:k+8192],W)-mu)/sd) for k in range(0,len(i),8192)])
def fit(P,YP,N,LP,LN,W,hid,steps,seed=1,neg_weight=2.,lr=1e-3,drop=.2,log=print):
    """P/YP trechos com rótulo; N fala alheia corrida. Metade do lote negativo vem dos mais difíceis."""
    rng=np.random.default_rng(seed);ip=windows(LP,W);yp=YP[ip];pos=ip[yp>0];neg0=ip[yp==0];ineg=windows(LN,W)
    s=np.concatenate([P[rng.choice(len(P),60000)],N[rng.choice(len(N),60000)]]);mu=np.tile(s.mean(0),W).astype(np.float32);sd=np.tile(s.std(0)+1e-3,W).astype(np.float32)
    net=Net([W*96]+hid+[len(NAMES)],rng);hardN=ineg;hard0=neg0;B=256;t=time.time()
    by=[pos[YP[pos]==k+1] for k in range(len(NAMES))];log('positivos',[len(b) for b in by],'neg',len(neg0),len(ineg))
    for st in range(steps):
        if st in (steps//5,steps*2//5,steps*3//5,steps*4//5):
            c=rng.choice(ineg,min(len(ineg),400000),replace=False);z=predict(net,N,c,W,mu,sd).max(1);hardN=c[np.argsort(-z)[:12000]]
            z=predict(net,P,neg0,W,mu,sd).max(1);hard0=neg0[np.argsort(-z)[:12000]];log(st,round(time.time()-t),'mais altos',np.sort(sig(z))[-3:])
        a=np.concatenate([rng.choice(b,B//5) for b in by]);b=np.concatenate([rng.choice(neg0,B//2),rng.choice(hard0,B//2)]);c=np.concatenate([rng.choice(ineg,B),rng.choice(hardN,B//2)])
        x=np.concatenate([gather(P,a,W),gather(P,b,W),gather(N,c,W)]);x=(x-mu)/sd
        x+=rng.standard_normal(x.shape,dtype=np.float32)*.1
        y=np.zeros((len(x),len(NAMES)),np.float32);y[np.arange(len(a)),YP[a]-1]=1
        w=np.ones(len(x),np.float32);w[len(a):]=neg_weight
        z=net.fwd(x,drop,rng);g=(sig(z)-y)*w[:,None]/len(x)*2
        net.step(g,lr*min(1,st/200)*(.5*(1+np.cos(np.pi*st/steps))+.02))
    return net,mu,sd
