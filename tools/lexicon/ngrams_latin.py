"""
Counts and picks the word pairs and triples the keyboard ships for English, French, Spanish or German
(data/ngrams_<lang>.tsv.gz), from the web text (FineWeb / FineWeb-2, ODC-By 1.0).

  python3 ngrams_latin.py LANG PARQUET WORD_LIST OUT

For every context the few most frequent next words, tier A only, seen on several pages; strengths 1..12 within a context.
"""
import sys, os, re, gzip, array, time, zlib, collections, unicodedata
import numpy as np, pyarrow.parquet as pq
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from textlines import usable
LANG, PARQ, LIST, OUT = sys.argv[1:5]
KB, KT, MIN_PAIR, MIN_TRIPLE, B = 6, 2, 5, 6, 20; MASK = (1 << B) - 1
L = r"A-Za-zÀ-ÖØ-öø-ÿŒœŸẞ"; TOK = re.compile(rf"[{L}]+(?:'[{L}]+)*|[^\s{L}]+")
def norm(s):
    d = unicodedata.normalize('NFD', s.lower())
    return ''.join(c for c in d if unicodedata.category(c) != 'Mn' and c not in "'’").replace('ß', 'ss').replace('œ', 'oe').replace('æ', 'ae')
words = []; tier = []; low = {}; nid = {}
for l in open(LIST, encoding='utf-8'):
    p = l.rstrip('\n').split('\t'); i = len(words); words.append(p[0]); tier.append(len(p) < 3)
    low.setdefault(p[0].lower(), i); nid.setdefault(norm(p[0]), i)
START = len(words); assert START < MASK
t0 = time.time(); buf = array.array('q'); cache = {}; seen = set()
for b in pq.ParquetFile(PARQ).iter_batches(batch_size=4000, columns=['text', 'url']):
    d = b.to_pydict()
    for text, url in zip(d['text'], d['url']):
        if not usable(url, text) or zlib.crc32(url.encode()) % 100 == 7: continue      # 1% kept for measuring
        for line in text.replace('’', "'").split('\n'):
            ts = TOK.findall(line)
            if len(ts) < 4: continue
            h = hash(line)
            if h in seen: continue
            seen.add(h); sent = True
            for x in ts:
                if x[0].isalpha():
                    i = cache.get(x)
                    if i is None: i = cache[x] = low.get(x.lower(), nid.get(norm(x), -1))
                    if sent:
                        if i >= 0: buf.append(START)
                        sent = False
                    buf.append(i)
                else:
                    if x not in ('-', '"', '«', '»'): buf.append(-1)
                    if x[-1] in '.!?' or x[0] in '.!?¿¡': sent = True
            buf.append(-1)
a = np.array(buf, dtype=np.int64); del buf
x, y = a[:-1], a[1:]; m = (x >= 0) & (y >= 0) & (y != START)
k2, c2 = np.unique((x[m] << B) | y[m], return_counts=True); s = c2 >= MIN_PAIR; k2, c2 = k2[s], c2[s]
x, y, z = a[:-2], a[1:-1], a[2:]; m = (x >= 0) & (x != START) & (y >= 0) & (y != START) & (z >= 0) & (z != START)
k3, c3 = np.unique((x[m] << (2 * B)) | (y[m] << B) | z[m], return_counts=True); s = c3 >= MIN_TRIPLE; k3, c3 = k3[s], c3[s]
def best(keys, counts, n):
    ctx = collections.defaultdict(list)
    for k, c in zip(keys.tolist(), counts.tolist()):
        w = k & MASK
        if tier[w] and (len(words[w]) > 1 or words[w].lower() in 'aiyàoeu'): ctx[k >> B].append((-c, w))
    for c, v in ctx.items():
        v.sort(); t = -v[0][0]
        for q, w in v[:n]: yield c, w, max(1, round(12 * -q / t))
S = lambda i: '^' if i == START else words[i]
n2 = n3 = 0
with gzip.GzipFile(OUT, 'wb', compresslevel=9, mtime=0) as f:
    for a_, w, v in best(k2, c2, KB): f.write(f'{S(a_)}\t{words[w]}\t{v}\n'.encode()); n2 += 1
    for ab, w, v in best(k3, c3, KT): f.write(f'{S(ab >> B)}\t{S(ab & MASK)}\t{words[w]}\t{v}\n'.encode()); n3 += 1
print(f'{LANG}: pairs {n2:,}, triples {n3:,} ({int(time.time() - t0)} s)')
