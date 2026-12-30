"""Mede: acerto por nome e ruído em vozes que não treinaram, e falsos por hora em fala alheia. Tudo com os mesmos limiares."""
import sys,json,numpy as np,soundfile as sf
sys.path.insert(0,'work')
from feat import *; from lists import NAMES; from train import *
NB=sf.read('voz/corpus/noise/ruido-b.wav',dtype='float32')[0]
def srms(x):
    f=x[:len(x)//320*320].reshape(-1,320);p=(f**2).mean(1);return float(np.sqrt(p[p>=p.max()/1000].mean()))+1e-4
def smooth(q): # média de 2 quadros
    r=q.copy();r[1:]=(q[1:]+q[:-1])/2;return r
def scores(net,mu,sd,V,W):
    if len(V)<W: V=np.concatenate([np.repeat(V[:1],W-len(V),0),V])
    return smooth(sig(predict(net,V,np.arange(W-1,len(V)),W,mu,sd)))
def positives(split,engines,snrs=(None,20,10,5),kinds=('nome','frase'),noise=NB):
    """vetores por caso; 1,5 s de fundo antes e 1 s depois"""
    s=session(threads=1);out=[]
    for e in engines:
        d=np.load(f'tts/{e}.npy',mmap_mode='r')
        for i,m in enumerate(json.load(open(f'tts/{e}.json'))):
            if m['split']!=split or m['kind'] not in kinds or not m['name']: continue
            x=d[m['at']:m['at']+m['n']].astype(np.float32)/32768*.3;y=np.concatenate([np.zeros(24000,np.float32),x,np.zeros(16000,np.float32)])
            for snr in snrs:
                r=np.random.default_rng(i*7+(snr or 99));z=y+r.standard_normal(len(y)).astype(np.float32)*3e-4
                if snr is not None:
                    a=r.integers(len(noise)-len(y));n=noise[a:a+len(y)];z=y+n*(srms(x)/np.sqrt((n**2).mean())/10**(snr/20))
                out.append((m,snr,embed(s,np.clip(z,-1,1))))
    return out
def wilson(k,n,z=1.96):
    p=k/n;d=1+z*z/n;c=p+z*z/2/n;h=z*np.sqrt(p*(1-p)/n+z*z/4/n/n);return (c-h)/d,(c+h)/d
def events(q,th,gap=15):
    """disparos por nome com 1,2 s de descanso; vale o nome que mais passou do próprio limiar"""
    r=q/th if np.ndim(th) else q/th;b=r.max(1);h=[];last=-99
    for t in np.nonzero(b>=1)[0]:
        if t-last>gap: h.append((int(t),int(r[t].argmax())));last=t
    return h
