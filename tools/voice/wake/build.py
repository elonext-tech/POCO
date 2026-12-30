"""Vetores de treino e ajuste. Cada nome é posto num trecho de ~3 s com antes, depois, sala, volume e ruído sorteados."""
import sys,json,numpy as np,random,soundfile as sf,glob,scipy.signal as ss,time
sys.path.insert(0,'work')
from feat import *; from lists import NAMES
W=10; rng=np.random.default_rng(3)
def load(e): return np.load(f'tts/{e}.npy',mmap_mode='r'),json.load(open(f'tts/{e}.json'))
def pick(d,m): return d[m['at']:m['at']+m['n']].astype(np.float32)/32768
TRN=[sf.read(f,dtype='float32')[0] for f in sorted(glob.glob('noise/*.wav'))]+[sf.read('voz/corpus/noise/ruido-a.wav',dtype='float32')[0]]
def noise(n,pool):
    k=rng.integers(len(pool)+1)
    if k==len(pool):
        x=rng.standard_normal(n+64).astype(np.float32)
        return ss.lfilter([1],[1,-rng.uniform(0,.97)],x)[64:].astype(np.float32)
    z=pool[k];a=rng.integers(len(z)-n);return z[a:a+n]
def room(x):
    t=rng.uniform(.12,.6);n=int(t*16000);h=rng.standard_normal(n)*10**(-3*np.arange(n)/n);h[:int(rng.uniform(16,80))]=0
    h*=rng.uniform(.15,1.)/np.sqrt((h**2).sum());h[0]=1
    y=ss.fftconvolve(x,h)[:len(x)].astype(np.float32);return y
def filt(x):
    if rng.random()<.4:
        lo=rng.uniform(80,300);hi=rng.uniform(3400,7600);b=ss.butter(2,[lo,hi],'band',fs=16000,output='sos');x=ss.sosfilt(b,x).astype(np.float32)
    return x
def degrade(x,rms,pool,pclean=.3,lo=0,hi=25):
    if rng.random()<.5:x=room(x)
    x=filt(x)
    if rng.random()>pclean:
        z=noise(len(x),pool);x=x+z*(rms/10**(rng.uniform(lo,hi)/20)/(np.sqrt((z**2).mean())+1e-9))
    else: x=x+rng.standard_normal(len(x)).astype(np.float32)*10**(rng.uniform(-75,-55)/20)
    return np.clip(x*10**(rng.uniform(-24,3)/20),-1,1)
def tone(x):
    if rng.random()<.5: return x
    k=int(rng.integers(82,121));return ss.resample_poly(x,k,100).astype(np.float32)   # tom e formantes de outra pessoa
def srms(x):
    f=x[:len(x)//320*320].reshape(-1,320);p=(f**2).mean(1);return float(np.sqrt(p[p>=p.max()/1000].mean()))+1e-4
def scene(x,ctx,pool):
    """devolve áudio e amostra em que o nome termina"""
    g=lambda a,b:np.zeros(int(rng.uniform(a,b)*16000),np.float32)
    r=srms(x);sc=lambda y:y*min(30,r/srms(y))*10**(rng.uniform(-4,4)/20)
    pre=g(.3,1.4)
    if rng.random()<.3: pre=np.concatenate([sc(ctx()[-20000:]),g(.05,.6)])
    post=g(.5,.9)
    if rng.random()<(.45 if len(sys.argv)<4 else .7): post=np.concatenate([g(.0,.3) if rng.random()<.5 else g(.0,.06),sc(ctx()[:12000])])
    if len(post)<8000: post=np.concatenate([post,g(.5,.6)])
    y=np.concatenate([pre,x,post]);return degrade(y,r,pool),len(pre)+len(x)
if __name__=='__main__':
    s=session(threads=1);cvd=np.load('cv/train.npy',mmap_mode='r');cvm=json.load(open('cv/train.json'))
    def ctx_cv():
        while 1:
            m=cvm[rng.integers(len(cvm))]
            if m['n']>24000 and not m['named']: return cvd[m['at']+3000:m['at']+m['n']-3000].astype(np.float32)/32768
    import os;ALL=(('train',{'libri':2,'kokoro':4,'super':5}),('ajuste',{'libri':2,'kokoro':3,'super':3}))
    if len(sys.argv)>3: ALL=((sys.argv[1],{sys.argv[2]:int(sys.argv[3])}),)
    if sys.argv[1:2]==['neg']: ALL=()
    for split,reps in ALL:
        t=time.time()
        X=[];Y=[];S=[];t=time.time()   # X vetores corridos, Y rótulo por quadro (-1 ignora, 0 nada, 1.. nome), S fonte
        for e,k in reps.items():
            d,M=load(e);M=[m for m in M if m['split']==split];neg={}
            for m in M:
                if m['kind']=='neg': neg.setdefault(m['voice'],[]).append(m)
            for m in M:
                for _ in range(k if m['kind']=='nome' else 1):
                    ctx=lambda: (lambda c: pick(d,c))(neg[m['voice']][rng.integers(len(neg[m['voice']]))]) if rng.random()<.5 and m['voice'] in neg else ctx_cv()
                    x=tone(pick(d,m));a,end=scene(x,ctx,TRN);v=embed(s,a);y=np.zeros(len(v),np.int8)
                    ends=(np.arange(len(v))+1)*1280
                    if m['kind']=='nome':
                        r=ends-end;y[(r>-2400)&(r<9600)]=-1;y[(r>=0)&(r<3840)]=NAMES.index(m['name'])+1
                    y[:4]=-1 if rng.random()<.5 else y[:4]
                    X.append(v);Y.append(y);S.append(np.full(len(v),{'libri':0,'kokoro':1,'super':2}[e],np.int8))
            print(split,e,len(M),round(time.time()-t),flush=True)
        np.savez(f'work/{split}{"-"+sys.argv[2] if len(sys.argv)>1 else ""}.npz',X=np.concatenate(X).astype(np.float16),Y=np.concatenate(Y),S=np.concatenate(S),L=np.array([len(x) for x in X]))
    if len(sys.argv)>1 and sys.argv[1]!='neg': sys.exit()
    t=time.time()
    # fala alheia corrida: metade limpa, metade degradada
    out=[];L=[]
    for rep in range(2):
        for i in range(0,len(cvm),8):
            g=[m for m in cvm[i:i+8] if not m['named']]
            a=np.concatenate([cvd[m['at']:m['at']+m['n']].astype(np.float32)/32768 for m in g])
            if rep: a=degrade(a,srms(a),TRN,.1)
            v=embed(s,a);out.append(v);L.append(len(v))
        print('cv',rep,sum(L)*.08/3600,round(time.time()-t),flush=True)
    for z in TRN: v=embed(s,z*10**(rng.uniform(-10,10)/20));out.append(v);L.append(len(v))
    np.savez('work/negcv.npz',X=np.concatenate(out).astype(np.float16),L=np.array(L))
