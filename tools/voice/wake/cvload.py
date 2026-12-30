"""Common Voice pt em um .npy por divisão. Exclui textos com os nomes, clipes e locutores das listas finais do projeto."""
import csv,json,re,glob,tarfile,subprocess,sys,numpy as np,random,os
from concurrent.futures import ThreadPoolExecutor
D='tsv/';csv.field_size_limit(10**9)
part,hours=sys.argv[1],float(sys.argv[2])
fin=set()
for f in glob.glob('corpus-projeto/*final*.json'):
    for c in json.load(open(f)):
        for k in ('id','clipe'):
            if c.get(k): fin.add(c[k])
allr=[r for t in('dev','test','train') for r in csv.DictReader(open(D+t+'.tsv'),delimiter='\t',quoting=3)]
fspk={r['client_id'] for r in allr if r['path'][:-4] in fin}
mine=list(csv.DictReader(open(D+part+'.tsv'),delimiter='\t',quoting=3))
bad=re.compile(r'\b(elonext|nexus|jarvis|assistentes?|it|next)\b',re.I)
use={r['path']:r for r in mine if r['client_id'] not in fspk and not bad.search(r['sentence'])}
named={r['path']:r for r in mine if re.search(r'\bassistente\b',r['sentence'],re.I) and r['path'][:-4] not in fin}
print(part,len(mine),'usaveis',len(use),'locutores finais fora',len(fspk),flush=True)
import io,soundfile as sf,scipy.signal as ss
def dec(b):
    x,sr=sf.read(io.BytesIO(b),dtype='float32')
    if x.ndim>1:x=x[:,0]
    if sr!=16000: x=ss.resample_poly(x,1,sr//16000) if sr%16000==0 else ss.resample_poly(x,160,sr//100)
    return (np.clip(x,-1,1)*32767).astype(np.int16)
R=random.Random(5);K=sorted(use);R.shuffle(K)
# no maximo 40 clipes por locutor, para haver muitas vozes
cnt={};sel=[]
for k in K:
    c=use[k]['client_id'];cnt[c]=cnt.get(c,0)+1
    if cnt[c]<=(40 if part!='train' else 60): sel.append(k)
sel=set(sel[:int(hours*3600/3.9)])|set(named)
B={}
with tarfile.open(f'voz/cv/pt_{part}_0.tar') as t:
    for m in t:
        n=m.name.split('/')[-1]
        if n in sel: B[n]=t.extractfile(m).read()
A=[];M=[];pos=0;spk={}
if 1:
    for n,x in ((n,dec(b)) for n,b in B.items()):
        r=use.get(n) or named[n]
        if len(x)<8000: continue
        M.append(dict(id=n[:-4],text=r['sentence'],spk=spk.setdefault(r['client_id'],len(spk)),named=n in named,at=pos,n=len(x)));A.append(x);pos+=len(x)
B=None;import gc;gc.collect();A=np.concatenate(A);np.save(f'cv/{part}.npy',A) if part!='test' else 0;json.dump(M,open(f'cv/{part}.json','w'),ensure_ascii=False)
print(part,'horas',pos/16000/3600,'clipes',len(M),'locutores',len(spk),'com nome',sum(m['named'] for m in M))

if part=='test':
    sys.argv=['x','test'];np.load=(lambda o: lambda p,*a,**k: A if p=='cv/test.npy' else o(p,*a,**k))(np.load);exec(open('work/negstream.py').read())
