"""Grava names.bin (formato EWK2, lido por WakeHeads.java) e o gabarito de paridade.
Uso: export.py <heads.pkl> <ev.json> <margem> <names.bin> <gabarito.tsv> nome,nome,... [os que podem agir sozinhos]"""
import sys,json,pickle,struct,numpy as np,os
sys.path.insert(0,os.path.dirname(os.path.abspath(__file__)))
from lists import NAMES;from feat import *;from train import Net,sig
SHOW={"elonext":"Elonext","nexus":"Nexus","jarvis":"Jarvis","assistente":"Assistente","it":"IT"}
p,mu,sd,W,hid=pickle.load(open(sys.argv[1],'rb'));th=json.load(open(sys.argv[2]))['th'];keep=sys.argv[6].split(',');alone=sys.argv[7].split(',') if len(sys.argv)>7 else []
ix=[NAMES.index(n) for n in keep];p=[x.astype(np.float32) for x in p];p[-2]=p[-2][:,ix];p[-1]=p[-1][ix]
q,qm,qs,coh=pickle.load(open('work/metric.pkl','rb'));q=[x.astype(np.float32) for x in q]
def net(f,p,m,s):
    f.write(struct.pack('>II',W,96)+m[:96].astype('>f4').tobytes()+s[:96].astype('>f4').tobytes()+struct.pack('>I',len(p)//2))
    for w,b in zip(p[::2],p[1::2]): f.write(struct.pack('>II',*w.shape)+w.astype('>f4').tobytes()+b.astype('>f4').tobytes())
with open(sys.argv[4],'wb') as f:
    f.write(struct.pack('>II',0x45574B32,len(ix)))
    for n,i in zip(keep,ix):
        b=SHOW[n].encode();f.write(struct.pack('>H',len(b))+b+struct.pack('>f?',th[i],n in alone))
    net(f,p,mu,sd);net(f,q,qm,qs);f.write(struct.pack('>fI',float(sys.argv[3]),len(coh))+np.round(coh*127).astype(np.int8).tobytes())
# som de conta: três tons que sobem, com silêncio no fim. O Java gera o mesmo.
i=np.arange(32000);x=(.2*np.sin(i*(.05+i*2e-6))+.1*np.sin(i*(.31-i*3e-6))).astype(np.float32);x[24000:]=0
v=embed(session(),x);a=Net([W*96]+hid+[len(ix)],np.random.default_rng(0));a.p=p;b=Net([W*96,q[0].shape[1],q[2].shape[1]],np.random.default_rng(0));b.p=q
w=v[10:20].reshape(1,-1);u=b.fwd((w-qm)/qs)[0];u/=np.linalg.norm(u);m=logmel(x)
z=a.fwd((w-mu)/sd)[0]
with open(sys.argv[5],'w') as f:
    f.write('# Gabarito feito em Python por tools/voice/wake/export.py\n')
    for n,r in (('mel50',m[50]),('mel197',m[197]),('som19',v[19]),('nomes',z),('palavra',u)): f.write(n+'\t'+' '.join('%.6g'%k for k in r)+'\n')
