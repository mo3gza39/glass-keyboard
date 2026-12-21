"""
Counts word pairs and triples in the Egyptian web text (RAW_DIR/arz.parquet) -> RAW_DIR/arz_ngrams.pkl, apart for the lines
written in Egyptian Arabic and for the others (textlines.py). Words are matched by their normal form (norm() in vocab_ar.py).

  python3 count_ngrams.py RAW_DIR WORD_LIST.tsv.gz

A line that appears again (menus, copied posts) counts once per worker. Pairs start with "^" at the start of a sentence.
"""
import sys, os, re, gzip, pickle, time, array, multiprocessing as mp
import numpy as np, pyarrow.parquet as pq
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from textlines import usable, egyptian, page_share

RAW = sys.argv[1]; PARQ = os.path.join(RAW, 'arz.parquet'); B = 20; MASK = (1 << B) - 1
TOK = re.compile(r'[\u0621-\u063A\u0641-\u064A]+|[^\s\u0621-\u064A\u064B-\u0652]+')
TR = str.maketrans({'أ': 'ا', 'إ': 'ا', 'آ': 'ا', 'ٱ': 'ا', 'ة': 'ه', 'ى': 'ي', 'ئ': 'ي', 'ؤ': 'و'})
vocab = sorted({l.split('\t')[0].translate(TR) for l in gzip.open(sys.argv[2], 'rt', encoding='utf-8')})
nid = {w: i for i, w in enumerate(vocab)}; START = len(vocab)
assert START < MASK

def merge(parts):
    k = np.concatenate([p[0] for p in parts]); c = np.concatenate([p[1] for p in parts])
    if not len(k): return k, c
    o = np.argsort(k, kind='stable'); k = k[o]; c = c[o]
    i = np.flatnonzero(np.concatenate(([True], k[1:] != k[:-1]))); return k[i], np.add.reduceat(c, i)

def work(groups):
    f = pq.ParquetFile(PARQ); seen = set(); cache = {}
    buf = [array.array('q'), array.array('q')]; done = {(k, n): [] for k in (0, 1) for n in (2, 3)}
    def flush(k):
        a = np.array(buf[k], dtype=np.int64); buf[k] = array.array('q')
        if len(a) < 3: return
        x, y = a[:-1], a[1:]; m = (x >= 0) & (y >= 0) & (y != START)
        done[k, 2].append(np.unique((x[m] << B) | y[m], return_counts=True))
        x, y, z = a[:-2], a[1:-1], a[2:]; m = (x >= 0) & (x != START) & (y >= 0) & (y != START) & (z >= 0) & (z != START)
        done[k, 3].append(np.unique((x[m] << (2 * B)) | (y[m] << B) | z[m], return_counts=True))
        for n in (2, 3):
            if len(done[k, n]) >= 5: done[k, n] = [merge(done[k, n])]
    for g in groups:
        t = f.read_row_group(g, columns=['text', 'url']).to_pydict()
        for text, url in zip(t['text'], t['url']):
            if not usable(url, text): continue
            ls = [x for x in (TOK.findall(l) for l in text.split('\n')) if x]
            ws = [[w for w in l if '\u0621' <= w[0] <= '\u064A'] for l in ls]; share = page_share(ws)
            for l, w in zip(ls, ws):
                if len(w) < 2: continue
                h = hash(' '.join(w))
                if h in seen: continue
                seen.add(h); out = buf[egyptian(w, share)]; sent = True
                for x in l:
                    if '\u0621' <= x[0] <= '\u064A':
                        i = cache.get(x)
                        if i is None: i = cache[x] = nid.get(x.translate(TR), -1)
                        if sent:
                            if i >= 0: out.append(START)
                            sent = False
                        out.append(i)
                    else:
                        out.append(-1)
                        if x[-1] in '.!?؟': sent = True
                out.append(-1)
        for k in (0, 1):
            if len(buf[k]) > 6_000_000: flush(k)
    for k in (0, 1): flush(k)
    r = {}
    for key, v in done.items():
        a, c = merge(v); v.clear()
        if key[1] == 3 and key[0] == 0: a, c = a[c > 1], c[c > 1]      # seen once by a worker, in standard Arabic: too many to keep
        r[key] = (a, c)
    return r

if __name__ == '__main__':
    t0 = time.time(); R = pq.ParquetFile(PARQ).num_row_groups
    with mp.Pool(4) as p: res = p.map(work, [list(range(i, R, 4)) for i in range(4)])
    out = {'vocab': vocab, 'B': B}
    for n, least in ((2, 3), (3, 3)):
        std, egy = (merge([r[k, n] for r in res]) for k in (0, 1))
        keys = np.union1d(std[0], egy[0]); c = np.zeros((2, len(keys)), np.int32)
        for k, (kk, cc) in enumerate((std, egy)): c[k, np.searchsorted(keys, kk)] = cc
        m = c.sum(0) >= least; out[n] = (keys[m], c[1, m], c[0, m])          # key, Egyptian lines, other lines
        print(n, f'{len(keys):,} different, kept {int(m.sum()):,}')
    pickle.dump(out, open(os.path.join(RAW, 'arz_ngrams.pkl'), 'wb')); print(int(time.time() - t0), 's')
