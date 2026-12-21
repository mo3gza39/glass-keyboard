"""
Finds the words of a count table that are only slips of a far more common word: neighbouring key, two letters swapped, a
letter left out or doubled. [counts] -> {slip: the word it stands for}. A word is a slip when it is seen no more often than
people mistype the words next to it; real rare words are seen more.
"""
ROWS = {
    'ar': ["ضصثقفغعهخحجد", "شسيبلاتنمكط", "ئءؤرىةوزظ"],
    'en': ["qwertyuiop", "asdfghjkl", "zxcvbnm"], 'es': ["qwertyuiop", "asdfghjklñ", "zxcvbnm"],
    'fr': ["azertyuiop", "qsdfghjklm", "wxcvbn"], 'de': ["qwertzuiop", "asdfghjkl", "yxcvbnm"],
}
SWAP, NEAR, OUT, TWICE = 2e-4, 6e-5, 1e-4, 1e-4       # how often one given slip is made, per use of the word

def near_keys(lang):
    pos = {c: (x + 0.4 * y, y) for y, r in enumerate(ROWS[lang]) for x, c in enumerate(r)}
    return {c: [d for d in pos if d != c and abs(pos[c][0] - pos[d][0]) <= 1.1 and abs(pos[c][1] - pos[d][1]) <= 1] for c in pos}

def slips(counts, lang, shortest=4, skip=()):
    near = near_keys(lang); letters = list(near); out = {}; get = counts.get
    for w, c in counts.items():
        n = len(w)
        if n < shortest or w in skip: continue
        exp = 0.0; best = 0; src = None
        def see(v, rate):
            nonlocal exp, best, src
            k = get(v)
            if k and k > 300 * c:
                exp += k * rate
                if k > best: best = k; src = v
        for i in range(n):
            a, b = w[:i], w[i + 1:]; ch = w[i]
            for d in near.get(ch, ()): see(a + d + b, NEAR)
            if i < n - 1 and w[i + 1] != ch: see(a + w[i + 1] + ch + w[i + 2:], SWAP)
            if i and w[i - 1] == ch: see(a + b, TWICE)
        if c <= 60 or n > 6:
            for i in range(1, n):                      # a letter left out
                a, b = w[:i], w[i:]
                for d in letters: see(a + d + b, OUT)
        if exp > 1.4 * c: out[w] = src
    return out
