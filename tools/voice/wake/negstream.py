"""Fala alheia corrida em vetores, limpa e com ruído b a 10 dB: cv dev (ajuste), cv test + FLEURS (teste)."""
import sys,json,numpy as np,glob,soundfile as sf
sys.path.insert(0,'work')
from feat import *;from evalwake import NB,srms
p=sys.argv[1];s=session(threads=1);d=np.load(f'cv/{p}.npy',mmap_mode='r');M=[m for m in json.load(open(f'cv/{p}.json')) if not m['named']]
A=[(d[m['at']:m['at']+m['n']],'cv:'+m['id']) for m in M]
if p=='test': A+=[(sf.read(f,dtype='int16')[0],'fl:'+f.split('/')[-1]) for f in sorted(glob.glob('voz/multi/pt_br/**/*.wav',recursive=True))]
for tag in ('limpo','10db'):
    V=[];I=[]
    for i in range(0,len(A),10):
        g=A[i:i+10];x=np.concatenate([a for a,_ in g]).astype(np.float32)/32768
        if tag!='limpo':
            r=np.random.default_rng(i);k=np.resize(np.roll(NB,-int(r.integers(len(NB)))),len(x));x=np.clip(x+k*(srms(x)/np.sqrt((k**2).mean())/10**.5),-1,1)
        v=embed(s,x);V.append(v)
        ends=np.cumsum([len(a) for a,_ in g]);t=(np.arange(len(v))+1)*1280;I.append(np.minimum(np.searchsorted(ends,t),len(g)-1)+i)
    np.savez(f'work/neg-{p}-{tag}.npz',X=np.concatenate(V).astype(np.float16),L=np.array([len(v) for v in V]),I=np.concatenate(I));print(p,tag,sum(map(len,V))*.08/3600,flush=True)
json.dump([n for _,n in A],open(f'work/neg-{p}.json','w'))
