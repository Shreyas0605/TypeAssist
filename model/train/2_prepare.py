import re,random,collections,zipfile,importlib.resources as ir,glob,os,codespell_lib,better_profanity,symspellpy,hashlib
from wordfreq import top_n_list,zipf_frequency
TOK=re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)*|\d[\d.,:/]*|[.!?]+|[^\sA-Za-z\d.!?]")
def sents(t):
    """yield lists of (cased token); numbers -> <num>, punctuation other than .!? dropped"""
    cur=[]
    for m in TOK.finditer(t):
        x=m.group()
        if x[0] in '.!?':
            if cur: yield cur; cur=[]
        elif x[0].isdigit(): cur.append('<num>')
        elif x[0].isalpha(): cur.append(x)
    if cur: yield cur
NC=os.environ.get('CORPUS','corpus')+'/nltk_data/packages/corpora/'
# ---- MASC (open American national corpus) – includes e-mail & letters
def masc():
    z=zipfile.ZipFile(NC+'masc_tagged.zip')
    for n in z.namelist():
        if n.endswith('.txt') and 'categories' not in n:
            for l in z.read(n).decode('latin1').split('\n'):
                toks=[w.rsplit('_',1)[0] for w in l.split() if '_' in w]
                s=' '.join(toks); s=re.sub(r"\s+('(?:s|re|ve|ll|d|m)|n't)\b",r"\1",s)
                if s: yield ('email' if 'email' in n or 'letters' in n else 'masc'),s
LIM={'tm3':500_000,'tm1':1_300_000,'tm2':900_000,'woz':450_000}
rows=[l.rstrip('\n').split('\t',1) for l in open('raw.tsv')]
rows=[(s,re.sub(r'^\d+\.\d+ \d+\.\d+ ','',t) if s=='swbd' else t) for s,t in rows]
rows=[(s,re.sub(r'\[[^\]]*\]|_1','',t) if s=='swbd' else t) for s,t in rows]
rows+=list(masc())
random.seed(7); random.shuffle(rows)
used=collections.Counter(); train=[];test=[]
for s,t in rows:
    n=len(t.split())
    if s in LIM:
        if used[s]+n>LIM[s]: continue
    used[s]+=n
    h=int(hashlib.md5(t.encode()).hexdigest(),16)%100
    (test if h<2 else train).append((s,t))
print('words',dict(used),sum(used.values()))
# ---- vocabulary
low=collections.Counter(); cased=collections.defaultdict(collections.Counter)
for s,t in train:
    for sent in sents(t):
        for i,w in enumerate(sent):
            if w=='<num>': continue
            low[w.lower()]+=1
            if i>0 and s not in('reviews','swbd','sms','tm1'): cased[w.lower()][w]+=1
miss=set()
for f in ('dictionary.txt','dictionary_rare.txt'):
    p=os.path.join(os.path.dirname(codespell_lib.__file__),'data',f)
    if f=='dictionary.txt':
        for l in open(p):
            miss.add(l.split('->')[0].lower())
sd=os.path.dirname(symspellpy.__file__)
gfreq={}
for l in open(glob.glob(sd+'/frequency_dictionary_en*')[0],encoding='utf-8-sig'):
    a,b=l.split(); gfreq[a.lower()]=int(b)
zz=zipfile.ZipFile(NC+'wordnet31.zip'); wl=set(); wc=set()
for n in zz.namelist():
    if '/data.' in n:
        for l in zz.read(n).decode('latin1').split('\n'):
            if l[:1]==' ' or not l: continue
            p=l.split(); k=int(p[3],16)
            for w in p[4:4+2*k:2]:
                w=re.sub(r'\(.*?\)','',w)
                if '_' in w: 
                    continue
                (wc if w[0].isupper() else wl).add(w)
names=set()
z=zipfile.ZipFile(NC+'names.zip')
for n in z.namelist():
    if n.endswith('male.txt'): names|=set(z.read(n).decode().split())
