"""Cadastro por exemplos: 3 ou 5 tomadas limpas de uma voz; teste com as outras tomadas da MESMA voz + fala alheia."""
import sys,json,numpy as np,time,pickle,os
sys.path.insert(0,'work')
from feat import *;from train import *;from evalwake import *;from custom import *;import metric
engs=sys.argv[1].split(',');W=10
if not os.path.exists('work/metric.pkl') or 'treina' in sys.argv:
    rng=np.random.default_rng(4);cvd=np.load('cv/train.npy',mmap_mode='r');cvm=json.load(open('cv/train.json'))
    te=[e for e in('super','kokoro','mix1','mix2') if os.path.exists(f'tts/{e}.json')]
    X,C,wd=metric.data(te,4,cvd,cvm,rng);n=np.load('work/negcv.npz');nx=n['X'].astype(np.float32);i=rng.choice(windows(n['L'],W),40000,replace=False);neg=gather(nx,i,W)
    print('palavras',len(wd),X.shape,flush=True);net,mu,sd=metric.train_metric(X,C,neg);coh=metric.project(net,mu,sd,neg[:20000]);pickle.dump((net.p,mu,sd,coh),open('work/metric.pkl','wb'))
p,mu,sd,coh=pickle.load(open('work/metric.pkl','rb'));net=Net([W*96,p[0].shape[1],p[2].shape[1]],np.random.default_rng(0));net.p=p
def emb(V):
    i=np.arange(W-1,len(V));return metric.project(net,mu,sd,gather(V,i,W)),i
def stream(part,tag,hours):
    z=np.load(f'work/neg-{part}-{tag}.npz');X=z['X'].astype(np.float32);q=0;o=[]
    for l in z['L']:
        o.append(X[q:q+l]);q+=l
        if q*.08/3600>=hours: break
    return o,q*.08/3600
P=positives('test',engs,(None,10),('livre',));by={}
P=[p for p in P if p[0]['name']!='computador']
for m,snr,v in P: by.setdefault((m['voice'],m['name']),{}).setdefault(snr,[]).append((v,m['n'],m))
print('pares voz/nome',len(by))
N={}
for part in('dev','test'):
    if os.path.exists(f'work/neg-{part}-limpo.npz'):
        o,h=stream(part,'limpo',5);N[part]=([emb(x)[0] for x in o],h)
import scipy.signal as ss
AU={e:np.load(f'tts/{e}.npy',mmap_mode='r') for e in engs};SE=session()
def noisy(m):
    """a mesma tomada com chiado grave a 15 e a 8 dB, feito na hora; o Java faz igual"""
    if 'puro' in sys.argv: return []
    x=AU[m['voice'].split('-')[0]][m['at']:m['at']+m['n']].astype(np.float32)/32768*.3;y=np.concatenate([np.zeros(24000,np.float32),x,np.zeros(16000,np.float32)]);r=np.random.default_rng(5);o=[]
    for snr in (15,8):
        z=ss.lfilter([1],[1,-.9],r.standard_normal(len(y)));o.append(embed(SE,(y+z*(srms(x)/np.sqrt((z**2).mean())/10**(snr/20))).astype(np.float32)))
    return o
def lastf(n): return (24000+n)//1280+1   # primeiro quadro depois do fim
res={}
for K in (3,5):
    rows=[]
    for key,d in by.items():
        T=[];
        for v,n,m in d[None][:K]:
            f=lastf(n);t0=[emb(z)[0][f-(W-1):f-(W-1)+2].mean(0) for z in [v]+noisy(m)];T.append(norm(np.sum(t0,0)))
        T=norm(np.array(T));c=norm(T.mean(0));zc=coh@c;mu0,s0=zc.mean(),zc.std();top=np.sort(zc)[-20:].mean()
        self_=min((T@T.T)[np.triu_indices(K,1)]);t={}
        pos={s:[(emb(v)[0]@c).max() for v,n,_ in d[s][K:]] for s in d}
        neg={p:np.concatenate([ (x@c)[:,None] for x in N[p][0]]) for p in N}
        rows.append((key,self_,mu0,s0,top,pos,{p:(np.array([ (x@c).max() for x in N[p][0]]),[x@c for x in N[p][0]]) for p in N}))
    for rule,fn in (('coorte',lambda r,a:r[4]+a),):
        best=None
        for a in (np.linspace(.3,.95,66) if rule=='fixo' else np.linspace(-.1,.5,61) if rule=='coorte' else np.linspace(2,9,71)):
            fa=np.mean([sum(len(events(q[:,None],max(fn(r,a),1e-3))) for q in r[6]['dev'][1])/N['dev'][1] for r in rows[::3]])
            if fa<=.3: best=a;break
        if best is None: print(K,rule,'sem limiar');continue
        for part in N:
            fas=[sum(len(events(q[:,None],max(fn(r,best),1e-3))) for q in r[6][part][1])/N[part][1] for r in rows];res[K]=float(best);print(K,rule,round(float(best),3),part,'falsos/h por nome média',round(np.mean(fas),2),'pior',round(max(fas),2))
        print('   falsos/h teste por nome',{n:round(np.mean([f for f,r in zip(fas,rows) if r[0][1]==n]),2) for n in sorted({r[0][1] for r in rows})})
        for s in (None,10):
            g={}
            for r in rows:
                
                for x in r[5][s]:
                    for e in (r[0][0].split('-')[0],r[0][1],'total'): g.setdefault(e,[0,0]);g[e][0]+=int(x>=fn(r,best));g[e][1]+=1
            print('   acerto',s,{e:f'{a}/{b}={100*a/b:.0f}%' for e,(a,b) in g.items()},flush=True)
json.dump(res,open('work/margem.json','w'))
