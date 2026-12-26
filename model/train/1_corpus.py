import json,re,zipfile,glob,html,collections,random,xml.etree.ElementTree as ET
import os
C=os.environ.get('CORPUS','corpus')+'/'
def turns():
    d=json.load(open(C+'Topical-Chat/conversations/train.json'))
    for f in ('valid_freq','valid_rare','test_freq','test_rare'):
        d.update(json.load(open(C+f'Topical-Chat/conversations/{f}.json')))
    for v in d.values():
        for t in v['content']: yield 'topical',t['message']
    for f in ('self-dialogs','woz-dialogs'):
        for v in json.load(open(C+f'Taskmaster/TM-1-2019/{f}.json')):
            for u in v['utterances']: yield 'tm1',u['text']
    for f in glob.glob(C+'Taskmaster/TM-2-2020/data/*.json'):
        for v in json.load(open(f)):
            for u in v['utterances']: yield 'tm2',u['text']
    for f in sorted(glob.glob(C+'Taskmaster/TM-3-2020/data/*.json')):
        for v in json.load(open(f)):
            for u in v['utterances']: yield 'tm3',u['text']
    z=zipfile.ZipFile(C+'multiwoz/data/MultiWOZ_2.1.zip')
    n=[x for x in z.namelist() if x.endswith('data.json') and '__MACOSX' not in x][0]
    for v in json.load(z.open(n)).values():
        for t in v['log']: yield 'woz',t['text']
    z=zipfile.ZipFile(C+'nus-sms-corpus/smsCorpus_en_xml_2015.03.09_all.zip')
    for ev,el in ET.iterparse(z.open(z.namelist()[0])):
        if el.tag=='message':
            t=el.find('text'); 
            if t is not None and t.text: yield 'sms',html.unescape(t.text)
            el.clear()
    z=zipfile.ZipFile(C+'nltk_data/packages/corpora/movie_reviews.zip')
    for n in z.namelist():
        if n.endswith('.txt'):
            for l in z.read(n).decode('latin1').split('\n'): yield 'reviews',l
    z=zipfile.ZipFile(C+'nltk_data/packages/corpora/switchboard.zip')
    for n in z.namelist():
        if n.endswith('transcript') or 'transcript' in n.lower():
            for l in z.read(n).decode('latin1').split('\n'): yield 'swbd',re.sub(r'^\S+:\s*','',l)
c=collections.Counter(); w=collections.Counter()
seen=collections.Counter()
random.seed(1)
out=open('raw.tsv','w')
for src,t in turns():
    if not t: continue
    t=t.replace('\t',' ').replace('\r',' ').replace('\n',' . ').replace('’',"'").replace('‘',"'").replace('`',"'").strip()
    k=t.lower()
    seen[k]+=1
    if seen[k]>3: continue
    c[src]+=1; w[src]+=len(t.split())
    out.write(src+'\t'+t+'\n')
print(c); print(w); print(sum(w.values()))
