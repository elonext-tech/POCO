import sys,json,numpy as np,time,pickle
sys.path.insert(0,'work')
from train import *;from evalwake import *
hid=[int(x) for x in sys.argv[1].split(',')];W=int(sys.argv[2]);steps=int(sys.argv[3]);tag=sys.argv[4]
import os
FONTES=('super','kokoro','mix1','mix2')   # só licenças que permitem uso comercial
Q=[np.load(f'work/{k}-{e}.npz') for e in FONTES for k in ('train','train1') if os.path.exists(f'work/{k}-{e}.npz')];a={k:np.concatenate([q[k] for q in Q]) for k in ('X','Y','L')};n=np.load('work/negcv.npz');t=time.time()
net,mu,sd=fit(a['X'].astype(np.float32),a['Y'],n['X'].astype(np.float32),a['L'],n['L'],W,hid,steps,seed=int(sys.argv[5]) if len(sys.argv)>5 else 1)
print('treino s',round(time.time()-t));pickle.dump((net.p,mu,sd,W,hid),open(f'work/heads-{tag}.pkl','wb'))
