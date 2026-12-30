"""Mais vozes de treino com licença livre: misturas de estilos do Kokoro (Apache-2.0), só entre as vozes de treino."""
import sys;part=int(sys.argv[1]);n=int(sys.argv[2]);sys.argv=['gen','nada']
exec(open('work/gen.py').read().split("J=[] # split")[0])
import random;R=random.Random(100+part);near=ph(NEAR+SENT);E=Kokoro();rest=[v for v in range(54) if v not in KT+KA];A=[];M=[];pos=0
base=E.v.copy()
for i in range(n):
    a,b=R.sample(rest,2);w=R.uniform(.25,.75);E.v[0]=base[a]*w+base[b]*(1-w)
    if R.random()<.6: k='nome';nm=NAMES[i%5];t=(R.choice(PREF) if R.random()<.2 else '')+R.choice(PT[nm])+R.choice('.!,')
    else: k='neg';nm='';t=R.choice(near)+'.'
    s=R.uniform(.8,1.3)
    try:x=trim(E(t,0,s))
    except Exception:continue
    x=x/np.abs(x).max()*.7;M.append(dict(split='train',kind=k,name=nm,text=t,voice=f'mix{part}',speed=s,at=pos,n=len(x)));A.append((x*32767).astype(np.int16));pos+=len(x)
    if i%200==0: print(i,round(time.time()-t0) if 't0' in globals() else 0,flush=True)
    t0=globals().get('t0',time.time())
np.save(f'tts/mix{part}.npy',np.concatenate(A));json.dump(M,open(f'tts/mix{part}.json','w'),ensure_ascii=False);print('fim',len(M))