good=set(gfreq)|wl|{w.lower() for w in wc}|{n.lower() for n in names}
bad=set(l.strip().lower() for l in open(os.path.join(os.path.dirname(better_profanity.__file__),'profanity_wordlist.txt')))
okw=re.compile(r"^[a-z]+(?:'[a-z]+)*$")
vocab={}
for w in top_n_list('en',120000):
    if not okw.match(w) or len(w)>24: continue
    if len(w)==1 and w not in('a','i','u','k'): continue
    z=zipf_frequency(w,'en')
    if w in miss and low[w]<400: continue
    if w in good and z>=2.0 or z>=3.35 or (z>=2.6 and low[w]>=12) or ("'" in w and low[w]>=4): vocab[w]=z
for w,c in low.items():
    if okw.match(w) and w not in vocab and c>=25 and w not in miss and len(w)>1: vocab[w]=max(1.5,zipf_frequency(w,'en'))
for w in ("im","dont","didnt","doesnt","isnt","wasnt","ive","youre","thats","whats","theres","wouldnt","couldnt","shouldnt","havent","hasnt","arent","werent","youve","theyre","thier","teh","alot","cannt","i'am"): vocab.pop(w,None)
keep=sorted(vocab,key=lambda w:-vocab[w]-0.000001*low[w])[:58000]
print('vocab',len(vocab),'->',len(keep),'min zipf',vocab[keep[-1]])
capw={w.lower():w for w in wc}; capn={n.lower():n for n in names}
lowok=wl|{w for w in gfreq if w not in capw and w not in capn}
disp={}
for w in keep:
    d=w; c=cased.get(w)
    if c and sum(c.values())>=5:
        top,k=c.most_common(1)[0]
        cap=sum(v for f,v in c.items() if f!=w); 
        n=sum(c.values())
        if cap/n>(0.95 if (w in wl or w in gfreq and w not in capw and w not in capn) else 0.7) and (n>=20 or w not in wl):
            best=max((f for f in c if f!=w),key=lambda f:c[f]); d=best
    elif w in capw and w not in wl: d=capw[w]
    elif w in capn and w not in wl: d=capn[w]
    if w=='i' or w.startswith("i'"): d='I'+w[1:]
    d={'iphone':'iPhone','ipad':'iPad','whatsapp':'WhatsApp','tv':'TV','google':'Google','facebook':'Facebook','netflix':'Netflix','instagram':'Instagram','twitter':'Twitter','amazon':'Amazon','flipkart':'Flipkart','youtube':'YouTube','gmail':'Gmail','upi':'UPI','ok':'ok','pm':'PM','am':'am','otp':'OTP','atm':'ATM','pdf':'PDF','url':'URL','wifi':'WiFi','gst':'GST','linkedin':'LinkedIn','k':'k','u':'u'}.get(w,d)
    disp[w]=d
for w in keep:
    if w.endswith("'s") and w[:-2] in disp: disp[w]=disp[w[:-2]]+"'s"
print([disp[w] for w in keep if disp[w]!=w][:120])
print('known bad?',[w for w in('teh','recieve','definately','alot','lakh','crore','bangalore','karnataka','shreyas','okay','gonna','lol','btw','whatsapp','iphone') if w in disp],[disp.get(w) for w in('bangalore','karnataka','lakh','whatsapp','iphone','monday','tv','usa','ok','may','will','mark','march')])
import pickle
pickle.dump(dict(keep=sorted(keep),disp=disp,zipf=vocab,bad=bad,gfreq=gfreq),open('vocab.pkl','wb'))
V=set(keep)
def norm(w): 
    w=w.lower(); return w if w=='<num>' or w in V else '<oov>'
with open('train.txt','w') as f:
    for s,t in train:
        for sent in sents(t): f.write(' '.join(map(norm,sent))+'\n')
import json
json.dump(test,open('test.json','w'))
open('vocab.txt','w').write(' '.join(sorted(V)+['<num>','<oov>']))
