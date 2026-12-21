"""
Counts the words of web text in English, French, Spanish or German (FineWeb / FineWeb-2, ODC-By 1.0), with apostrophes kept
inside the words (you've, l'homme) and the way each word is written in the middle of a sentence (Paris, iPhone, Haus).

  python3 count_latin.py LANG PARQUET OUT.pkl

OUT: {lower-case word: (uses, sites, {spelling: uses in the middle of a sentence})}. A page counts a word at most three times.
OUT with _apart: {word: uses of the same letters as two words}, to tell a missing space (inthe) from a word (into).
"""
import sys, os, re, pickle, zlib, collections, time
import pyarrow.parquet as pq
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from textlines import host, usable

LANG, PARQ, OUT = sys.argv[1:4]
L = r"A-Za-zÀ-ÖØ-öø-ÿŒœŸẞ"
TOK = re.compile(rf"[{L}]+(?:'[{L}]+)*|\n|[.!?:…•|]|[0-9@#_/\\]+")
uses = collections.Counter(); sites = collections.defaultdict(set); case = collections.defaultdict(collections.Counter)
t0 = time.time(); f = pq.ParquetFile(PARQ); pages = 0; pairs = collections.Counter()
for b in f.iter_batches(batch_size=4000, columns=['text', 'url']):
    d = b.to_pydict()
    for text, url in zip(d['text'], d['url']):
        if not usable(url, text) or zlib.crc32(url.encode()) % 100 == 7: continue      # 1% kept for measuring
        pages += 1; h = zlib.crc32(host(url).encode()) & 0xffffffff; cnt = collections.Counter(); mids = collections.Counter()
        for line in text.replace('’', "'").split('\n'):
            ts = TOK.findall(line)
            ws = [t for t in ts if t[0].isalpha()]
            cnt.update(w.lower() for w in ws)
            lo = [t.lower() if t[0].isalpha() else '' for t in ts]
            pairs.update(zip(lo, lo[1:]))
            if len(pairs) > 6_000_000: pairs = collections.Counter({k: c for k, c in pairs.items() if c > 1})
            # a title (most words capitalised) says nothing about how a word is written
            if len(ws) < 6 or sum(w[0].isupper() for w in ws) > (0.65 if LANG == 'de' else 0.4) * len(ws): continue
            prev = '.'
            for t in ts:
                if t[0].isalpha() and prev[0].isalpha(): mids[t] += 1
                prev = t
        for w, c in cnt.items(): uses[w] += min(c, 3); (len(sites[w]) < 400) and sites[w].add(h)
        for w, c in mids.items(): case[w.lower()][w] += min(c, 3)
out = {w: (c, len(sites[w]), dict(case[w].most_common(4)) if w in case else {}) for w, c in uses.items() if c >= 3 and len(sites[w]) >= 2}
pickle.dump(out, open(OUT, 'wb'))
apart = collections.Counter()
for (a, b), c in pairs.items():
    if a and b and c > 5: apart[a + b] += c
pickle.dump(dict(apart), open(OUT.replace('.pkl', '_apart.pkl'), 'wb'))
print(LANG, f'{pages:,} pages, {sum(uses.values()):,} uses, {len(out):,} words ({int(time.time() - t0)} s)')
