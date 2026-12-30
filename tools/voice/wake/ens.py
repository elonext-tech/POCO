"""Junta redes treinadas em separado numa só: blocos lado a lado, média das respostas antes da sigmoide."""
import sys,pickle,numpy as np
N=[pickle.load(open(f'work/heads-{t}.pkl','rb')) for t in sys.argv[2:]];W=N[0][3];mu,sd=N[0][1],N[0][2];P=[]
for p,m,s,_,_ in N:
    p=[x.astype(np.float64).copy() for x in p];p[1]+=((mu-m)/s)@p[0];p[0]*=(sd/s)[:,None];p[-2]/=len(N);p[-1]/=len(N);P.append(p)
def diag(L):
    o=np.zeros((sum(a.shape[0] for a in L),sum(a.shape[1] for a in L)));i=j=0
    for a in L: o[i:i+a.shape[0],j:j+a.shape[1]]=a;i+=a.shape[0];j+=a.shape[1]
    return o
q=[np.concatenate([p[0] for p in P],1),np.concatenate([p[1] for p in P]),diag([p[2] for p in P]),np.concatenate([p[3] for p in P]),np.concatenate([p[4] for p in P]),sum(p[5] for p in P)]
q=[x.astype(np.float32) for x in q];pickle.dump((q,mu,sd,W,[q[0].shape[1],q[2].shape[1]]),open(f'work/heads-{sys.argv[1]}.pkl','wb'))
