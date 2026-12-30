"""Limiares no ajuste (cv dev limpo + 10 dB), números no teste."""
import sys,json,numpy as np,pickle,os
show=print
sys.path.insert(0,'work')
from train import *;from evalwake import *
tag=sys.argv[1];target=float(sys.argv[2]) if len(sys.argv)>2 else .1;engs=sys.argv[3].split(',') if len(sys.argv)>3 else ['kokoro','super','piperpt']
p,mu,sd,W,hid=pickle.load(open(f'work/heads-{tag}.pkl','rb'));net=Net([len(p[0])]+hid+[5],np.random.default_rng(0));net.p=p
def neg(part,tg):
    z=np.load(f'work/neg-{part}-{tg}.npz');X=z['X'].astype(np.float32);o=[];q=0
    for l in z['L']: o.append(scores(net,mu,sd,X[q:q+l],W));q+=l
    return o,z['L'].sum()*.08/3600,z['I'],z['L']
D={t:neg('dev',t) for t in('limpo','10db')}
th=np.full(5,.5)
def count(o,k,t): return sum(len(events(q[:,k:k+1],t)) for q in o)
for k in range(5):
    h=sum(D[t][1] for t in D)
    c=np.concatenate([np.linspace(.3,.99,70),1-np.logspace(-2.05,-5,30)])
    for x in c:
        th[k]=x
        if sum(count(D[t][0],k,x) for t in D)/h<=target*(2 if NAMES[k]=='jarvis' else 1): break
print('limiares',dict(zip(NAMES,th.round(5))),'horas ajuste',round(h,1))
res={'th':th.tolist()}
for part in ('dev','test'):
    if not os.path.exists(f'work/neg-{part}-10db.npz'): continue
    for t in ('limpo','10db'):
        o,h,I,L=D[t] if part=='dev' else neg(part,t);ev=[];q=0
        for x,l in zip(o,L): ev+=[(int(I[q+min(i+0,l-1)]),i,k,float(x[i:i+3,k].max()),q) for i,k in events(x,th)];q+=l
        c=np.bincount([e[2] for e in ev],minlength=5);print(part,t,'h',round(h,2),'falsos/h',(c/h).round(2),'total',round(len(ev)/h,2));res[part+t]=ev
json.dump(res,open(f'work/ev-{tag}.json','w'),default=int)
from collections import defaultdict
R=defaultdict(lambda:[0,0]);wrong=0
for split,en in (('ajuste',['libri']),('test',[e for e in engs if e!='libri']),('testlibri',['libri'] if 'libri' in engs else [])):
    if not en: continue
    R.clear()
    for m,snr,v in positives(split,en):
        q=scores(net,mu,sd,v,W);h=[k for _,k in events(q,th)];ok=NAMES.index(m['name']) in h
        for key in ((m['name'],m['kind'],snr),(m['name'],m['voice'].split('-')[0],'x'),(m['name'],'todos',snr)): R[key][0]+=ok;R[key][1]+=1
    print('==',split,en)
    for n in NAMES:
        for kd in sorted({k[1] for k in R}):
            l=[f"{s}: {R[n,kd,s][0]}/{R[n,kd,s][1]}={100*R[n,kd,s][0]/R[n,kd,s][1]:.0f}%[{100*wilson(*R[n,kd,s])[0]:.0f}-{100*wilson(*R[n,kd,s])[1]:.0f}]" for s in (None,20,10,5,'x') if (n,kd,s) in R]
            if l: print(n,kd,' '.join(l))
