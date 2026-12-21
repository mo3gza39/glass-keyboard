"""
Builds the English, French, Spanish or German word list (data/dict_<lang>.txt) from the subtitle counts (RAW/<lang>_full.txt,
FrequencyWords), the web counts (RAW/<lang>_web.pkl, count_latin.py) and the current list.

  python3 vocab_latin.py LANG RAW CURRENT_LIST OUT [TOTAL]

- Contractions and elisions (you've, l'homme) come from the web text; the subtitle counts split them.
- A word that is nearly always written with capitals in the middle of a sentence is listed that way (Cairo, iPhone, Haus).
- A form without its accent or apostrophe (cetait, tambien) is left out when the right form is far more common, so it is fixed.
- Tier B (known, never offered): rare words only the subtitles have, mostly names and foreign words.
"""
import sys, os, re, math, pickle, unicodedata, collections
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from typos import slips
LANG, RAW, CUR, OUT = sys.argv[1:5]; TOTAL = int(sys.argv[5]) if len(sys.argv) > 5 else {'de': 220_000}.get(LANG, 120_000)
HERE = os.path.dirname(os.path.abspath(__file__))
LET = {'en': "a-zé", 'fr': "a-zàâäçéèêëîïôöùûüÿœæ", 'es': "a-záéíóúüñ", 'de': "a-zäöüßé"}[LANG]
OK = re.compile(rf"[{LET}]+(?:'[{LET}]+)*'?$")
def norm(s):
    d = unicodedata.normalize('NFD', s.lower())
    return ''.join(c for c in d if unicodedata.category(c) != 'Mn' and c not in "'’").replace('ß', 'ss').replace('œ', 'oe').replace('æ', 'ae')

def words(name, lang=LANG):
    p = os.path.join(HERE, 'extra', f'{name}_{lang}.txt')
    return [l.split('#')[0].strip() for l in open(p, encoding='utf-8') if l.split('#')[0].strip()] if os.path.exists(p) else []
ADD = words('add'); KEEP = {w.lower() for w in words('keep') + ADD}; DROP = {w.lower() for w in words('drop')}; KNOWN = set(words('known', 'all'))

sub = {}
for l in open(os.path.join(RAW, f'{LANG}_full.txt'), encoding='utf-8'):
    a = l.split()
    if len(a) == 2 and OK.match(a[0]): sub[a[0]] = int(a[1])
web = pickle.load(open(os.path.join(RAW, f'{LANG}_web.pkl'), 'rb'))
apart = pickle.load(open(os.path.join(RAW, f'{LANG}_web_apart.pkl'), 'rb'))
cur = {}
for l in open(CUR, encoding='utf-8'):
    p = l.rstrip('\n').split('\t'); cur.setdefault(p[0].lower(), int(p[1]))
SUBT = sum(sub.values()); WEBT = sum(v[0] for v in web.values()); K = SUBT / WEBT

# the current list's scale: strength against log10(subtitle count), a straight line between bins
bins = collections.defaultdict(list)
for w, f in cur.items():
    if w in sub: bins[round(math.log10(sub[w]) * 5)].append(f)
