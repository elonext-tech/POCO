import sys,json,random,numpy as np,onnxruntime as ort,time,os,scipy.signal as ss
sys.path.insert(0,'work')
from lists import *; from ph import ph
from math import gcd
eng=sys.argv[1]; R=random.Random(7+len(eng)); np.random.seed(11)
def so():
    o=ort.SessionOptions();o.intra_op_num_threads=1;o.inter_op_num_threads=1;return o
def r16(x,sr): g=gcd(sr,16000);return ss.resample_poly(x,16000//g,sr//g).astype(np.float32)
def trim(x,db=-38):
    f=len(x)//160;e=np.sqrt((x[:f*160].reshape(f,160)**2).mean(1)+1e-12);on=np.nonzero(20*np.log10(e/e.max())>db)[0]
    return x[max(0,on[0]-2)*160:(on[-1]+3)*160]
class Piper:
    def __init__(s,p,tok): s.s=ort.InferenceSession(p,so());s.t=tok;s.multi=len(s.s.get_inputs())==4
    def __call__(s,ipa,v,speed):
        ids=[1,0]
        for c in ipa:
            if c in s.t: ids+=[s.t[c],0]
        ids+=[2];f={'input':np.array([ids],np.int64),'input_lengths':np.array([len(ids)],np.int64),'scales':np.array([R.uniform(.33,.8),1/speed,R.uniform(.33,.9)],np.float32)}
        if s.multi:f['sid']=np.array([v],np.int64)
        return r16(s.s.run(None,f)[0].ravel(),22050)
def toks(p):
    t={}
    for l in open(p,encoding='utf8'):
        l=l.rstrip('\n');i=l.rfind(' ');t[l[:i]]=int(l[i+1:])
    return t
class Kokoro:
    def __init__(s):
        d='modelos/kokoro-82m-int8-v1.0.d/';s.s=ort.InferenceSession(d+'model.int8.onnx',so());s.t=toks(d+'tokens.txt');s.v=np.fromfile(d+'voices.bin',np.float32).reshape(54,-1,1,256)
    def __call__(s,ipa,v,speed):
        ids=[s.t[c] for c in ipa if c in s.t];f={'tokens':np.array([[0]+ids+[0]],np.int64),'style':s.v[v][len(ids)],'speed':np.array([speed],np.float32)}
        return r16(s.s.run(None,f)[0].ravel(),24000)
class Super:
    def __init__(s):
        import sherpa_onnx as so_;s.o=so_;m='modelos/supertonic-3-int8.d/'
        P={n:m+f for n,f in {"duration_predictor":"duration_predictor.int8.onnx","text_encoder":"text_encoder.int8.onnx","vector_estimator":"vector_estimator.int8.onnx","vocoder":"vocoder.int8.onnx","tts_json":"tts.json","unicode_indexer":"unicode_indexer.bin","voice_style":"voice.bin"}.items()}
        s.s=so_.OfflineTts(so_.OfflineTtsConfig(model=so_.OfflineTtsModelConfig(supertonic=so_.OfflineTtsSupertonicModelConfig(**P),num_threads=1)))
    def __call__(s,t,v,speed):
        c=s.o.GenerationConfig();c.sid=v;c.speed=speed;c.extra={"lang":"pt"};a=s.s.generate(t,c);return r16(np.array(a.samples,np.float32),a.sample_rate)
J=[] # split,kind,name,text,voice,speed
near=ph(NEAR+SENT);cmds=ph(CMD);sp=lambda:R.uniform(.8,1.3)
C=dict(zip(CUSTOM,CUSTOM.values()))
def test_jobs(voices,names,pre=True):
    for v in voices:
        for n in NAMES:
            for s in (.85,1.,1.2):
                J.append(('test','nome',n,R.choice(names[n])+('.' if eng!='super' else ''),v,s))
            for _ in range(2): J.append(('test','frase',n,(R.choice(names[n]).rstrip('.!')+', '+R.choice(CMD if eng=='super' else cmds)),v,1.))
        for n in list(CUSTOM)[:6]:
            for s in (.9,1.,1.1,.95,1.05,1.): J.append(('test','livre',n,n+'.' if eng=='super' else CUSTOM[n][0]+'.',v,s))
        for n in NAMES:
            for s in (.9,.95,1.05,1.1,1.): J.append(('test','cadastro',n,names[n][0]+('.' if eng!='super' else ''),v,s))
def tr(split,voices,names,k,kn,texts):
    for v in voices:
        for n in NAMES:
            for _ in range(k):
                p=R.choice(PREF) if R.random()<.2 and eng!='super' else ''
                J.append((split,'nome',n,p+R.choice(names[n])+(R.choice('.!,') if eng!='super' else ''),v,sp()))
        for _ in range(kn): J.append((split,'neg','',R.choice(texts)+'.',v,sp()))
if eng=='libri':
    c=json.load(open('dl/en_US-libritts_r-medium.onnx.json'));E=Piper('dl/en_US-libritts_r-medium.onnx',{k:x[0] for k,x in c['phoneme_id_map'].items()})
    tr('train',LTR,EN,2,7,near);tr('ajuste',LAJ,EN,1,5,near);tr('testlibri',LTE,EN,1,0,near)
elif eng=='kokoro':
    E=Kokoro();rest=[v for v in range(54) if v not in KT+KA]
    test_jobs(KT,PT);tr('ajuste',KA,PT,3,12,near);tr('train',rest,PT,5,22,near)
elif eng=='super':
    E=Super();test_jobs(ST,TXT);tr('ajuste',SA,TXT,6,40,NEAR+SENT);tr('train',[v for v in range(10) if v not in ST+SA],TXT,14,110,NEAR+SENT)
elif eng=='piperpt':
    Es=[Piper(f'modelos/piper-pt-br-{x}-medium.d/pt_BR-{x}-medium.onnx',toks(f'modelos/piper-pt-br-{x}-medium.d/tokens.txt')) for x in ('cadu','faber')]
    E=lambda t,v,s:Es[v](t,0,s);test_jobs([0,1],PT)
A=[];M=[];t0=time.time();pos=0;bad=0
if eng=='kokoro':
    a=[j for j in J if j[0]!='train'];b=[j for j in J if j[0]=='train'];R.shuffle(b);J=a+b
for i,(sl,k,n,t,v,s) in enumerate(J):
    if os.path.exists('STOP-'+eng): break
    try: x=trim(E(t,v,s))
    except Exception as e: bad+=1;print('falhou',t,v,e) if bad<5 else 0;continue
    x=x/np.abs(x).max()*.7
    M.append(dict(split=sl,kind=k,name=n,text=t,voice=f'{eng}-{v}',speed=s,at=pos,n=len(x)));A.append((x*32767).astype(np.int16));pos+=len(x)
    if i%200==0: print(eng,i,len(J),round(time.time()-t0),round(pos/16000),flush=True)
np.save(f'tts/{eng}.npy',np.concatenate(A));json.dump(M,open(f'tts/{eng}.json','w'),ensure_ascii=False);print(eng,'fim',len(M),bad,time.time()-t0)
