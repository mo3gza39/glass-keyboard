"""
Reading the web text (FineWeb-2) for the counts: which lines are written in Egyptian Arabic, and which pages to skip.

Most pages labelled arz_Arab are news in standard Arabic. The words people type in a chat are in the other part: blogs,
forums, stories. Every line gets a class from its marker words (مش, عشان, ده…), so the counts can weigh the two apart.
"""
import re
from urllib.parse import urlparse

WORD = re.compile(r'[\u0621-\u063A\u0641-\u064A]+')
# written this way in Egyptian text and (nearly) never in standard Arabic
MARKERS = frozenset("""مش ده دي دى دا اللي اللى إللي عشان علشان ايه إيه أيه ليه كده كدة كدا بتاع بتاعت بتاعي بتاعك بتاعه بتاعتي احنا إحنا
ازاي ازاى إزاي إزاى ازيك لسه لسة دلوقتي دلوقتى دلوقت عايز عايزة عايزه عايزين عاوز عاوزة عاوزه عاوزين مفيش مافيش معنديش معرفش
محدش ماحدش حاجة حاجه حاجات كمان برضه برضو بردو برده بقى بقي بقا اوي أوي قوي شوية شويه امبارح إمبارح النهارده النهاردة انهارده بكره
انتي إنتي انتو انتوا إنتو يعني طب ماشي معلش يلا فين منين امتى إمتى مين ازيكم كويس كويسة وحش عندي فيها ليا علي عليا معايا دول
هقول هنا مكنش مكانش ماكنش كانش بيقول بتقول هيبقى هتبقى يبقى تبقى""".split()) - frozenset("فيها هنا عندي علي مين دول".split())
ADULT = re.compile(r'سكس|محارم|شراميط|طيز|بزاز|نيك |نيك$|xnxx|porn|sex', re.I)

def host(url):
    h = urlparse(url or '').netloc.lower()
    return h[4:] if h.startswith('www.') else h

def usable(url, text):
    """False for adult pages and lists of search words: they flood the counts with words nobody types."""
    return len(ADULT.findall(text)) < 3 and not re.search(r'sex|porn|xnxx|viagra|erectile|levitra|cialis', (url or ''), re.I)

def egyptian(words, page):
    """True when a line's [words] read as Egyptian; [page] is the share of markers on the whole page."""
    if not words: return False
    k = sum(w in MARKERS for w in words)
    return k / len(words) >= 0.04 or (page >= 0.025 and (k > 0 or len(words) < 12))

def page_share(lines):
    n = sum(map(len, lines))
    return sum(w in MARKERS for l in lines for w in l) / n if n else 0.0
