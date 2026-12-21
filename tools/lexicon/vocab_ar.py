"""
Builds the Arabic word list (data/dict_ar.tsv.gz) from the Egyptian web text, the subtitle counts and the current list.

  python3 vocab_ar.py RAW_DIR CURRENT_LIST OUT [TOTAL] [CORE]

RAW_DIR holds ar_full.txt (fetch.py) and arz_words.pkl (count_words.py). Output: word<TAB>freq(1..250)<TAB>A|B, most
common first. Tier A is suggested and corrected to; tier B is only known (never offered, never changed).

- A word's strength comes mostly from lines written in Egyptian Arabic: that is what people type in a chat. The standard
  Arabic lines and the subtitles fill in the rest.
- Spellings of one word (ساكتة / ساكته, اللي / اللى, أسيب / اسيب): the most used is in tier A, others people really use
  are known, and rare ones (عبائة) are left out.
- Left out: words glued together, letters repeated, words of one site only, slips of the finger (typos.py).
"""
import sys, re, math, pickle, gzip, collections, os
HERE = os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0, HERE)
from profanity import bad, ROOTS, EXACT
from typos import slips

RAW, CUR, OUT = sys.argv[1:4]
TOTAL = int(sys.argv[4]) if len(sys.argv) > 4 else 420_000
CORE = int(sys.argv[5]) if len(sys.argv) > 5 else 220_000

NT = str.maketrans({'أ': 'ا', 'إ': 'ا', 'آ': 'ا', 'ٱ': 'ا', 'ة': 'ه', 'ى': 'ي', 'ئ': 'ي', 'ؤ': 'و', 'ً': None})
def norm(s): return s.translate(NT)
PURE = re.compile(r'^[\u0621-\u063A\u0641-\u064A]+$')     # Arabic letters only: no tatweel, no diacritics
GLUED = re.compile(r'[ةى].|ئة|ءء|^[ةىءئؤ]|(.)\1\1|[أإآ][أإآ]')
ONE = set('و')
def extra(name):
    p = os.path.join(HERE, 'extra', f'{name}_ar.txt')
    return [l.split('#')[0].strip() for l in open(p, encoding='utf-8') if l.split('#')[0].strip()] if os.path.exists(p) else []
ADD, DROP = extra('add'), set(extra('drop'))

sub = {}
for l in open(os.path.join(RAW, 'ar_full.txt'), encoding='utf-8'):
    p = l.rstrip('\n').split(' ')
    if len(p) == 2: sub[p[0]] = sub.get(p[0], 0) + int(p[1])
web = pickle.load(open(os.path.join(RAW, 'arz_words.pkl'), 'rb'))
opener = gzip.open if CUR.endswith('.gz') else open
cur = {}
for l in opener(CUR, 'rt', encoding='utf-8'):
    p = l.rstrip('\n').split('\t')
    if len(p) > 1: cur[p[0]] = int(p[1])
SUBT = sum(sub.values()); ALLT = sum(v[0] for v in web.values()); EGYT = sum(v[1] for v in web.values()); STDT = ALLT - EGYT

# as if counted in the subtitles; the list's strength follows its log
WE, WS, WT = 0.62, 0.12, 0.26
def est(w):
    s = sub.get(w, 0); a, e = web[w][:2] if w in web else (0, 0)
    return (WE * e / EGYT + WS * (a - e) / STDT + WT * s / SUBT) * SUBT
def strength(c): return max(1, min(250, round(60 + 38.6 * (math.log10(max(c, 1)) - math.log10(36)))))

why = collections.Counter(); E = {}
for w in set(k for k, c in sub.items() if c >= 10) | set(k for k, v in web.items() if v[0] >= 5) | set(cur):
    if w in DROP: why['on the drop list'] += 1; continue
    old = w in cur
    if not PURE.match(w.replace('ً', '') if old else w): why['not letters'] += 1; continue
    if len(w) > 20 or (len(w) < 2 and w not in ONE): why['length'] += 1; continue
    if GLUED.search(w) and not (old and web.get(w, (0,))[0] > 3000): why['glued or repeated letters'] += 1; continue
    s = sub.get(w, 0); a, e, n, ne = web.get(w, (0, 0, 0, 0))
    if not old and not (ne >= 3 and e >= 5) and not (n >= 5 and a >= 14) and not s >= 14: why['too rare, or on one site only'] += 1; continue
    E[w] = est(w)

typo = slips(E, 'ar', skip=ADD); typo = {a: b for a, b in typo.items() if not bad(a)}; why['slips of the finger'] = len(typo)
if os.environ.get('SHOW'):
    import random; random.seed(3)
    print('slips:', ' '.join(f'{a}>{b}' for a, b in random.sample(sorted(typo.items()), min(len(typo), int(os.environ['SHOW'])))))
for w in typo: del E[w]

groups = collections.defaultdict(list)
for w in E: groups[norm(w)].append(w)
rows = []
def fragment(w): return len(w) <= 2 or (w.startswith('ال') and len(w) <= 4 and w != 'الله')
for n, g in groups.items():
    g.sort(key=lambda w: (-E[w], w)); top = E[g[0]]
    for k, w in enumerate(g):
        share = E[w] / top if top else 1
        if k and share < 0.03 and E[w] < 400: why['rare spelling of a listed word'] += 1; continue
        f = strength(E[w])
        # web text cut in the middle of a word makes short pieces look common (الج, رة)
        if fragment(w): f = min(f, cur.get(w, 0) + 25) if w in cur else min(f, 75)
        elif not sub.get(w) and w not in web: f = min(cur[w], 75)
        a, e, sites, _ = web.get(w, (0, 0, 0, 0))
        tier = 'B' if bad(w) or (k and share < 0.3) or (fragment(w) and w not in cur) or (sites < 5 and sub.get(w, 0) < 60) else 'A'
        rows.append([f, E[w], w, tier])
at = {r[2]: r for r in rows}
for w in ADD:
    r = at.get(w)
    if r: r[0] = max(r[0], 100); r[3] = 'A'
    else: rows.append([100, 0, w, 'A'])
# swear words are known, so they are never changed into another word (and never offered)
have = {norm(r[2]) for r in rows}
for w in sorted(ROOTS | EXACT):
    if w not in have: rows.append([60, 0, w, 'B'])
rows.sort(key=lambda r: (-r[0], -r[1], r[2]))
a = 0
for r in rows:
    if r[3] == 'A': a += 1; r[3] = 'A' if a <= CORE else 'B'
why['over the size'] = max(0, len(rows) - TOTAL)
have = {norm(r[2]) for r in rows[:TOTAL]}; keep = []             # a word that was known stays known
for r in rows[TOTAL:]:
    if r[2] in cur and norm(r[2]) not in have: have.add(norm(r[2])); keep.append(r[:3] + ['B'])
rows = rows[:TOTAL] + keep
with gzip.GzipFile(OUT, 'wb', compresslevel=9, mtime=0) as f:
    for fr, _, w, t in rows: f.write(f"{w}\t{fr}\t{t}\n".encode())
have = {r[2] for r in rows}
print(f"{len(rows):,} words, tier A {sum(r[3] == 'A' for r in rows):,}, lowest strength {rows[-1][0]}; "
      f"new {len(have - set(cur)):,}, left out of the current list {len(set(cur) - have):,}")
print("left out:", dict(why))
