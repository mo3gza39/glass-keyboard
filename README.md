<div align="center">

[![release](https://img.shields.io/github/v/release/mo3gza39/glass-keyboard?label=release&style=for-the-badge&color=blue)](https://github.com/mo3gza39/glass-keyboard/releases/latest)
![platform](https://img.shields.io/badge/platform-Android-3DDC84?style=for-the-badge)
![ABI](https://img.shields.io/badge/ABI-universal-grey?style=for-the-badge)
![tests](https://img.shields.io/badge/tests-151%20passing-brightgreen?style=for-the-badge)
![tracking](https://img.shields.io/badge/tracking-none-brightgreen?style=for-the-badge)
[![license](https://img.shields.io/github/license/mo3gza39/glass-keyboard?label=license&style=for-the-badge)](LICENSE)

</div>

<div align="center">

<img src="docs/hero.png" alt="Glass Keyboard بالعربي، الوضع الليلي والعادي" width="800">

</div>

| فاتح · English | زجاجي · بالليل | Liquid · بالليل |
|---|---|---|
| <img src="docs/kb-light-en.png" alt="الثيم الفاتح بالإنجليزي" width="260"> | <img src="docs/kb-glass-dark-en.png" alt="الثيم الزجاجي بالليل" width="260"> | <img src="docs/kb-liquid-dark-ar.png" alt="ثيم Liquid بالليل بالعربي" width="260"> |

<sub>الصور دي الكيبورد نفسه مترسوم بالكود بتاعه (مش تصميم)، والاقتراحات اللي فوق الحروف جاية من القاموس.</sub>

## المميزات

- **مقاسات مدروسة بالبكسل**: الزراير والمسافات وصف الأرقام متقاسة بدقة، مع شريط الضغط المطوّل ومعاينة الحرف
- **Lens، محرك التوقعات**: قاموس كبير، ونموذج لمس بيعرف صباعك نزل فين على الزرار، وبيتعلم من كتابتك، وفاهم البادئات واللواحق العربي
- **تصحيح ذكي**: بيحسب مكان صباعك بالظبط على الزرار، وبيتعلم كلماتك، وبيحترم العامية المصرية (كيفك، هقولك، بيكتبوا)
- **اقتراحات**: كلماتك الأكتر استخدامًا قبل ما تكتب، والكلمة اللي بعدها، وإيموجي من اسمه (ضحك ← 😂)
- **ترجمة جوه الكيبورد** بين الخمس لغات، في أي تطبيق (التفاصيل تحت في "الخصوصية")
- **حافظة** بتحفظ أسبوع مع التثبيت والأقسام، و**وضع تخفي**
- **شريط أدوات بتختار أزراره** من صفحة المزيد، والضغط المطوّل على أي زرار بيوريك اسمه
- **ثيمات**: تلقائي، فاتح، غامق، زجاجي، Liquid، وكلها بتمشي مع الوضع الليلي
- **أصوات** Modern وكلاسيك، و**خطوط إيموجي** (Buffer Emoji وClassic) تتنزل من الإعدادات، وكل خط اتفحص على VirusTotal وبصمته متثبتة في التطبيق
- تحريك المؤشر بالضغط المطوّل على المسافة، وتحديد الكلام بالسحب على زرار المسح

## الخصوصية

- **الكتابة**: الكلام اللي بتكتبه ما بيطلعش من الموبايل، إلا في الحالتين اللي تحت.
- **الترجمة**: لو "ترجمة أونلاين (جوجل)" شغالة (وهي شغالة من الأول)، النص اللي بتكتبه في صندوق الترجمة أو قبل أمر زي `/en` بيتبعت لجوجل، علشان جوجل بيفهم العامية المصرية أحسن بكتير. لو قفلتها، أو مفيش نت، أو في وضع التخفي، الترجمة بتحصل على الموبايل نفسه (Google ML Kit) بعد ما لغاتها تتنزل مرة واحدة: لوحدها على الواي فاي، أو من الإعدادات ← الترجمة على أي نت (بيسألك الأول لو على باقة الموبايل).
- **الـGIF**: كلمة البحث بتروح لـ GIPHY. في وضع التخفي ما بيتبعتش الكلمة اللي بتكتبها.
- **اللي ما بيتعلمش**: وضع التخفي، وخانات الباسورد، وخانات الأرقام والتليفون والتاريخ (الكروت والـ PIN بتتكتب فيها). وأي رقم شكله رقم كارت ما بيتحفظش في أي خانة.
- **النسخة الاحتياطية**: أندرويد بيعمل نسخة احتياطية للتطبيقات على **حساب جوجل اللي على الموبايل نفسه** (مش حساب صاحب التطبيق)، ومتشفّرة بقفل الشاشة. فيها الكلمات اللي الكيبورد اتعلمها والإعدادات، علشان ترجع لو نقلت لموبايل جديد. **مش فيها**: الحافظة، والأرقام والأكواد اللي اتعلمها، وخطوط الإيموجي.
- **مسح كل حاجة**: الإعدادات ← الخصوصية ← "امسح كل بياناتي".

## التنزيل

نزّل آخر نسخة **Build** من صفحة [Releases](../../releases)، وثبّتها، وبعدين:

1. فعّل الكيبورد: إعدادات الموبايل ← النظام ← لوحة المفاتيح ← Glass Keyboard Build.
2. اختاره ككيبورد أساسي (أو افتح التطبيق وهو هيوديك للخطوتين دول).
3. مرة واحدة بس: لو كان عندك نسخة قبل Build 1، امسحها الأول لأن مفتاح التوقيع اتغير.

<details>
<summary><b>للمطورين: البناء والإصدار</b></summary>

محتاج JDK 17 و Android SDK (platform 35).

```
./gradlew assemblePublicRelease      # الـ APK في app/build/outputs/apk/public/release/
./gradlew testPublicReleaseUnitTest lintPublicRelease
```

علشان الـ APK يطلع متوقّع، اكتب في `local.properties` (الملف ده مش بيترفع على git):

```
release.storeFile=/path/to/glass-release.jks
release.storePassword=…
release.keyAlias=glass
release.keyPassword=…
giphy.key=…    # اختياري: من غيره زرار الـGIF ما بيظهرش
```

**إصدار جديد:** زوّد `buildNumber` في `versions.properties`، واكتب الجديد في `BUILD_NOTES.md`، وارفع على `main`. GitHub بيشغّل الاختبارات والـ lint، وبعدين يبني ويوقّع وينشر الإصدار. الـ Secrets المطلوبة: `KEYSTORE_BASE64` و`KEYSTORE_PASSWORD` و`KEY_ALIAS` و`KEY_PASSWORD` و`GIPHY_API_KEY`.

**صور الـ README:** `./gradlew testPublicReleaseUnitTest --tests '*ScreenshotsTest*' -Pscreenshots` بيرسم الكيبورد بثيماته في `docs/`.

</details>

---

<div align="center">

صنعه **سعيد** · Created by Saeed

</div>
