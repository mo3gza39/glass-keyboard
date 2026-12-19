"""
Picks the word pairs and triples the keyboard ships (tools/lexicon/data/ngrams_ar.tsv.gz) from the web counts
(count_web.py ngrams) and the chat-style training sentences (corpus/train_ar.txt).

  python3 ngrams_ar.py RAW_DIR

For every context it keeps the few strongest next words (KB after one word, KT after two), only tier A words and never a
one-letter word; the strengths are scaled 1..12 within each context. The hand-made pairs in app/src/main/assets/seed_ar.tsv
stay apart and rank first in the keyboard.
"""
import sys, os, re, gzip, pickle, collections
here = os.path.dirname(os.path.abspath(__file__))
RAW = sys.argv[1]
KB, KT, MIN_PAIR, MIN_TRIPLE, CHAT_WEIGHT = 4, 2, 10, 20, 100
JUNK = {'الل', 'ال', 'الا'}

def norm(s): return s.translate(str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'}))
rows = [l.rstrip('\n').split('\t') for l in gzip.open(os.path.join(here, 'data/dict_ar.tsv.gz'), 'rt', encoding='utf-8')]
words = [r[0] for r in rows]; tier = [r[2] for r in rows]
nid = {}
for i, w in enumerate(words): nid.setdefault(norm(w), i)
web = pickle.load(open(os.path.join(RAW, 'arz_wc.pkl'), 'rb'))
# the spelling shown: the list's own, unless the web writes the word another way far more often (ايه, not أية)
show = {}
for w in words:
    n = norm(w)
    if n not in show: show[n] = w
    elif web.get(w, 0) > 3 * web.get(show[n], 0): show[n] = w
def S(i): return show[norm(words[i])]

d = pickle.load(open(os.path.join(RAW, 'arz_ngrams.pkl'), 'rb'))
B = d['B']; MASK = (1 << B) - 1; START = d['V']
assert START == len(words), 'count the n-grams again: the word list changed'
bi = collections.defaultdict(collections.Counter); tri = collections.defaultdict(collections.Counter)
for k, c in zip(*(x.tolist() for x in d['bi'])): bi[k >> B][k & MASK] += c
for k, c in zip(*(x.tolist() for x in d['tri'])):
    if c >= MIN_TRIPLE: tri[(k >> (2 * B), (k >> B) & MASK)][k & MASK] += c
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
with gzip.open(os.path.join(here, 'data/ngrams_ar.tsv.gz'), 'wt', encoding='utf-8', compresslevel=9) as f:
    for (a, b), v in sorted(pairs.items()): f.write(f'{a}\t{b}\t{v}\n')
    for (a, b, c), v in sorted(triples.items()): f.write(f'{a}\t{b}\t{c}\t{v}\n')
print(f'pairs {len(pairs):,}, triples {len(triples):,}')
