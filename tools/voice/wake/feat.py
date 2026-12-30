"""Mesmo cálculo que o Java faz: log-mel (400/160/512, 32 faixas de 60 a 3800 Hz) e um vetor de 96 a cada 80 ms."""
import numpy as np, onnxruntime as ort, os
HERE=os.path.dirname(os.path.abspath(__file__))
def _htk(n=257,sr=16000,lo=60.,hi=3800.,k=32):
    M=lambda f:1127*np.log1p(f/700.)
    f=np.linspace(0,sr/2,n)[1:];mf=M(f);e=np.linspace(M(lo),M(hi),k+2);W=np.zeros((n,k))
    for j in range(k): W[1:,j]=np.maximum(0,np.minimum((mf-e[j])/(e[j+1]-e[j]),(e[j+2]-mf)/(e[j+2]-e[j+1])))
    return W.astype(np.float32)
MEL=_htk();WIN=np.hanning(401)[:400].astype(np.float32)
def session(path=None,threads=1):
    o=ort.SessionOptions();o.intra_op_num_threads=threads;o.inter_op_num_threads=1
    return ort.InferenceSession(path or HERE+'/embed.onnx',o)
def logmel(x):
    n=(len(x)-400)//160+1
    if n<=0: return np.zeros((0,32),np.float32)
    out=[]
    for i in range(0,n,20000):
        k=min(n,i+20000)
        f=np.lib.stride_tricks.sliding_window_view(x[i*160:(k-1)*160+400],400)[::160]*WIN
        out.append(np.log(np.abs(np.fft.rfft(f,512)).astype(np.float32)@MEL+1e-3))
    return np.concatenate(out).astype(np.float32)
PAD=11120
def embed(s,x):
    """Vetor i termina na amostra (i+1)*1280."""
    m=logmel(np.concatenate([np.zeros(PAD,np.float32),x.astype(np.float32)]))
    n=len(x)//1280
    if n==0: return np.zeros((0,96),np.float32)
    m=m[:76+(n-1)*8]
    return s.run(None,{'mel':m[None,None]})[0]
