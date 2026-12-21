# قواميس الكيبورد (Lens)

الفولدر ده فيه مصادر القواميس والسكريبتات اللي بتبنيها. التطبيق مش بيقرا الملفات النصية دي وهو شغال.
وقت البناء، Gradle بيحوّلها لملف ثنائي `lex_<lang>.bin` (المهمة `genLex<Edition>`، والأداة في `lexgen/`).
الملف ده بيتشحن مضغوط جوه الـ APK، وأول مرة يشتغل التطبيق بيتفك مرة واحدة، وبعدها بيتقري بـ mmap.

## الملفات

| الملف | المحتوى |
|---|---|
| `data/dict_<lang>.txt` أو `.tsv.gz` | `كلمة<TAB>تكرار(1..250)[<TAB>A\|B]`، الأشهر الأول. من غير حرف = A |
| `data/ngrams_<lang>.tsv.gz` | أزواج `سابقة<TAB>تالية<TAB>قوة` وثلاثيات `قبلها<TAB>سابقة<TAB>تالية<TAB>قوة` (القوة 1..12) |
| `extra/add_<lang>.txt` | كلمات بتتزود باليد: كلام حديث المصادر مش لاحقاه |
| `extra/keep_<lang>.txt` | كلمات صح شبه كلمة تانية من غير علامتها (ill، ware)، فما تتشالش |
| `extra/drop_<lang>.txt` | غلطات شائعة موجودة في المصادر، بتتشال عشان تتصحح |
| `extra/known_all.txt` | كلمات صفحات وإعلانات: معروفة بس، وما بتتقترحش |
| `corpus/ar/*.txt` | جمل شات مصري (`### topic` فوق كل موضوع) |
| `corpus/train_ar.txt`، `eval/heldout_ar.txt` | تقسيم ثابت للجمل: 90% للبناء، و10% للقياس بس |
| `app/src/main/assets/seed_<lang>.tsv` | أزواج متختارة باليد، بتتحمّل وقت التشغيل وليها الأولوية |

**الطبقتين:** الطبقة A بتتقترح ويتصحح ليها (العربي: أول 220 ألف). الطبقة B كلمات نادرة "معروفة بس": ما يتحطش تحتها خط، وما تتصححش، بس عمرها ما بتتقترح ولا بتبقى هدف تصحيح. الألفاظ الخارجة كلها في B.

**الحروف الكبيرة:** الكلمة اللي بتتكتب دايمًا بحرف كبير مكتوبة كده في القايمة (Cairo، iPhone، Haus)، والكيبورد بيحط الحرف الكبير لوحده.

**نسخة تانية (edition):** تقدر تبدّل أي ملف من دول بنسخة خاصة بيها في `app/src/<edition>/lexicon/`، بنفس الاسم.

## إعادة البناء من الأول

محتاج Python 3 و`pyarrow` و`numpy`، وحوالي 5GB مساحة لفولدر `RAW` (الفولدر ده مش بيتحط في git)، و8GB رام فاضية لعدّ الأزواج.

العربي:

```bash
python3 fetch.py RAW                          # قوايم الترجمات + نصوص الويب
python3 count_words.py RAW                    # عدد كل كلمة: السطور المصري لوحدها والفصحى لوحدها
python3 vocab_ar.py RAW data/dict_ar.tsv.gz /tmp/dict_ar.tsv.gz && mv /tmp/dict_ar.tsv.gz data/
python3 count_ngrams.py RAW data/dict_ar.tsv.gz
python3 split_corpus.py
python3 ngrams_ar.py RAW
```

باقي اللغات (`en eng` و`fr fra` و`es spa` و`de deu`):

```bash
python3 count_latin.py fr RAW/fra.parquet RAW/fr_web.pkl
python3 vocab_latin.py fr RAW data/dict_fr.txt /tmp/dict_fr.txt && mv /tmp/dict_fr.txt data/
python3 ngrams_latin.py fr RAW/fra.parquet data/dict_fr.txt data/ngrams_fr.tsv.gz
```

- `SHOW=200` قبل `vocab_*.py` بيطبع عينة من اللي اتشال (غلطات، مسافات ناقصة، علامات ناقصة).
- `typos.py` بيشيل الكلمة اللي تكرارها مش أكتر من عدد المرات اللي الناس بتغلط فيها في الكلمة اللي جنبها.
- 1% من صفحات اللغات اللاتيني محجوزة للقياس، ومش بتدخل في العدّ.

وبعدها `./gradlew testPublicReleaseUnitTest`. الاختبارات بتستخدم نفس الملفات اللي البيلد طلّعها.

## القياس

```bash
./gradlew testPublicReleaseUnitTest --tests '*BenchmarkTest*' -Pbench    # وقت التحميل والذاكرة وزمن كل ضغطة
```

## المصادر والتراخيص

- [FrequencyWords](https://github.com/hermitdave/FrequencyWords) (OpenSubtitles 2018). المحتوى CC BY-SA 4.0.
- [FineWeb-2](https://huggingface.co/datasets/HuggingFaceFW/fineweb-2): `arz_Arab` كله، وجزء الاختبار من `fra_Latn` و`spa_Latn` و`deu_Latn`. و[FineWeb](https://huggingface.co/datasets/HuggingFaceFW/fineweb) للإنجليزي (ملف واحد من العينة). الترخيص ODC-By 1.0.
- جمل الشات في `corpus/ar` اتولّدت بمساعدة نموذج لغوي (Gemini)، واتراجعت قبل ما تدخل.
