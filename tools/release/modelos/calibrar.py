"""Estatística das entradas de cada camada do Parakeet v3 int8. As falas de calibração nunca são as da prova.
Uso: calibrar.py ENCODER_INT8 PASTA_H PASTA_DE_WAV:QUANTAS ..."""
import glob,sys,numpy as np,onnx,onnxruntime as ort,soundfile as sf,kaldi_native_fbank as k
import gc,os
src,PH=sys.argv[1:3]; m=onnx.load(src); g=m.graph; P={o:n for n in g.node for o in n.output}
xs=sorted({P[n.input[0]].input[0]:n.op_type for n in g.node if n.op_type in('MatMulInteger','ConvInteger')}.items())
print([ (i.name,[d.dim_param or d.dim_value for d in i.type.tensor_type.shape.dim]) for i in g.input]); have={o.name for o in g.output}
for x,_ in xs: 
    if x not in have: g.output.append(onnx.helper.make_tensor_value_info(x,1,None))
os.makedirs(PH,exist_ok=True); so=ort.SessionOptions(); so.intra_op_num_threads=4; so.log_severity_level=3; onnx.save(m,PH+'/cal.onnx'); m=None; g=None; P=None; gc.collect(); s=ort.InferenceSession(PH+'/cal.onnx',so)
F=[]
for p in sys.argv[3:]:
    d,n=p.rsplit(':',1); x=sorted(glob.glob(d+'/**/*.wav',recursive=True)); F+=x[::max(1,len(x)//int(n))][:int(n)]
H={}; nfr=0
for f in F:
    try: a,sr=sf.read(f,dtype='float32')
    except Exception: continue
    assert sr==16000; a=a[:16000*12]
    o=k.FbankOptions(); o.frame_opts.dither=0; o.frame_opts.snip_edges=False; o.frame_opts.remove_dc_offset=False; o.frame_opts.window_type='hann'; o.frame_opts.preemph_coeff=.97; o.frame_opts.round_to_power_of_two=True; o.mel_opts.num_bins=128; o.mel_opts.low_freq=0; o.mel_opts.is_librosa=True
    b=k.OnlineFbank(o); b.accept_waveform(16000,a.tolist()); b.input_finished(); X=np.stack([b.get_frame(i) for i in range(b.num_frames_ready)]); X=(X-X.mean(0))/(X.std(0)+1e-5)
    r=s.run([x for x,_ in xs],{s.get_inputs()[0].name:X.T[None].astype(np.float32),s.get_inputs()[1].name:np.array([len(X)],np.int64)})
    for (x,t),v in zip(xs,r):
        v=v[0].T if t=='ConvInteger' else v.reshape(-1,v.shape[-1])
        if v.shape[0]>4000: v=v[:4000]
        h=v.T@v
        if x in H: H[x]+=h
        else: H[x]=h
    nfr+=r[0].shape[1]
print(len(F),'falas',len(H),'entradas'); os.remove(PH+'/cal.onnx')
for i,(x,_) in enumerate(xs): np.save(PH+'/%d.npy'%i,H[x])
open(PH+'/nomes','w').write('\n'.join(x for x,_ in xs))
