import pickle,math,struct,collections,glob,os,symspellpy,sys,numpy as np
D=pickle.load(open('vocab.pkl','rb')); keep=D['keep']; disp=D['disp']; bad=D['bad']
SP=['<s>','<num>','<oov>']; words=SP+keep; ID={w:i for i,w in enumerate(words)}; N=len(words)
assert N<65536 and keep==sorted(keep)
sec=0; uni={}; bi=collections.defaultdict(dict); tri=collections.defaultdict(dict); quad=collections.defaultdict(dict)
for l in open('lm.arpa'):
    l=l.rstrip('\n')
    if l.startswith('\\') and l.endswith('grams:'): sec=int(l[1]); continue
    if not l or l[0]=='\\' or l.startswith('ngram'): continue
    p=l.split('\t'); 
    if sec==0: continue
    g=p[1].split(' '); lp=float(p[0])
    if '</s>' in g or '<unk>' in g: continue
    g=[ID[x] for x in g]
    if g[-1]<3: 
        if sec==1: uni[g[0]]=lp
        if g[-1]==1 and sec>1: pass
        else: continue
    if sec==1: uni[g[0]]=lp
    elif sec==2: bi[g[0]][g[1]]=lp
    elif sec==3: tri[(g[0],g[1])][g[2]]=lp
    elif sec==4: quad[(g[0],g[1],g[2])][g[3]]=lp
# unigram: blend KN with the broad web/subtitle/social frequencies
P1=np.zeros(N)
tot=sum(10**(D['zipf'][w]-9) for w in keep)
for i,w in enumerate(words):
    a=10**uni[i] if i in uni and i>2 else 0
    P1[i]=0.45*a+0.55*(10**(D['zipf'][w]-9)/tot if i>2 else 0)
P1[1]=10**uni.get(1,-2)
P1/=P1.sum()
# bigram: blend with Google web bigrams
sd=os.path.dirname(symspellpy.__file__); gf=D['gfreq']; gb=collections.defaultdict(dict)
for l in open(glob.glob(sd+'/frequency_bigram*')[0],encoding='utf-8-sig'):
    a,b,c=l.split()
    if a in ID and b in ID and a in gf: gb[ID[a]][ID[b]]=int(c)/gf[a]
MIX=float(sys.argv[1]) if len(sys.argv)>1 else 0.2
B={}
for v in set(bi)|set(gb):
    kn={w:10**p for w,p in bi.get(v,{}).items()}; g=gb.get(v,{})
    lam=MIX if kn else 0.8
    if len(kn)<20: lam=max(lam,0.5)
    if not g: lam=0
    d={}
    boKN=max(1e-3,1-sum(kn.values()))
    for w in set(kn)|set(g):
        d[w]=(1-lam)*kn.get(w,boKN*P1[w])+lam*min(g.get(w,0),0.9)
    s=sum(d.values())
    if s>0.97: d={w:p*0.97/s for w,p in d.items()}
    B[v]={w:p for w,p in d.items() if p>P1[w]*1.15 or v==0} or d
def bo1(v):
    d=B.get(v); 
    if not d: return 1.0
    return max(1e-3,(1-sum(d.values())))/max(1e-3,1-sum(P1[w] for w in d))
BO1=np.array([bo1(i) for i in range(N)])
def pb(v,w):
    d=B.get(v)
    if d and w in d: return d[w]
    return BO1[v]*P1[w]
def prune(tab,lower,ratio):
    out={}
    for k,d in tab.items():
        d={w:10**p for w,p in d.items()}
        d={w:p for w,p in d.items() if p>lower(k,w)*ratio}
        if d: out[k]=d
    return out
T=prune(tri,lambda k,w:pb(k[1],w),1.2)
def bo(d,low): return max(1e-3,1-min(0.999,sum(d.values())))/max(1e-3,1-min(0.999,sum(low(w) for w in d)))
BO2={k:bo(d,lambda w:pb(k[1],w)) for k,d in T.items()}
def pt(u,v,w):
    d=T.get((u,v))
    if d is None: return pb(v,w)
    return d[w] if w in d else BO2[(u,v)]*pb(v,w)
Q=prune(quad,lambda k,w:pt(k[1],k[2],w),1.25)
BO3={k:bo(d,lambda w:pt(k[1],k[2],w)) for k,d in Q.items()}
qp=lambda p:max(0,min(255,round(-math.log10(max(p,1e-10))*28)))
qb=lambda b:max(0,min(255,round((math.log10(b)+3.2)*64)))
out=bytearray(64)
def add(b):
    while len(out)%4: out.append(0)
    o=len(out); out.extend(b); return o
strs=[('' if i<3 else disp[w]).encode('ascii') for i,w in enumerate(words)]
off=[0]
for s in strs: off.append(off[-1]+len(s))
flags=bytes([2 if i<3 else (2 if (w in bad or w.rstrip('s') in bad) else 0) for i,w in enumerate(words)])
S=[]
S.append(add(np.array(off,'<u4').tobytes())); S.append(add(b''.join(strs))); S.append(add(flags))
S.append(add(bytes(qp(p) if p>0 else 255 for p in P1))); S.append(add(bytes(qb(b) for b in BO1)))
def lists(keys,tab):
    idx=[0]; ids=[]; ps=[]
    for k in keys:
        d=tab.get(k,{})
        for w in sorted(d): ids.append(w); ps.append(qp(d[w]))
        idx.append(len(ids))
    return np.array(idx,'<u4').tobytes(),np.array(ids,'<u2').tobytes(),bytes(ps),len(ids)
i,a,b,nb=lists(range(N),B); S+= [add(i),add(a),add(b)]
tk=sorted(T); i,a,b,nt=lists(tk,T)
S+=[add(np.array([(u<<16)|v for u,v in tk],'<u4').tobytes()),add(bytes(qb(BO2[k]) for k in tk)),add(i),add(a),add(b)]
qk=sorted(Q); i,a,b,nq=lists(qk,Q)
S+=[add(np.array([(u<<16)|v for u,v,w in qk],'<u4').tobytes()),add(np.array([w for u,v,w in qk],'<u2').tobytes()),add(bytes(qb(BO3[k]) for k in qk)),add(i),add(a),add(b)]
hdr=struct.pack('<4sIIII',b'RTLM',1,N,len(tk),len(qk))
print('bigrams',nb,'trigrams',nt,'4grams',nq,'sections',len(S),'bytes',len(out))
# section table goes first: rebuild with table
table=struct.pack('<%dI'%len(S),*S); H=len(hdr)+len(table); assert H<=128
# shift offsets: reserve 128-byte header instead of 64
shift=64; table=struct.pack('<%dI'%len(S),*[x+shift for x in S])
blob=(hdr+table).ljust(128,b'\0')+bytes(out[64:])
open('en.lm','wb').write(blob); print('file',len(blob)/1e6,'MB')
