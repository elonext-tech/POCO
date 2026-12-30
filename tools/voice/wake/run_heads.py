import sys,json,numpy as np,time,pickle
sys.path.insert(0,'work')
from train import *;from evalwake import *
hid=[int(x) for x in sys.argv[1].split(',')];W=int(sys.argv[2]);steps=int(sys.argv[3]);tag=sys.argv[4]
import os
Q=[np.load(f) for f in ('work/train.npz','work/train-super.npz','work/train-kokoro.npz','work/train1-kokoro.npz','work/train1-super.npz') if os.path.exists(f)];a={k:np.concatenate([q[k] for q in Q]) for k in ('X','Y','L')};n=np.load('work/negcv.npz');t=time.time()
net,mu,sd=fit(a['X'].astype(np.float32),a['Y'],n['X'].astype(np.float32),a['L'],n['L'],W,hid,steps,seed=int(sys.argv[5]) if len(sys.argv)>5 else 1)
print('treino s',round(time.time()-t));pickle.dump((net.p,mu,sd,W,hid),open(f'work/heads-{tag}.pkl','wb'))