pts = sorted((b / 5, sorted(v)[len(v) // 2]) for b, v in bins.items() if len(v) >= 3)
def strength(c):
    x = math.log10(max(c, 1))
    if x <= pts[0][0]: return max(1, pts[0][1] - round((pts[0][0] - x) * 30))
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        if x <= x1: return round(y0 + (y1 - y0) * (x - x0) / (x1 - x0))
    return 250

# speech has far more contractions than web text: how many times more, from the ones the web text and speech share
SPOKEN = {'en': 4, 'fr': 3, 'es': 1, 'de': 3}[LANG]
def est(w):
    s = sub.get(w, 0); z = web[w][0] * K if w in web else 0
    if "'" in w: return max(s, z * (SPOKEN if not w.endswith("'s") or w[:-2] in PRON else 1))
    return s * 0.65 + z * 0.35                      # (a keyboard is used to chat: speech counts more)
PRON = set("it that he she there what who here where how let everything everybody someone something nobody".split())

least = min(sub[w] for w in cur if w in sub)
PLAIN_I = re.compile('i')
def scan(w, c):
    """A scanning error of the subtitles: i for l (couid, iike)."""
    if w in web and web[w][1] >= 5 and sum(k for x, k in web[w][2].items() if x[0].isupper()) >= 5: return False      # a name: Ali
    for m in PLAIN_I.finditer(w):
        v = w[:m.start()] + 'l' + w[m.end():]
        if sub.get(v, 0) > 100 * c and web.get(v, (0,))[0] > 100 * web.get(w, (0,))[0]: return True
    return False

def glued(w, c):
    """Two words with the space missing (ofthe, porfavor, istja): seen no more often than people drop the space."""
    n = apart.get(w, 0)
    if len(w) < 4 or n < 700 * max(c, 0.05): return False
    a, b = max(((w[:i], w[i:]) for i in range(1, len(w))), key=lambda t: min(sub.get(t[0], 0), sub.get(t[1], 0)))
    if LANG == 'es' and a.endswith('r'): return False                                 # decirla, ayudara
    if LANG == 'en' and b == 'in': return False                                       # doin
    if LANG == 'de' and w.endswith('n') and len(b) > 4 and a in SEPARABLE: return False # zumachen
    return True
SEPARABLE = set('zu auf aus an ab ein her hin da dabei dazu nach vor mit weg los fest frei hierher hier fertig liegen gehen klar'.split())

cand = {}; gone0 = []
for w in set(cur) | {w for w, c in sub.items() if c >= 25} | {w for w, v in web.items() if v[1] >= (3 if LANG == 'de' else 5) and v[0] >= (4 if LANG == 'de' else 8)}:
    if w in DROP or not OK.match(w): continue
    if len(w) == 1 and w not in cur: continue
    v = web.get(w)
    if "'" in w and w not in cur:
        if not v or v[1] < (15 if LANG in ('en', 'fr') else 20): continue
        if LANG == 'en' and w.endswith("'"): continue
        if LANG == 'es': continue
    if w not in cur and re.search(r'(.)\1\1', w): continue
    if w not in cur and not (v and v[1] >= (3 if LANG == 'de' else 8)) and sub.get(w, 0) < 40: continue      # (German: a word made of two is rare, and right)
    # often in the subtitles, yet not in the list: it was taken out by hand, unless the web text has it too
    if w not in cur and sub.get(w, 0) > 1.5 * least and not (v and v[1] >= 15): continue
    if w not in KEEP and (scan(w, sub.get(w, 0)) or glued(w, v[0] if v else 0)): gone0.append(w); continue
    cand[w] = est(w)
for w in ADD: cand[w.lower()] = max(cand.get(w.lower(), 0), 400)

def verb(w):
    """French and Spanish: a verb form that differs from another only by its last accent (passe / passé, llamo / llamó)."""
    if LANG not in ('fr', 'es') or len(w) < 4: return False
    inf = [w + 'r', w[:-1] + 'r'] if LANG == 'fr' else [w[:-1] + 'ar'] if w[-1] in 'aeo' else [w[:-2] + 'ar'] if w[-2:] in ('as', 'es') else []
    if LANG == 'fr' and not w.endswith(('e', 'es')): return False
    for i in inf:
        if cand.get(i, 0) > 30 and i == max((g for g in groups[norm(i)] if g in cand), key=cand.get):
            if LANG == 'fr': return True
            st = i[:-2]; m = re.search(r'[eo](?=[^aeiouáéíóú]*$)', st)      # empezo, conto: the verb says empiezo, cuento
            return not (m and norm(st[:m.start()] + {'e': 'ie', 'o': 'ue'}[m.group()] + st[m.end():] + 'o') in groups)
    return False

typo = {a: b for a, b in slips(cand, LANG, shortest=5, skip=KEEP | {x.lower() for x in ADD}).items() if "'" not in b}
for w in typo: del cand[w]

# the wrong spelling of a common word: no accent or apostrophe
groups = collections.defaultdict(list)
for w in cand: groups[norm(w)].append(w)
gone = []
def strip(w): return re.sub(r'[eéoóaá]s?$', '', w)
for n, g in groups.items():
    if len(g) < 2: continue
    top = max(g, key=cand.get)
    for w in g:
        # (in German "schon", "gross" and in English "were", "its" are words of their own: KEEP)
        plain = sum(ord(c) > 127 or c == "'" for c in w) < sum(ord(c) > 127 or c == "'" for c in top)
        r = {'en': 12, 'fr': 25, 'es': 25, 'de': 25}[LANG]
        if w != top and w not in KEEP and plain and not (strip(w) == strip(top) and verb(w)) and cand[top] > r * cand[w]: gone.append((cand[top], w, top)); cand.pop(w, None)
if LANG == 'fr':                                    # capitals lose their accent on web pages: l'Etat, d'Eglise
    for w in [w for w in cand if re.search(r"'e", w)]:
        for top in groups[norm(w)]:
            if top != w and top in cand and "'é" in top and w in cand: gone.append((cand[top], w, top)); cand[top] += cand.pop(w)
gone.sort(reverse=True)

# German words that are written small in a chat and as a noun or a polite form in web text: the small form comes first
LOWER = set("sie ihr ihnen ihre ihren ihrem ihrer ihres wissen glauben spielen arbeiten fragen essen morgen lieben reden denken schreiben".split())

def shown(w):
    """How [w] is written: its usual capitals, when nearly every use in the middle of a sentence has them. German: both forms when both are common."""
    c = dict(web[w][2]) if w in web else {}
    n = sum(c.values()); low = c.get(w, 0)
    if n < 6 or w in KEEP: return [w]
    best = max((k for k in c if k != w), key=c.get, default=w)
    if best == w: return [w]
    limit = {'en': 0.88, 'de': 0.93}.get(LANG, 0.95)
    if 1 - low / n < limit:
        if LANG == 'de' and len(w) > 2 and 1 - low / n > 0.25: return [best, w] if c[best] > low and w not in LOWER else [w, best]
        return [w]
    title = w[0].upper() + w[1:]
    if best.isupper() and len(w) > 5 and c.get(title, 0) * 6 > c[best]: best = title
    if best.isupper() and len(w) > 6: best = title
    # odd forms (IPhone, McDonald's is right) only when clearly the usual one
    return [best if best in (title, w.upper()) or c[best] >= 2 * c.get(title, 0) else title]

fixed = {}
for x in ADD:
    if x != x.lower(): fixed[x.lower()] = x
EN = pickle.load(open(os.path.join(RAW, 'en_web.pkl'), 'rb')) if LANG != 'en' else {}; ENT = sum(v[0] for v in EN.values()) or 1
rows = []
for w, c in cand.items():
    f = max(cur.get(w, 0) if "'" in w or not web.get(w) else 0, min(250, strength(c)))
    v = web.get(w)
    # an English word of a web page's menus and ads, in another language's list
    foreign = EN and w not in cur and w not in fixed and v and EN.get(w, (0,))[0] / ENT > 6 * v[0] / WEBT
    known_only = foreign or w in KNOWN or (not v and sub.get(w, 0) < {'en': 120, 'fr': 60, 'es': 100, 'de': 45}[LANG] and w not in fixed and c != 400)
    forms = [fixed[w]] if w in fixed else shown(w)
    for k, x in enumerate(forms): rows.append((f - k * 25, c, x, 'B' if known_only else 'A'))
if LANG == 'en': rows = [(250, 1e12, 'I', 'A') if r[2].lower() == 'i' else (r[0], r[1], r[2][0].upper() + r[2][1:], r[3]) if r[2].startswith("i'") else r for r in rows]
rows.sort(key=lambda r: (-r[0], -r[1], r[2])); 
rest = [r for r in rows[TOTAL:] if r[2].lower() in cur]      # a word that was known stays known
rows = rows[:TOTAL] + [(r[0], r[1], r[2], 'B') for r in rest]
with open(OUT, 'w', encoding='utf-8') as o:
    for f, _, w, t in rows: o.write(f"{w}\t{f}" + ("\tB" if t == 'B' else '') + "\n")
low = {r[2].lower() for r in rows}
print(f"{LANG}: {len(rows):,} words, tier B {sum(r[3] == 'B' for r in rows):,}, with capitals {sum(r[2] != r[2].lower() for r in rows):,}, "
      f"with an apostrophe {sum(chr(39) in r[2] for r in rows):,}; new {len(low - set(cur)):,}, left out {len(set(cur) - low):,}")
if os.environ.get('SHOW'):
    print(f'missing spaces and scanning errors {len(gone0)}:', ' '.join(sorted(gone0, key=lambda w: -sub.get(w, 0))[:400]))
    print(f'slips {len(typo)}:', ' '.join(f'{a}>{b}' for a, b in list(typo.items())[:150]))
    print('wrong spellings:', ' '.join(f"{a}>{b}" for _, a, b in gone[:int(os.environ['SHOW'])]))
