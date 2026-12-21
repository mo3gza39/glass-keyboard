"""
Counts the words of the Egyptian web text (RAW_DIR/arz.parquet, needs pyarrow and numpy) -> RAW_DIR/arz_words.pkl:
  {word: (uses, uses in Egyptian lines, sites, sites in Egyptian lines)}

A word counts at most twice per line-set of a page, so one page that repeats a word doesn't make it common, and the number
of different sites tells a word people use from one site's misspelling or name.

  python3 count_words.py RAW_DIR
"""
import sys, os, pickle, time, zlib, collections, multiprocessing as mp
import numpy as np, pyarrow.parquet as pq
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from textlines import WORD, host, usable, egyptian, page_share

RAW = sys.argv[1]; PARQ = os.path.join(RAW, 'arz.parquet'); CAP = 2; MIN = 3

def work(part):
    f = pq.ParquetFile(PARQ); ids = {}; n = [[], []]; sites = [[], []]; skipped = lines = egy = 0
    tot = [collections.Counter(), collections.Counter()]
    def pack(k):
        if sites[k]: sites[k] = [np.unique(np.concatenate(sites[k]))]
    for g in part:
        t = f.read_row_group(g, columns=['text', 'url']).to_pydict()
        for text, url in zip(t['text'], t['url']):
            if not usable(url, text): skipped += 1; continue
            ls = [w for w in (WORD.findall(l) for l in text.split('\n')) if w]
            share = page_share(ls); cnt = (collections.Counter(), collections.Counter())
            for l in ls:
                e = egyptian(l, share); cnt[e].update(l); lines += 1; egy += e
            h = zlib.crc32(host(url).encode()) & 0xffffff
            for k in (0, 1):
                a = np.empty(len(cnt[k]), np.int64)
                for j, (w, c) in enumerate(cnt[k].items()):
                    i = ids.setdefault(w, len(ids)); a[j] = (i << 24) | h
                    tot[k][i] += c if c < CAP else CAP
                sites[k].append(a)
        if len(sites[0]) > 60000: pack(0); pack(1)
    pack(0); pack(1)
    words = list(ids)
    return words, tot, [s[0] if s else np.zeros(0, np.int64) for s in sites], (skipped, lines, egy)

if __name__ == '__main__':
    t0 = time.time(); R = pq.ParquetFile(PARQ).num_row_groups
    ids = {}; tot = [collections.Counter(), collections.Counter()]; sites = [[], []]; info = np.zeros(3, int)
    with mp.Pool(4) as p:
        for words, t, s, inf in p.imap_unordered(work, [range(i, R, 4) for i in range(4)]):
            m = np.fromiter((ids.setdefault(w, len(ids)) for w in words), np.int64, len(words)); info += inf
            for k in (0, 1):
                for i, c in t[k].items(): tot[k][int(m[i])] += c
                sites[k].append((m[s[k] >> 24] << 24) | (s[k] & 0xffffff))
    sc = [np.bincount(np.unique(np.concatenate(s)) >> 24, minlength=len(ids)) for s in sites]
    both = np.bincount(np.unique(np.concatenate(sites[0] + sites[1])) >> 24, minlength=len(ids))
    out = {}
    for w, i in ids.items():
        a, e = tot[0][i], tot[1][i]
        if a + e >= MIN: out[w] = (a + e, e, int(both[i]), int(sc[1][i]))
    pickle.dump(out, open(os.path.join(RAW, 'arz_words.pkl'), 'wb'))
    print(f'{len(out):,} words, {sum(v[0] for v in out.values()):,} uses, {sum(v[1] for v in out.values()):,} in Egyptian lines; '
          f'{info[0]:,} pages skipped, {info[2]:,} of {info[1]:,} lines Egyptian ({int(time.time() - t0)} s)')
