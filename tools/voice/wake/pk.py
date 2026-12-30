"""Caminho atual: Parakeet escreve, WakeWord procura o nome. Grava os textos para o Java julgar."""
import sys,json,numpy as np,time,sherpa_onnx,soundfile as sf,re,tarfile,io,scipy.signal as ss
sys.path.insert(0,'work');from evalwake import srms,NB
d='modelos/parakeet-v3-compacto.d/'
r=sherpa_onnx.OfflineRecognizer.from_transducer(encoder=d+'encoder.int8.onnx',decoder=d+'decoder.int8.onnx',joiner=d+'joiner.int8.onnx',tokens=d+'tokens.txt',model_type='nemo_transducer',num_threads=1)
def hear(x):
    s=r.create_stream();s.accept_waveform(16000,x);r.decode_stream(s);return s.result.text.replace('\t',' ').replace('\n',' ')
O=open('work/pk-%s.tsv'%sys.argv[1],'w');t=time.time();sec=0
if sys.argv[1]=='pos':
    for e in ('piperpt','super','kokoro'):
        A=np.load(f'tts/{e}.npy',mmap_mode='r')
        for i,m in enumerate(json.load(open(f'tts/{e}.json'))):
            if m['split']!='test' or m['kind'] not in('nome','frase'): continue
            x=A[m['at']:m['at']+m['n']].astype(np.float32)/32768*.3;y=np.concatenate([np.zeros(8000,np.float32),x,np.zeros(8000,np.float32)])
            for snr in (None,10):
                g=np.random.default_rng(i*7+(snr or 99));z=y+g.standard_normal(len(y)).astype(np.float32)*3e-4
                if snr: a=g.integers(len(NB)-len(y));n=NB[a:a+len(y)];z=y+n*(srms(x)/np.sqrt((n**2).mean())/10**(snr/20))
                sec+=len(z)/16000;O.write(f"{m['name']}\t{m['kind']}\t{snr}\t{e}\t{hear(z)}\n")
else:
    H=float(sys.argv[2]);M=[m for m in json.load(open('cv/test.json')) if not m['named']];R=np.random.default_rng(1).permutation(len(M));pick={};s=0
    for i in R:
        pick[M[i]['id']+'.mp3']=1;s+=M[i]['n']/16000
        if s>H*3600: break
    with tarfile.open('voz/cv/pt_test_0.tar') as T:
        for m in T:
            n=m.name.split('/')[-1]
            if n in pick:
                x,sr=sf.read(io.BytesIO(T.extractfile(m).read()),dtype='float32');x=ss.resample_poly(x,1,sr//16000) if sr%16000==0 else ss.resample_poly(x,160,sr//100)
                sec+=len(x)/16000;O.write(f"-\tfala\tNone\tcv\t{hear(x.astype(np.float32))}\n")
print(sys.argv,'audio s',sec,'cpu por s de audio',(time.time()-t)/sec)
