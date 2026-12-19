"""
Builds the Arabic word list (tools/lexicon/data/dict_ar.tsv.gz): the current list, plus words from the full subtitle
frequency list and the Egyptian Arabic web text (FineWeb-2 arz_Arab), filtered, in two tiers.

  python3 vocab_ar.py RAW_DIR CURRENT_LIST OUT [TOTAL]

RAW_DIR holds ar_full.txt (fetch.py) and arz_wc.pkl (count_web.py). CURRENT_LIST is the list the keyboard ships now
("word<TAB>freq"). Tier A (the first CORE words) is suggested and corrected to; tier B is only known.
Output lines: word<TAB>freq(1..250)<TAB>A|B, most common first.
"""
import sys, re, math, pickle, gzip, collections, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from profanity import bad

RAW, CUR, OUT = sys.argv[1:4]
TOTAL = int(sys.argv[4]) if len(sys.argv) > 4 else 350_000
CORE = 200_000

def norm(s): return s.translate(str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'}))
PURE = re.compile(r'^[\u0621-\u063A\u0641-\u064A]+$')     # Arabic letters only: no tatweel, no diacritics

sub = {}
for l in open(os.path.join(RAW, 'ar_full.txt'), encoding='utf-8'):
    p = l.rstrip('\n').split(' ')
    if len(p) == 2: sub[p[0]] = int(p[1])
web = pickle.load(open(os.path.join(RAW, 'arz_wc.pkl'), 'rb'))
cur = [l.rstrip('\n').split('\t') for l in open(CUR, encoding='utf-8') if '\t' in l]
SUBT = sum(sub.values()); WEBT = sum(web.values())

# the list's strength (1..250) follows the log of the subtitle count; fitted on the current list
def strength(count): return max(1, min(250, round(60 + 38.6 * (math.log10(max(count, 1)) - math.log10(36)))))

curset = set(w for w, _ in cur); curnorm = set(norm(w) for w, _ in cur)
cand = []
why = collections.Counter()
for w in set(k for k, c in sub.items() if c >= 5) | set(k for k, c in web.items() if c >= 5):
    if w in curset: continue
    s = sub.get(w, 0); z = web.get(w, 0)
    if not PURE.match(w): why['not letters'] += 1; continue
    if not 2 <= len(w) <= 20: why['length'] += 1; continue
    if re.search(r'(.)\1\1', w): why['letter three times'] += 1; continue
    if re.search(r'[ةى].', w) or re.search(r'ئة|ءء', w): why['glued words'] += 1; continue
    if bad(w): why['profanity'] += 1; continue
    if not (s >= 10 or z >= 20 or (s >= 5 and z >= 5)): why['too rare, or in one source only'] += 1; continue
    est = s + z * SUBT / WEBT                       # as if counted in the subtitles
    if s and z: est *= 2                            # both sources agree
    cand.append((est, w))
cand.sort(key=lambda x: (-x[0], x[1]))
seen = set(curnorm); new = []
for est, w in cand:
    n = norm(w)
    if n in seen and est < 2000: why['spelling variant of a listed word'] += 1; continue
    seen.add(n); new.append((est, w))
new = new[:max(0, TOTAL - len(cur))]

def est_of(w):
    s = sub.get(w, 0); z = web.get(w, 0)
    e = s + z * SUBT / WEBT
    return e * 2 if s and z else e
# a listed word keeps its strength unless the web text shows it is more common (Egyptian words the subtitles rarely
# have: النهاردة was 62 from 40 subtitle uses, with 28,708 in the web text)
# (not for 2-letter words and ال + 1-2 letters: web text cut mid-word makes those, الج and رة)
def fragment(w): return len(w) <= 2 or (w.startswith('ال') and len(w) <= 4 and w != 'الله')
rows = [(int(f) if fragment(w) else max(int(f), strength(est_of(w))), i, w) for i, (w, f) in enumerate(cur)] + [(strength(est), len(cur) + k, w) for k, (est, w) in enumerate(new)]
rows.sort(key=lambda r: (-r[0], r[1]))            # by strength; ties: current words first, in their order
with gzip.open(OUT, 'wt', encoding='utf-8', compresslevel=9) as f:
    for k, (fr, _, w) in enumerate(rows):
        tier = 'B' if (k >= CORE or bad(w)) else 'A'
        f.write(f"{w}\t{fr}\t{tier}\n")
print(f"{len(cur):,} current + {len(new):,} new = {len(rows):,} words; tier A {min(CORE, len(rows)):,}")
print("left out:", dict(why))
