# قواميس الكيبورد (Lens)

الفولدر ده فيه مصادر القواميس والسكريبتات اللي بتبنيها. التطبيق مش بيقرا الملفات النصية دي وهو شغال.
وقت البناء، Gradle بيحوّلها لملف ثنائي `lex_<lang>.bin` (المهمة `genLex<Edition>`، والأداة في `lexgen/`).
الملف ده بيتشحن مضغوط جوه الـ APK، وأول مرة يشتغل التطبيق بيتفك مرة واحدة، وبعدها بيتقري بـ mmap.

## الملفات

| الملف | المحتوى |
|---|---|
| `data/dict_<lang>.txt` أو `.tsv.gz` | `كلمة<TAB>تكرار(1..250)[<TAB>A\|B]`، الأشهر الأول |
| `data/ngrams_ar.tsv.gz` | أزواج `سابقة<TAB>تالية<TAB>قوة` وثلاثيات `قبلها<TAB>سابقة<TAB>تالية<TAB>قوة` (القوة 1..12) |
| `corpus/ar/*.txt` | جمل شات مصري (`### topic` فوق كل موضوع) |
| `corpus/train_ar.txt`، `eval/heldout_ar.txt` | تقسيم ثابت للجمل: 90% للبناء، و10% للقياس بس |
| `app/src/main/assets/seed_<lang>.tsv` | أزواج متختارة باليد، بتتحمّل وقت التشغيل وليها الأولوية |

**الطبقتين:** الطبقة A فيها أول حوالي 200 ألف كلمة، ودي اللي بتتقترح ويتصحح ليها. الطبقة B كلمات نادرة "معروفة بس": ما يتحطش تحتها خط، وما تتصححش، وما تتقسمش، بس عمرها ما بتتقترح ولا بتبقى هدف تصحيح. الألفاظ الخارجة كلها في B.

**نسخة تانية (edition):** تقدر تبدّل أي ملف من دول بنسخة خاصة بيها في `app/src/<edition>/lexicon/`، بنفس الاسم.

## إعادة بناء العربي من الأول

محتاج Python 3 و`pyarrow` و`numpy`، وحوالي 3GB مساحة لفولدر `RAW` (الفولدر ده مش بيتحط في git).

```bash
python3 fetch.py RAW                     # قايمة الترجمات الكاملة + FineWeb-2 arz_Arab (1.1GB)
python3 count_web.py words RAW           # عدد كل كلمة في نصوص الويب المصري
git show e0502b5:app/src/main/assets/dict_ar.txt > RAW/dict_ar_build11.txt   # قايمة Build 11 (164 ألف) زي ما كانت
python3 vocab_ar.py RAW RAW/dict_ar_build11.txt data/dict_ar.tsv.gz 350000
python3 count_web.py ngrams RAW data/dict_ar.tsv.gz
python3 split_corpus.py
python3 ngrams_ar.py RAW
```

وبعدها `./gradlew testPublicReleaseUnitTest`. الاختبارات بتستخدم نفس الملفات اللي البيلد طلّعها.

## القياس

```bash
./gradlew testPublicReleaseUnitTest --tests '*BenchmarkTest*' -Pbench    # وقت التحميل والذاكرة وزمن كل ضغطة
```

## المصادر والتراخيص

- [FrequencyWords](https://github.com/hermitdave/FrequencyWords) (OpenSubtitles 2018). المحتوى CC BY-SA 4.0.
- [FineWeb-2](https://huggingface.co/datasets/HuggingFaceFW/fineweb-2) `arz_Arab`، ترخيصه ODC-By 1.0.
- جمل الشات في `corpus/ar` اتولّدت بمساعدة نموذج لغوي (Gemini)، واتراجعت قبل ما تدخل.
