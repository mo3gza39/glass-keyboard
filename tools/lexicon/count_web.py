"""
Counts the Egyptian web text (RAW_DIR/arz.parquet, needs pyarrow and numpy).

  python3 count_web.py words RAW_DIR              -> RAW_DIR/arz_wc.pkl (word counts, for vocab_ar.py)
  python3 count_web.py ngrams RAW_DIR WORD_LIST   -> RAW_DIR/arz_ngrams.pkl (pair and triple counts over the list)

Pairs and triples are counted between words of the list only; anything else (a number, a Latin word, the end of a
sentence) breaks the chain, and "^" marks the start of a sentence. Words are matched by normal form and counted as
the list's most common spelling of it.
"""
import sys, re, os, gzip, pickle, collections, time, multiprocessing as mp
import numpy as np, pyarrow.parquet as pq

MODE, RAW = sys.argv[1], sys.argv[2]
PARQ = os.path.join(RAW, 'arz.parquet')
TR = str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'})
WORD = re.compile(r'[\u0621-\u063A\u0641-\u064A]+')
TOK = re.compile(r'[\u0621-\u063A\u0641-\u064A]+|[.!?؟\n]|[^\s\u0621-\u063A\u0641-\u064A]+')
B = 19   # bits per word id (up to 524,287 words)

def words_mode():
    f = pq.ParquetFile(PARQ); wc = collections.Counter()
    for b in f.iter_batches(batch_size=20000, columns=['text']):
        for t in b.column(0).to_pylist(): wc.update(WORD.findall(t))
    pickle.dump(wc, open(os.path.join(RAW, 'arz_wc.pkl'), 'wb'))
    print('word forms', len(wc), 'tokens', sum(wc.values()))

if MODE == 'ngrams':
    words = [l.split('\t')[0] for l in gzip.open(sys.argv[3], 'rt', encoding='utf-8')]
    nid = {}
    for i, w in enumerate(words): nid.setdefault(w.translate(TR), i)
    START = len(words)

def ids(text):
    out = []; sent = True
    for m in TOK.finditer(text):
        t = m.group(); c = t[0]
        if '\u0621' <= c <= '\u064A':
            i = nid.get(t.translate(TR), -1)
            if sent and i >= 0: out.append(START)
            sent = False
            out.append(i)
        elif t in '.!?؟\n': out.append(-1); sent = True
        else: out.append(-1); sent = False
    return out

def uniq(keys):
    a = np.concatenate(keys) if keys else np.zeros(0, np.int64)
    return np.unique(a, return_counts=True)
def merge(parts):
    k = np.concatenate([p[0] for p in parts]); c = np.concatenate([p[1] for p in parts])
    o = np.argsort(k, kind='stable'); k = k[o]; c = c[o]
    u, i = np.unique(k, return_index=True); return u, np.add.reduceat(c, i)

def work(groups):
    f = pq.ParquetFile(PARQ); bp = []; tp = []; bk = []; tk = []; n = 0
    for g in groups:
        for t in f.read_row_group(g, columns=['text']).column(0).to_pylist():
            a = np.array(ids(t), dtype=np.int64)
            if len(a) < 2: continue
            x, y = a[:-1], a[1:]; m = (x >= 0) & (y >= 0) & (y != START)
            bk.append((x[m] << B) | y[m])
            if len(a) >= 3:
                x, y, z = a[:-2], a[1:-1], a[2:]
                m = (x >= 0) & (x != START) & (y >= 0) & (y != START) & (z >= 0) & (z != START)
                tk.append((x[m] << (2 * B)) | (y[m] << B) | z[m])
            n += len(a)
            if n > 8_000_000:
                bp.append(uniq(bk)); tp.append(uniq(tk)); bk = []; tk = []; n = 0
                if len(tp) >= 6: bp = [merge(bp)]; tp = [merge(tp)]
    bp.append(uniq(bk)); tp.append(uniq(tk))
    return merge(bp), merge(tp)

if __name__ == '__main__':
    if MODE == 'words': words_mode(); sys.exit()
    t0 = time.time(); R = pq.ParquetFile(PARQ).num_row_groups
    with mp.Pool(4) as p: res = p.map(work, [list(range(i, R, 4)) for i in range(4)])
    bi = merge([r[0] for r in res]); tri = merge([r[1] for r in res])
    keep_b = bi[1] >= 3; keep_t = tri[1] >= 3
    pickle.dump({'bi': (bi[0][keep_b], bi[1][keep_b]), 'tri': (tri[0][keep_t], tri[1][keep_t]), 'V': START, 'B': B},
                open(os.path.join(RAW, 'arz_ngrams.pkl'), 'wb'))
    print(f'pairs {len(bi[0]):,}, triples {len(tri[0]):,} ({int(time.time() - t0)} s)')
