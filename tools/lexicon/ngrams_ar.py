"""
Picks the word pairs and triples the keyboard ships (tools/lexicon/data/ngrams_ar.tsv.gz) from the web counts
(count_ngrams.py) and the chat-style training sentences (corpus/train_ar.txt).

  python3 ngrams_ar.py RAW_DIR [WORD_LIST OUT]

A pair in a line written in Egyptian Arabic counts EGY times one in standard Arabic.
For every context it keeps the few strongest next words (KB after one word, KT after two), only tier A words and never a
one-letter word; the strengths are scaled 1..12 within each context. The hand-made pairs in app/src/main/assets/seed_ar.tsv
stay apart and rank first in the keyboard.
"""
import sys, os, re, gzip, pickle, collections
import numpy as np
here = os.path.dirname(os.path.abspath(__file__))
RAW = sys.argv[1]
LIST = sys.argv[2] if len(sys.argv) > 2 else os.path.join(here, 'data/dict_ar.tsv.gz')
OUT = sys.argv[3] if len(sys.argv) > 3 else os.path.join(here, 'data/ngrams_ar.tsv.gz')
env = lambda k, d: int(os.environ.get(k, d))
KB, KT, MIN_PAIR, MIN_TRIPLE, CHAT_WEIGHT, EGY = env('KB', 6), env('KT', 2), env('MP', 60), env('MT', 120), env('CW', 1500), env('EGY', 20)
JUNK = {'الل', 'ال', 'الا'}

def norm(s): return s.translate(str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'}))
rows = [l.rstrip('\n').split('\t') for l in gzip.open(LIST, 'rt', encoding='utf-8')]
words = [r[0] for r in rows]; tier = [r[2] for r in rows]
nid = {}
for i, w in enumerate(words): nid.setdefault(norm(w), i)
show = {}                                        # the spelling shown: the list has the most used one first
for w in words: show.setdefault(norm(w), w)
def S(i): return show[norm(words[i])]

d = pickle.load(open(os.path.join(RAW, 'arz_ngrams.pkl'), 'rb'))
B = d['B']; MASK = (1 << B) - 1; START = len(words)
to = np.array([nid.get(w, -1) for w in d['vocab']] + [START], dtype=np.int64)
bi = collections.defaultdict(collections.Counter); tri = collections.defaultdict(collections.Counter)
def rows_of(n, least):
    k, egy, std = d[n]; c = egy.astype(np.int64) * EGY + std; m = c >= least; k = k[m]
    cols = [to[(k >> (B * j)) & MASK] for j in range(n - 1, -1, -1)]; m2 = np.all([x >= 0 for x in cols], axis=0)
    return zip(*(x[m2].tolist() for x in cols + [c[m]]))
for a, b, c in rows_of(2, MIN_PAIR): bi[a][b] += c
for a, b, c, n in rows_of(3, MIN_TRIPLE): tri[(a, b)][c] += n
for l in open(os.path.join(here, 'corpus/train_ar.txt'), encoding='utf-8'):
    ws = [nid.get(norm(w), -1) for w in re.findall(r'[\u0621-\u063A\u0641-\u064A]+', l)]
    for a, b in zip([START] + ws, ws):
        if a >= 0 and b >= 0: bi[a][b] += CHAT_WEIGHT
    for a, b, c in zip(ws, ws[1:], ws[2:]):
        if min(a, b, c) >= 0: tri[(a, b)][c] += CHAT_WEIGHT

def ok(i): return tier[i] == 'A' and len(words[i]) > 1 and words[i] not in JUNK
def scaled(top): t = top[0][1]; return [(i, max(1, round(12 * c / t))) for i, c in top]
pairs = {}; triples = {}
for a, cnt in bi.items():
    top = [(b, c) for b, c in cnt.most_common() if c >= MIN_PAIR and ok(b)][:KB]
    if top: pairs.update({('^' if a == START else S(a), S(b)): v for b, v in scaled(top)})
for (a, b), cnt in tri.items():
    if not (ok(a) and ok(b)): continue
    top = [(c, n) for c, n in cnt.most_common() if n >= MIN_TRIPLE and ok(c)][:KT]
    if top: triples.update({(S(a), S(b), S(c)): v for c, v in scaled(top)})
with gzip.open(OUT, 'wt', encoding='utf-8', compresslevel=9) as f:
    for (a, b), v in sorted(pairs.items()): f.write(f'{a}\t{b}\t{v}\n')
    for (a, b, c), v in sorted(triples.items()): f.write(f'{a}\t{b}\t{c}\t{v}\n')
print(f'pairs {len(pairs):,}, triples {len(triples):,}')
