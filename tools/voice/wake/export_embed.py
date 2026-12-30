import onnx,numpy as np,onnxruntime as ort
from onnx.utils import Extractor
from onnx import numpy_helper as h, shape_inference, helper, TensorProto
m=onnx.load('gse/model.onnx')
I={i.name:h.to_array(i) for i in m.graph.initializer}
mel=I['google.mel_matrix'];b=I['basis']
win=b[0,0]; print('win',win[:3],win[200],np.abs(win-np.hanning(401)[:400]).max(), np.abs(win-np.hanning(400)).max())
# formula HTK do tf.signal
def htk(n=257,sr=16000,lo=60.,hi=3800.,k=32):
    M=lambda f:1127*np.log1p(f/700.)
    f=np.linspace(0,sr/2,n)[1:];mf=M(f);e=np.linspace(M(lo),M(hi),k+2)
    W=np.zeros((n,k))
    for j in range(k): W[1:,j]=np.maximum(0,np.minimum((mf-e[j])/(e[j+1]-e[j]),(e[j+2]-mf)/(e[j+2]-e[j+1])))
    return W
for lo,hi in ((60,3800),(125,7500),(80,7600),(20,4000)): print(lo,hi,np.abs(htk(lo=lo,hi=hi)-mel).max())
nz=[(np.nonzero(mel[:,k])[0][[0,-1]]) for k in range(32)];print(nz[0],nz[-1])
m=shape_inference.infer_shapes(m)
g=Extractor(m).extract_model(['/Unsqueeze_1_output_0'],['embeddings'])
g.graph.input[0].type.CopyFrom(helper.make_tensor_type_proto(TensorProto.FLOAT,[1,1,'mel_frames',32]))
for n in g.graph.node:
    for i,x in enumerate(n.input):
        if x=='/Unsqueeze_1_output_0': n.input[i]='mel'
g.graph.input[0].name='mel'
del g.graph.value_info[:]
onnx.checker.check_model(g);onnx.save(g,'work/embed.onnx')
