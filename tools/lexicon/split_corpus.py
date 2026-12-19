"""
Splits the chat-style sentences (corpus/ar/*.txt, "### topic" headers) into the part the n-grams learn from and a
held-out tenth of every topic that only measures them (eval/heldout_ar.txt). Fixed seed: the split never moves.

  python3 split_corpus.py   -> corpus/train_ar.txt, eval/heldout_ar.txt
"""
import glob, os, random, re, collections
here = os.path.dirname(os.path.abspath(__file__))
topics = collections.defaultdict(list)
for p in sorted(glob.glob(os.path.join(here, 'corpus/ar/*.txt'))):
    cur = None
    for l in open(p, encoding='utf-8-sig'):
        s = l.strip()
        if not s: continue
        m = re.match(r'^#+\s*(\S+)', s)
        if m: cur = m.group(1); continue
        if cur: topics[cur].append(s)
random.seed(42); train = []; held = []; seen = set()
for k in sorted(topics):
    v = [x for x in dict.fromkeys(topics[k]) if x not in seen]; seen.update(v)
    random.shuffle(v); n = max(1, len(v) // 10); held += v[:n]; train += v[n:]
open(os.path.join(here, 'corpus/train_ar.txt'), 'w', encoding='utf-8').write('\n'.join(train) + '\n')
open(os.path.join(here, 'eval/heldout_ar.txt'), 'w', encoding='utf-8').write('\n'.join(held) + '\n')
print('train', len(train), 'held out', len(held))
