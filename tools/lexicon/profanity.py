def norm(s): return s.translate(str.maketrans({'أ':'ا','إ':'ا','آ':'ا','ٱ':'ا','ة':'ه','ى':'ي','ئ':'ي','ؤ':'و'}))
# roots matched with common clitics; long and unambiguous only
ROOTS={norm(r) for r in "نيكه نياكه متناك متناكه منيوك منيوكه منايك زبر زبه زبي ازبار كسمك كسم كساس طيز طيزه طياز شرموط شرموطه شراميط شرمطه معرص معرصين عرص خولات لبوه لبوات قحبه قحاب سكس فشخ فشخت يفشخ متفشخ نيج ينيج منيوج بزاز افشخ فشخه فشخك تفشخ هفشخ هيفشخ افشخك مفشوخ تناكه اتناك اتناكت بتتناك تتناك يتناك نياك نيكني نيكها انيكك ينيكها ينيكك بينيكها كسك كسها كساس زبك زبره معرصه عرصه لبوتي شخاخ".split()}
# exact forms only (short or with innocent look-alikes)
EXACT={norm(r) for r in "كس زب الزب خول الخول احا يلحس لحس النيك ينيك بينيك ينيكو بينيكو هنيك نيكني".split()}
PRE=["","ال","و","وال","يا","ف","ب","بال","لل"]
SUF=["","ه","ها","هم","ك","كم","ين","ات","ي","و"]
# anywhere in the word: glued search words of adult sites (صورسكس)
INSIDE=[norm(r) for r in "سكس شرميط شراميط شرموط قحبات قحبه طيز منيوك متناك محارمس بزاز".split()]
OK_INSIDE={norm(r) for r in "البزاز بزازين بزازة ارسكسون بروسكسيس".split()}
def bad(w):
    p=norm(w)
    if p not in OK_INSIDE and any(r in p for r in INSIDE): return True
    if p in EXACT: return True
    for a in PRE:
        if p.startswith(a):
            for b in SUF:
                if p.endswith(b) and len(p)-len(a)-len(b)>=3 and p[len(a):len(p)-len(b)] in ROOTS: return True
    return False
