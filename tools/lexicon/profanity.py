def norm(s): return s.translate(str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'}))
# roots matched with common clitics; long and unambiguous only
ROOTS={norm(r) for r in "نيكه نياكه متناك متناكه منيوك منيوكه منايك زبر زبه زبي ازبار كسمك كسم كساس طيز طيزه طياز شرموط شرموطه شراميط شرمطه معرص معرصين عرص خولات لبوه لبوات قحبه قحاب سكس فشخ فشخت يفشخ متفشخ نيج ينيج منيوج بزاز".split()}
# exact forms only (short or with innocent look-alikes)
EXACT={norm(r) for r in "كس زب الزب خول الخول احا يلحس لحس النيك ينيك بينيك ينيكو بينيكو هنيك نيكني".split()}
PRE=["","ال","و","وال","يا","ف","ب","بال","لل"]
SUF=["","ه","ها","هم","ك","كم","ين","ات","ي","و"]
def bad(w):
    p=norm(w)
    if p in EXACT: return True
    for a in PRE:
        if p.startswith(a):
            for b in SUF:
                if p.endswith(b) and len(p)-len(a)-len(b)>=3 and p[len(a):len(p)-len(b)] in ROOTS: return True
    return False
