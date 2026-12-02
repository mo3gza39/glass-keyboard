package com.glass.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

@Suppress("DEPRECATION")
class SettingsActivity : Activity() {
    private val prefs by lazy { Prefs.of(this) }
    private lateinit var col: LinearLayout
    /** Where each page was scrolled to ("" = the main page), so going back lands where you left it. */
    private val scrollPos = HashMap<String, Int>()
    private var builtFor: String? = null
    /** The first build after the activity was recreated: the page opens where it was, not from the top. */
    private var restoreScroll = false
    private var learnedCache = -1
    private var learnedAt = 0L
    private var scroll: ScrollView? = null
    private var dark = false
    /** null = the main page (list of headings); otherwise the heading whose page is open. */
    private var page: String? = null
    private val pages = linkedMapOf(
        "الشكل" to (R.drawable.ic_theme to "الثيم، الخلفية الزجاجية، معاينة الحروف"),
        "اللغات" to (R.drawable.ic_globe to "اللغات المفعّلة، شكل الحروف، القواميس"),
        "التصحيح والتوقع" to (R.drawable.ic_edit to "التصحيح التلقائي، الاقتراحات، الملء التلقائي"),
        "الحافظة" to (R.drawable.ic_clipboard to "أقسام، بحث، تثبيت، مدة الحفظ"),
        "الاختصارات" to (R.drawable.ic_sliders to "اختصارات النص، إيميلاتك، الأوامر السريعة"),
        "السحب والإيماءات" to (R.drawable.ic_keyboard to "السحب على المسافة، التراك باد، سحب المسح"),
        "الصوت والاهتزاز" to (R.drawable.ic_sound to "صوت Modern أو كلاسيك، العلو، الاهتزاز"),
        "الإيموجي" to (R.drawable.ic_emoji to "خطوط الإيموجي"),
        "الترجمة" to (R.drawable.ic_translate to "تنزيل اللغات للترجمة من غير نت"),
        "الخصوصية" to (R.drawable.ic_shield to "التعلّم، تصدير ومسح بياناتك"),
        "عن التطبيق" to (R.drawable.ic_info to "الإصدار والمصادر"),
    )

    // Dark: deep navy, slate cards, one soft indigo accent. Light: Claude's warm paper tones, with the picture's navy
    // in place of the orange as the one accent. The settings follow the phone's day / night setting.
    private val bg get() = if (dark) 0xFF111827.toInt() else 0xFFEEF1F6.toInt()
    private val card get() = if (dark) 0xFF1E293B.toInt() else 0xFFFFFFFF.toInt()
    private val tileIcon get() = if (dark) 0xFF273449.toInt() else 0xFFEAEEFB.toInt()
    private val fg get() = if (dark) 0xFFF1F5F9.toInt() else 0xFF111827.toInt()
    private val muted get() = if (dark) 0xFF94A3B8.toInt() else 0xFF5B6474.toInt()
    private val faint get() = if (dark) 0xFF64748B.toInt() else 0xFF9AA3B2.toInt()
    private val divider get() = if (dark) 0xFF2B384C.toInt() else 0xFFE5E9F0.toInt()
    private val chip get() = if (dark) 0xFF0F172A.toInt() else 0xFFF1F4F9.toInt()
    private val acc get() = if (dark) 0xFFA5B4FC.toInt() else 0xFF4F46E5.toInt()
    /** Tappable text: the accent in the dark; in the light a clearer blue, because the navy is too close to the body text to tell it apart. */
    private val link get() = if (dark) acc else 0xFF4F46E5.toInt()
    /** Text on an [acc] background. */
    private val onAcc get() = if (dark) 0xFF111827.toInt() else 0xFFFAF9F5.toInt()
    private val good get() = if (dark) 0xFF22C55E.toInt() else 0xFF15803D.toInt()
    private val ripple get() = if (dark) 0x22FFFFFF else 0x14000000
    /** Light cards get a hairline edge, as Claude's do; dark ones stand out on their own. */
    private fun cardBg(r: Float) = GradientDrawable().apply { setColor(card); cornerRadius = r; if (!dark) setStroke(dp(1), divider) }
    private val semi = Fonts.w(600)
    private val bold = Fonts.w(700)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    /** Dialogs follow the phone's day / night setting, like the page under them. */
    private val dialogTheme get() = if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    companion object {
        /** Words in each language's dictionary (read once, in the background). */
        private val dictSize = java.util.concurrent.ConcurrentHashMap<String, Int>()
        const val EXTRA_PAGE = "page"
        /** Turn on when the GitHub repository is made public: "Know more about us" then shows in About. */
        const val PROJECT_PUBLIC = false
        const val PICK_BG = 1; const val PICK_FONT = 2; const val EXPORT_LEARNED = 3; const val IMPORT_LEARNED = 4
    }

    private var downloading = false
    /** This activity, for the translated texts in the rows below. */
    private val a: SettingsActivity get() = this

    /**
     * Downloads [f] into the emoji fonts. The file is accepted only if it is exactly the one that was checked (its SHA-256),
     * so an error page or a file swapped on the server is never installed.
     */
    private fun downloadFont(f: RemoteFont, row: LinearLayout) {
        if (downloading) return
        downloading = true
        val sub = row.findViewWithTag<TextView>("sub")
        sub.visibility = View.VISIBLE
        sub.text = L.t(a, "بيبدأ التنزيل…")
        val file = java.io.File(Glass.emojiDir(this), f.fileName)
        Thread {
            val tmp = java.io.File(cacheDir, "font.part")
            val ok = runCatching {
                val conn = java.net.URL(f.url).openConnection() as java.net.HttpURLConnection
                try {
                    conn.instanceFollowRedirects = true; conn.connectTimeout = 20000; conn.readTimeout = 30000
                    if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong
                    val md = java.security.MessageDigest.getInstance("SHA-256")
                    conn.inputStream.use { inp -> tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var last = -1
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); md.update(buf, 0, n); done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else -1
                            if (pct != last) { last = pct; runOnUiThread { sub.text = if (pct >= 0) L.f(a, L.t(a, "بينزّل… {0}%"), pct) else L.f(a, L.t(a, "بينزّل… {0} ميجا"), done / 1048576) } }
                        }
                    } }
                    val hash = md.digest().joinToString("") { "%02x".format(it) }
                    if (hash != f.sha256 || !FontCheck.isFont(tmp)) error("not the checked file")
                } finally { conn.disconnect() }
                tmp.copyTo(file, overwrite = true)
            }.isSuccess
            tmp.delete()
            runOnUiThread {
                downloading = false
                if (isDestroyed) return@runOnUiThread
                if (ok) { prefs.edit().putString("emoji_font", file.name).apply(); Toast.makeText(this, L.f(this, L.t(a, "{0} اتنزل واتختار"), f.name), Toast.LENGTH_SHORT).show(); build() }
                else sub.text = L.t(a, "التنزيل فشل. اتأكد من النت وجرّب تاني.")
            }
        }.start()
    }

    /** On mobile data, a big download asks first ("~[mb] MB from your mobile data"); on Wi-Fi it starts right away. */
    private fun confirmData(mb: String, go: () -> Unit) {
        if (!Net.metered(this)) { go(); return }
        android.app.AlertDialog.Builder(this, dialogTheme).setTitle(L.t(a, "مش على واي فاي"))
            .setMessage(L.f(a, L.t(a, "التنزيل ده حوالي {0} ميجا وهينزل من باقة الموبايل. تكمّل؟"), mb))
            .setPositiveButton(L.t(a, "نزّل")) { _, _ -> go() }
            .setNegativeButton(L.t(a, "إلغاء"), null).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.migrate(prefs)
        intent?.getStringExtra(EXTRA_PAGE)?.let { page = it }
        // turned the screen / the system closed the page in the background: the page and where it was scrolled come back
        if (savedInstanceState != null) {
            page = savedInstanceState.getString("page")
            savedInstanceState.getBundle("scroll")?.let { b -> b.keySet().forEach { scrollPos[it] = b.getInt(it) } }
            restoreScroll = true
        }
        dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        window.decorView.layoutDirection = L.dir(this)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val light = if (dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                (if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)
        }
    }

    override fun onResume() { super.onResume(); build() }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page)
        val here = page ?: ""
        scroll?.let { scrollPos[here] = it.scrollY }
        out.putBundle("scroll", Bundle().also { b -> scrollPos.forEach { (k, v) -> b.putInt(k, v) } })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PAGE)?.let { page = it }
    }

    // ------------------------------------------------------------------ page
    private fun build() {
        // the same page built again (a switch was flipped): stay put; another page: its own spot (inner pages from the top)
        val key = page ?: ""
        val cur = scroll?.scrollY ?: 0
        builtFor?.let { scrollPos[it] = cur }
        val target = if (builtFor == key) cur else if (key.isEmpty() || restoreScroll) scrollPos[key] ?: 0 else 0
        restoreScroll = false
        builtFor = key
        updateBack()
        val sv = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true; clipToPadding = false }
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = L.dir(this@SettingsActivity) }
        sv.addView(col)
        sv.setOnApplyWindowInsetsListener { v, insets ->
            val (t, b) = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).let { it.top to it.bottom }
            else insets.systemWindowInsetTop to insets.systemWindowInsetBottom
            col.setPadding(dp(16), t + dp(12), dp(16), b + dp(28)); insets
        }
        setContentView(sv)
        scroll = sv
        // after the page is laid out (before that the scroll range is empty and the position is lost)
        sv.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() { sv.viewTreeObserver.removeOnGlobalLayoutListener(this); sv.scrollTo(0, target) }
        })
        // no text box takes the focus by itself: a focused box makes the page jump to it
        col.isFocusableInTouchMode = true; col.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS; col.requestFocus()

        val imm = getSystemService(InputMethodManager::class.java)
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = SpellSetup.isThisApp(this, Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD))

        if (page == null) { header(); previewCard(enabled && current) } else pageHeader(page!!)
        if (page == "الحافظة") { clipPage(); return }

        // on the main page only what still needs doing; nothing at all once the keyboard is on and its checker chosen
        if (page == null && (!enabled || !current || !SpellSetup.isOurs(this))) section("التشغيل") {
            if (!enabled) actionRow(L.t(this@SettingsActivity, "فعّل الكيبورد"), L.t(this@SettingsActivity, "من إعدادات أندرويد للكيبوردات"), "⚠️") {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
            if (!current) actionRow(L.t(this@SettingsActivity, "اختاره ككيبورد أساسي"), null, "⚠️") { imm.showInputMethodPicker() }
            // The red underlines on Arabic came from the phone's spell checker, which checks every text field in the phone's only
            // system language (English). The keyboard brings its own checker, which leaves Arabic alone. Nothing is shown here
            // while it is the chosen one; the rows come back if it is not (a new phone, a reset).
            if (!SpellSetup.isOurs(this@SettingsActivity)) {
                actionRow(L.t(this@SettingsActivity, "مدقق الإملاء"),
                    L.t(this@SettingsActivity, "مدقق الموبايل بيحط خط أحمر تحت العربي. اضغط، ادخل المدقق الإملائي، واختار Glass Keyboard"), "⚠️") {
                    runCatching { startActivity(Intent("android.settings.SPELL_CHECKER_SETTINGS")) }
                        .onFailure { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                }
                if (!SpellSetup.canWrite(this@SettingsActivity)) actionRow(L.t(this@SettingsActivity, "اختيار المدقق تلقائيًا (أمر واحد)"),
                    L.t(this@SettingsActivity, "من الكمبيوتر، مرة واحدة، والموبايل موصّل: الأمر ده بيخلي الكيبورد يختار مدققه بنفسه. اضغط عشان تنسخه") + "\n" + SpellSetup.adbCommand(this@SettingsActivity), null) {
                    getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("adb", SpellSetup.adbCommand(this@SettingsActivity)))
                    Toast.makeText(this@SettingsActivity, L.t(this@SettingsActivity, "اتنسخ"), Toast.LENGTH_SHORT).show()
                }
                else actionRow(L.t(this@SettingsActivity, "اختار مدقق الكيبورد دلوقتي"), L.t(this@SettingsActivity, "الصلاحية متاحة: بيختاره الكيبورد من غير ما تدخل الإعدادات"), null) {
                    val ok = SpellSetup.select(this@SettingsActivity)
                    Toast.makeText(this@SettingsActivity, L.t(this@SettingsActivity, if (ok) "اتختار" else "ما اتغيرش"), Toast.LENGTH_SHORT).show()
                    build()
                }
            }
        }

        section("الشكل") {
            segmentRow(L.t(this@SettingsActivity, "الثيم"), listOf("auto" to L.t(this@SettingsActivity, "تلقائي"), "light" to L.t(this@SettingsActivity, "فاتح"), "dark" to L.t(this@SettingsActivity, "غامق"), "glass" to L.t(this@SettingsActivity, "زجاجي"), "liquid" to "Liquid"), prefs.getString(Prefs.THEME, "auto")) {
                prefs.edit().putString(Prefs.THEME, it).apply()
            }
            val hasBg = Glass.bgFile(this@SettingsActivity).exists()
            actionRow(if (hasBg) L.t(this@SettingsActivity, "غيّر صورة الخلفية الزجاجية") else L.t(this@SettingsActivity, "اختار صورة للخلفية الزجاجية"), L.t(this@SettingsActivity, "الصورة بتتعمل عليها blur تحت الزراير"), null) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_BG)
            }
            if (hasBg) actionRow(L.t(this@SettingsActivity, "ارجع للخلفية الافتراضية"), null, null) { Glass.bgFile(this@SettingsActivity).delete(); build() }
            rangeRow(L.t(this@SettingsActivity, "حجم الكيبورد"), Prefs.HEIGHT, 100, 70, 140, "%", resetTo = 105)
            switchRow(L.t(this@SettingsActivity, "الرموز الصغيرة على الحروف"), L.t(this@SettingsActivity, "زي % و # و ١ فوق كل حرف. بتفضل موجودة بالضغط المطوّل"), Prefs.HINTS, true)
            switchRow(L.t(this@SettingsActivity, "Blur حقيقي ورا الكيبورد"), L.t(this@SettingsActivity, "لثيم Liquid، على أندرويد ١٢ وطالع لو الموبايل بيدعمه"), Prefs.REAL_BLUR, true)
            switchRow(L.t(this@SettingsActivity, "معاينة الحرف فوق الزرار"), null, Prefs.POPUP, true)
            segmentRow(L.t(this@SettingsActivity, "شكل الأرقام"), listOf("ar" to L.t(this@SettingsActivity, "عربي ١٢٣"), "en" to "English 123"), prefs.getString(Prefs.DIGITS, "ar")) {
                prefs.edit().putString(Prefs.DIGITS, it).apply()
            }
            note(L.t(this@SettingsActivity, "الضغط المطوّل على الرقم بيفتح الشكل التاني والكسور (½ ¼ ¾)"))
            switchRow(L.t(this@SettingsActivity, "صف إيموجي فوق الحروف"), L.t(this@SettingsActivity, "أكتر ٨ إيموجي بتستخدمهم، بضغطة واحدة"), Prefs.EMOJI_ROW, false)
        }

        section("الصوت والاهتزاز") {
            segmentRow(L.t(this@SettingsActivity, "صوت الضغط"), listOf("modern" to "Modern", "classic" to L.t(this@SettingsActivity, "كلاسيك"), "off" to L.t(this@SettingsActivity, "بدون")), prefs.getString(Prefs.SOUND, "modern")) {
                prefs.edit().putString(Prefs.SOUND, it).apply()
            }
            rangeRow(L.t(this@SettingsActivity, "علو الصوت"), Prefs.VOLUME, 60, 0, 100, "%")
            switchRow(L.t(this@SettingsActivity, "اهتزاز مع الضغط"), null, Prefs.HAPTIC, false)
            note(L.t(this@SettingsActivity, "الصوت مش بيشتغل والموبايل على الصامت أو الهزاز."))
        }

        section("اللغات") {
            // the keyboard as a whole is Arabic; switching gives English merged with one more language (or English alone)
            segmentRow(L.t(a, "اللغة الأجنبية"), listOf("" to L.t(a, "حسب اللغات المفعّلة"), "es" to "Eng / Esp", "de" to "Eng / Deu", "fr" to "Eng / Fra"), Prefs.second(prefs)) {
                prefs.edit().putString(Prefs.SECOND, it).apply(); build()
            }
            val pair = Prefs.second(prefs)
            if (pair.isNotEmpty()) note(L.t(a, "الكيبورد عربي، ولما تبدّل اللغة بيفتح الإنجليزي مدموج مع اللغة التانية: حروفها وتشكيلاتها والاقتراحات بتاعتها كلها على نفس اللوحة"))
            header(L.t(a, "اللغات المفعّلة"))
            val on = Prefs.enabledLangs(prefs).toMutableList()
            val shown = if (pair.isNotEmpty()) listOf("ar", "en", pair) else Prefs.ALL_LANGS
            shown.forEach { l ->
                val sub = langInfo(l)
                val row = if (pair.isNotEmpty()) infoRowRaw(Prefs.LANG_NAMES[l]!!, sub)
                else switchRowRaw(Prefs.LANG_NAMES[l]!!, sub, l in on) { c ->
                    if (c) on.add(l) else on.remove(l)
                    if (on.isEmpty()) { on.add(l); build(); return@switchRowRaw }
                    prefs.edit().putString(Prefs.LANGS, Prefs.ALL_LANGS.filter { it in on }.joinToString(",")).apply(); build()
                }
                fillDictSize(l, row)
            }
            // per language: the shape of the letters and its own auto-correct
            val active = if (pair.isNotEmpty()) listOf("ar", "en") else on
            active.forEach { l ->
                val name = if (l == "en" && pair.isNotEmpty()) "English / ${Prefs.LANG_NAMES[pair]}" else Prefs.LANG_NAMES[l]!!
                header(name)
                if (l != "ar") segmentRow(L.t(a, "شكل الحروف"), listOf("qwerty" to "QWERTY", "azerty" to "AZERTY", "qwertz" to "QWERTZ"), Prefs.layout(prefs, l)) {
                    prefs.edit().putString(Prefs.layoutKey(l), it).apply(); build()
                }
                switchRow(L.t(a, "التصحيح التلقائي"), null, Prefs.autocorrectKey(l), true)
            }
            note(L.t(a, "العربي فيه قاموس فصحى وعامية مصرية، والكلمات اللي بتكتبها بتتضاف عليه. اللغات الأجنبية بتتكتب بحروف QWERTY أو AZERTY أو QWERTZ."))
        }

        section("التصحيح والتوقع") {
            switchRow(L.t(a, "التصحيح التلقائي"), L.t(a, "بيصلّح الكلمة لما تدوس مسافة، وتقدر ترجّعها بزرار المسح"), Prefs.AUTOCORRECT, true)
            switchRow(L.t(a, "شريط الاقتراحات"), L.t(a, "الكلمة الجاية والتصحيحات والإيموجي فوق الحروف"), Prefs.SUGG, true)
            note(L.t(a, "التصحيح لكل لغة لوحدها من صفحة اللغات."))
            if (Build.VERSION.SDK_INT >= 30) switchRow(L.t(a, "اقتراحات الملء التلقائي"),
                L.t(a, "الباسوردات والكروت والعناوين المحفوظة في مدير الباسوردات بتظهر فوق الحروف في خانات الدخول والدفع"), Prefs.INLINE_AUTOFILL, true)
        }

        section("السحب والإيماءات") {
            switchRow(L.t(a, "السحب على المسافة لتغيير اللغة"), L.t(a, "لو شغال زرار 🌐 بيختفي"), Prefs.SWIPE, true)
            infoRow(L.t(a, "التراك باد"), L.t(a, "اضغط مطوّل على المسافة وحرّك صباعك في أي اتجاه: المؤشر بيتحرك معاك"))
            infoRow(L.t(a, "سحب المسح"), L.t(a, "اسحب من زرار المسح ناحية الحروف: بيحدد كلمة كلمة، وسيب عشان تمسحهم. ارجع لمكانك عشان تلغي"))
            infoRow(L.t(a, "مسافتين"), L.t(a, "مسافتين ورا بعض بيكتبوا نقطة ومسافة"))
        }

        section("الاختصارات") {
            header(L.t(a, "اختصارات النص"))
            note(L.t(a, "اكتب الاختصار ودوس مسافة: بيتحوّل للنص كله. وانت بتكتب أوله بيظهر في الاقتراحات."))
            val list = Snippets.parse(prefs.getString(Prefs.SNIPPETS, null)).toMutableList()
            list.forEachIndexed { i, sn ->
                actionRow(sn.key, sn.text.preview(60), "✕") { editSnippet(list, i) }.also { row ->
                    (row.getChildAt(row.childCount - 1) as TextView).setOnClickListener {
                        list.removeAt(i); prefs.edit().putString(Prefs.SNIPPETS, Snippets.encode(list)).apply(); build()
                    }
                }
            }
            actionRow(L.t(a, "ضيف اختصار"), null, "+") { editSnippet(list, -1) }
            header(L.t(a, "إيميلاتك"))
            textField(L.t(a, "إيميل أو أكتر، كل واحد في سطر"), Prefs.MY_EMAILS, multi = true)
            note(L.t(a, "في خانات الإيميل بتظهر إيميلاتك الأول، وبعد @ بيكمّل gmail.com وغيره."))
            header(L.t(a, "الأوامر السريعة"))
            switchRow(L.t(a, "الأوامر السريعة"), L.t(a, "اكتب في آخر السطر ودوس مسافة: ‎/en‎ بيترجم السطر للإنجليزي (و ‎/ar /fr /es /de‎)، و ‎/fix‎ بيصلّح إملاه"), Prefs.COMMANDS, true)
        }

        section("الإيموجي") {
            val active = Glass.activeEmojiFont(this@SettingsActivity)
            emojiRow(L.t(this@SettingsActivity, "إيموجي الموبايل"), null, active == null, null) { prefs.edit().putString("emoji_font", "").apply(); build() }
            Glass.emojiFonts(this@SettingsActivity).forEach { f ->
                val face = runCatching { Typeface.createFromFile(f) }.getOrNull()
                emojiRow(f.nameWithoutExtension, face, active?.name == f.name, f.name) { prefs.edit().putString("emoji_font", f.name).apply(); build() }
            }
            // Ready-made fonts you can download straight into the keyboard; each one was checked on VirusTotal.
            RemoteFont.ALL.forEach { f ->
                val file = java.io.File(Glass.emojiDir(this@SettingsActivity), f.fileName)
                if (file.exists()) return@forEach
                val row = actionRow(L.f(a, L.t(a, "نزّل {0}"), f.name), L.f(a, L.t(a, "الحجم {0} ميجا · محتاج نت"), f.sizeMb), "↓") {}
                row.setOnClickListener { confirmData(f.sizeMb.toString()) { downloadFont(f, row) } }
                actionRow(L.t(a, "اتفحص على VirusTotal ✓"), L.f(a, L.t(a, "تقرير الفحص لملف {0}"), f.name), "›") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(f.scan))) }
                }
            }
            actionRow(L.t(this@SettingsActivity, "ضيف خط إيموجي من الموبايل"), L.t(this@SettingsActivity, "أي خط إيموجي ‎.ttf‎ على الموبايل"), "+") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FONT)
            }
            note(L.t(this@SettingsActivity, "الخط ده بيغيّر شكل الإيموجي جوه الكيبورد بس. اللي بيستقبل الرسالة بيشوفها بخط موبايله."))
            // V only: the GIF key is typed once and kept encrypted on this phone (Build has it built in)
            if (BuildConfig.USER_GIPHY_KEY && BuildConfig.GIPHY_KEY.isEmpty()) {
                header("GIF")
                val stored = GifKey.isStored(a)
                actionRow(L.t(a, "مفتاح GIPHY"), L.t(a, if (stored) "متسجّل ومتشفّر على الموبايل ✓" else "اكتبه مرة واحدة علشان بحث الـGIF يشتغل"), if (stored) "✕" else "+") {
                    if (stored) { GifKey.clear(a); build(); return@actionRow }
                    askText(L.t(a, "مفتاح GIPHY"), "", secret = true) { k -> runCatching { GifKey.save(a, k) }; build() }
                }
            }
        }

        section("الترجمة") {
            switchRow(L.t(this@SettingsActivity, "ترجمة أونلاين (جوجل)"), L.t(this@SettingsActivity, "أدق بكتير في العامية. الكلام بيتبعت لجوجل. من غير نت أو في وضع التخفي بيترجم على الموبايل"), Prefs.TR_ONLINE, true)
            val status = actionRow(L.t(this@SettingsActivity, "نزّل لغات الترجمة"), L.t(this@SettingsActivity, "مرة واحدة، حوالي ٣٠ ميجا لكل لغة، وبعدها بتشتغل من غير نت"), "↓") {}
            status.setOnClickListener { confirmData((Prefs.enabledLangs(prefs).count { it != "en" } * 30).toString()) {
                val sub = status.findViewWithTag<TextView>("sub")
                sub.text = L.t(this@SettingsActivity, "بينزّل…")
                Translate.downloadAll(Prefs.enabledLangs(prefs)) { ok, fail ->
                    sub.text = if (fail == 0) L.t(this@SettingsActivity, "اللغات نزلت ✓ الترجمة جاهزة من غير نت") else L.f(this@SettingsActivity, L.t(this@SettingsActivity, "نزل {0} ومنزلش {1}. اتأكد من النت وجرّب تاني."), ok, fail)
                }
            } }
        }

        section("الخصوصية") {
            header(L.t(a, "بيفضل على الموبايل"))
            note(L.t(a, "كل اللي بتكتبه بيفضل على الموبايل. الكلمات اللي اتعلمها والإعدادات بتدخل في نسخة جوجل الاحتياطية بتاعة الحساب اللي على الموبايل (متشفّرة بقفل الشاشة)، علشان ترجع لو نقلت لموبايل جديد. الحافظة والأرقام اللي اتعلمها وخطوط الإيموجي ما بتدخلش فيها."))
            header(L.t(a, "بيتبعت برّه"))
            note(L.t(a, "الترجمة الأونلاين (لو شغّالة): النص اللي بتترجمه بيروح لجوجل. بحث الـGIF: كلمة البحث بتروح لـGIPHY. وتنزيل لغات الترجمة والخطوط. غير كده مفيش حاجة بتطلع."))
            header(L.t(a, "التعلّم"))
            switchRow(L.t(a, "اتعلّم من كتابتي"), L.t(a, "الكلمات الجديدة والأرقام والكلمات اللي بتيجي ورا بعض. لو قفلته الكيبورد بيفضل يقترح من اللي اتعلمه قبل كده"), Prefs.LEARN, true)
            actionRow(L.t(a, "امسح الكلمات اللي اتعلمها"), L.t(a, "الكيبورد بيتعلم الكلمات والأرقام والرموز وإنت بتكتب، إلا في وضع التخفي وخانات الباسورد والأرقام. أرقام الكروت ما بتتحفظش أبداً"), null) {
                Prefs.ALL_LANGS.forEach { Dictionary(a, it).clearLearned() }
                TokenStore.clearAll(filesDir)
                Toast.makeText(a, L.t(a, "اتمسحت"), Toast.LENGTH_SHORT).show()
            }
            infoRow(L.t(a, "وضع التخفي"), L.t(a, "من زرار التخفي في الشريط: مفيش تعلّم، ولا حفظ في الحافظة، ولا ترجمة أونلاين. بيشتغل لوحده في خانات الباسورد والخانات الخاصة"))
            actionRow(L.t(a, "الحافظة"), L.t(a, "مدة الحفظ والأقسام من صفحة الحافظة"), "›") { page = "الحافظة"; build() }
            header(L.t(a, "بياناتك"))
            actionRow(L.t(a, "صدّر الكلمات والأرقام اللي اتعلمها"), L.t(a, "ملف واحد تحفظه وترجّعه بعد كده أو على موبايل تاني"), null) {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, Backup.FILE_NAME), EXPORT_LEARNED)
            }
            actionRow(L.t(a, "استورد من ملف"), L.t(a, "بيضيف على اللي عندك من غير ما يمسح حاجة"), null) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_LEARNED)
            }
            var armed = false
            val wipe = actionRow(L.t(a, "امسح كل بياناتي"), L.t(a, "الكلمات المتعلمة والحافظة (والمثبّت) وتاريخ الإيموجي. الإعدادات والاختصارات بتفضل"), null) {}
            (wipe.findViewWithTag<TextView>("title")).setTextColor(Color.rgb(226, 72, 72))
            wipe.setOnClickListener {
                if (!armed) { armed = true; wipe.findViewWithTag<TextView>("sub").text = L.t(a, "اضغط تاني للتأكيد"); return@setOnClickListener }
                Prefs.ALL_LANGS.forEach { Dictionary(a, it).clearLearned() }
                TokenStore.clearAll(filesDir)
                ClipStore.wipeAll(a)
                prefs.edit().remove("recent_emoji").remove("emoji_counts").apply()
                learnedCache = 0; learnedAt = System.currentTimeMillis()   // the numbers on the main page show the wipe at once
                Toast.makeText(a, L.t(a, "اتمسحت"), Toast.LENGTH_SHORT).show()
                build()
            }
        }

        section("عن التطبيق") {
            val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.0"
            infoRow(L.t(this@SettingsActivity, "الإصدار"), ver)
            infoRow(L.t(this@SettingsActivity, "الترجمة"), L.t(this@SettingsActivity, "Google ML Kit على الجهاز، أو جوجل أونلاين لو شغّلتها"))
            infoRow(L.t(this@SettingsActivity, "بيانات الإيموجي"), "Unicode · unicode-emoji-json (MIT)")
            // the project page: just the mark and a line. Hidden while the repository is private (the link would open a 404)
            if (PROJECT_PUBLIC) add(LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(16), dp(16), dp(16), dp(4))
                isClickable = true
                setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/mo3gza39/glass-keyboard"))) } }
                addView(ImageView(this@SettingsActivity).apply { setImageResource(R.drawable.ic_github); setColorFilter(fg) }, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(TextView(this@SettingsActivity).apply {
                    text = "Know more about us"; textSize = 14f; setTextColor(fg); typeface = semi; gravity = Gravity.CENTER
                    setPadding(dp(8), 0, 0, 0)
                })
            })
            add(LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(16), dp(22), dp(16), dp(20))
                // the logo as it is (a 560 px picture, shown at 120 dp), with rounded corners
                addView(ImageView(this@SettingsActivity).apply {
                    setImageResource(R.drawable.logo_signature); scaleType = ImageView.ScaleType.FIT_CENTER
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(24).toFloat()) }
                    }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(120), dp(120)))
                addView(TextView(this@SettingsActivity).apply {
                    text = "Created by saeed & claude"; textSize = 14f; setTextColor(muted); typeface = semi
                    gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setPadding(0, dp(14), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
        }
        if (page == null) { grid(); footer() }
    }

    // ------------------------------------------------------------------ clipboard page
    private var clipTab = "all"
    private var clipQuery = ""

    /** The clipboard on its own page: search, tabs (kinds and your sections), each item with pin / copy / file / delete. */
    private fun clipPage() {
        val store = ClipStore.shared(this)
        store.purge()
        val search = EditText(this).apply {
            hint = "🔍  " + L.t(a, "دوّر في الحافظة"); setText(clipQuery); setSingleLine()
            setTextColor(fg); setHintTextColor(muted); textSize = 15f
            background = cardBg(dp(16).toFloat()); setPadding(dp(16), dp(13), dp(16), dp(13))
        }
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        val tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = L.dir(a) }
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabsRow) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        lateinit var render: () -> Unit
        fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
            text = label; textSize = 13f; typeface = semi; setTextColor(if (on) onAcc else fg)
            background = round(if (on) acc else card, dp(18).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { click() }
        }
        fun renderTabs() {
            tabsRow.removeAllViews()
            val tabs = ArrayList<Pair<String, String>>()
            tabs += "all" to L.t(a, "الكل")
            tabs += "pinned" to "📌 " + L.t(a, "المثبّت")
            tabs += ClipTabs.kinds(this)
            store.cats().forEach { tabs += "cat:$it" to "📁 $it" }
            if (tabs.none { it.first == clipTab }) clipTab = "all"
            tabs.forEach { (id, label) ->
                tabsRow.addView(chip("$label  ${store.filtered(id).size}", id == clipTab) { clipTab = id; render() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            tabsRow.addView(chip("+ " + L.t(a, "قسم جديد"), false) { askText(L.t(a, "اسم القسم"), "") { n -> store.addCat(n); clipTab = "cat:${n.trim().take(24)}"; render() } })
        }
        fun renderList() {
            listBox.removeAllViews()
            val items = store.filtered(clipTab, clipQuery)
            if (items.isEmpty()) listBox.addView(TextView(this).apply {
                text = L.t(a, if (clipQuery.isBlank()) "مفيش حاجة هنا لسه" else "مفيش نتايج"); textSize = 15f; setTextColor(muted); gravity = Gravity.CENTER
                setPadding(0, dp(36), 0, dp(36))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            items.forEach { c -> listBox.addView(clipCard(store, c, render), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }) }
        }
        render = { renderTabs(); renderList() }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) { clipQuery = e?.toString() ?: ""; renderList() }
            override fun beforeTextChanged(x: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(x: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        render()

        card {
            actionRow(L.t(a, "نص جديد"), L.t(a, "اكتب نص تحفظه وتلصقه من الكيبورد بعد كده"), "+") {
                askText(L.t(a, "نص جديد"), "", multi = true) { txt -> store.addNote(txt, clipTab.removePrefix("cat:").takeIf { clipTab.startsWith("cat:") } ?: ""); render() }
            }
            if (clipTab.startsWith("cat:")) {
                val name = clipTab.substring(4)
                actionRow(L.t(a, "غيّر اسم القسم"), name, null) {
                    askText(L.t(a, "اسم القسم"), name) { n ->
                        val nn = n.trim().take(24)
                        if (nn.isEmpty() || nn == name || nn in store.cats()) return@askText
                        val moved = store.filtered(clipTab)
                        store.addCat(nn); moved.forEach { store.setCat(it, nn) }; store.removeCat(name); clipTab = "cat:$nn"; render()
                    }
                }
                actionRow(L.t(a, "امسح القسم"), L.t(a, "اللي فيه بيرجع للحافظة العادية"), null) { store.removeCat(name); clipTab = "all"; render(); build() }
            }
        }
        card {
            segmentRow(L.t(a, "مدة حفظ الحافظة"), listOf("1" to L.t(a, "ساعة"), "24" to L.t(a, "يوم"), "168" to L.t(a, "أسبوع"), "0" to L.t(a, "دايمًا")),
                prefs.getInt(Prefs.CLIP_KEEP, 168).toString()) { prefs.edit().putInt(Prefs.CLIP_KEEP, it.toInt()).apply() }
            note(L.t(a, "المثبّت واللي في أقسامك بيفضلوا لحد ما تمسحهم."))
            var armed = false
            val clr = actionRow(L.t(a, "مسح الكل (ما عدا المثبّت)"), null, null) {}
            clr.setOnClickListener {
                if (!armed) { armed = true; clr.findViewWithTag<TextView>("title").text = L.t(a, "اضغط تاني للتأكيد"); return@setOnClickListener }
                store.clearUnpinned(); build()
            }
        }
    }

    /** One clipboard item: its text, what it is and when, and its actions. Tapping it copies it. */
    private fun clipCard(store: ClipStore, c: ClipStore.Clip, render: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = cardBg(dp(18).toFloat()); setPadding(dp(16), dp(14), dp(10), dp(8))
        addView(TextView(this@SettingsActivity).apply {
            text = c.text.preview(400); textSize = 15f; setTextColor(fg); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG; setPadding(0, 0, dp(6), 0)
        })
        val meta = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        val kind = mapOf("link" to "🔗 " + L.t(a, "رابط"), "email" to "✉️ " + L.t(a, "إيميل"), "phone" to "🔢 " + L.t(a, "رقم"), "text" to "📝 " + L.t(a, "نص"))[c.kind]
        val age = ClipStore.shared(a).let { if (c.pinned || c.cat.isNotEmpty()) "" else "  ·  " + it.ageLabel(a, c) }
        meta.addView(TextView(this@SettingsActivity).apply {
            text = kind + age + (if (c.cat.isNotEmpty()) "  ·  📁 ${c.cat}" else "") + (if (c.text.length > 400) "  ·  " + L.f(a, L.t(a, "{0} حرف"), c.text.length) else "")
            textSize = 12f; setTextColor(muted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun act(sym: String, on: Boolean = true, click: () -> Unit) = meta.addView(TextView(this@SettingsActivity).apply {
            text = sym; textSize = 17f; alpha = if (on) 1f else 0.45f; setPadding(dp(9), dp(6), dp(9), dp(6)); setOnClickListener { click() }
        })
        act("📌", c.pinned) { store.togglePin(c); render() }
        act("📁") {
            val cats = store.cats()
            val names = (listOf(L.t(a, "بدون قسم")) + cats + ("+ " + L.t(a, "قسم جديد"))).toTypedArray()
            android.app.AlertDialog.Builder(a, dialogTheme).setTitle(L.t(a, "حطه في قسم")).setItems(names) { _, i ->
                when {
                    i == 0 -> { store.setCat(c, ""); render() }
                    i <= cats.size -> { store.setCat(c, cats[i - 1]); render() }
                    else -> askText(L.t(a, "اسم القسم"), "") { n -> store.addCat(n); store.setCat(c, n.trim().take(24)); render() }
                }
            }.show()
        }
        act("🗑") { store.remove(c); render() }
        addView(meta)
        setOnClickListener {
            getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("clip", c.text))
            Toast.makeText(a, L.t(a, "اتنسخ"), Toast.LENGTH_SHORT).show()
        }
    }

    /** A small dialog with one text box. */
    private fun askText(title: String, value: String, multi: Boolean = false, secret: Boolean = false, done: (String) -> Unit) {
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val e = EditText(this).apply {
            setText(value); if (multi) minLines = 3 else setSingleLine()
            // a key is typed like a password: hidden, and the keyboard learns nothing from it
            if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(e)
        android.app.AlertDialog.Builder(this, dialogTheme).setTitle(title).setView(box)
            .setPositiveButton(L.t(a, "حفظ")) { _, _ -> e.text.toString().takeIf { it.isNotBlank() }?.let(done) }
            .setNegativeButton(L.t(a, "إلغاء"), null).show()
    }

    /** "Arabic · Egyptian + standard · 120,000 words" style line under a language. */
    private fun langInfo(l: String): String {
        val kind = when (l) { "ar" -> L.t(a, "فصحى وعامية مصرية"); else -> Prefs.layout(prefs, l).uppercase() }
        val n = dictSize[l] ?: return kind
        return kind + " · " + L.f(a, L.t(a, "{0} كلمة"), String.format(java.util.Locale.US, "%,d", n))
    }

    /** Counts the words of [l]'s dictionary once, in the background, and puts the number under its row. */
    private fun fillDictSize(l: String, row: LinearLayout) {
        if (dictSize.containsKey(l)) return
        Thread {
            val n = runCatching { assets.open("dict_$l.txt").bufferedReader().useLines { it.count { x -> x.isNotBlank() } } }.getOrNull()
                ?: return@Thread
            dictSize[l] = n
            runOnUiThread { row.findViewWithTag<TextView>("sub")?.apply { text = langInfo(l); visibility = View.VISIBLE } }
        }.start()
    }

    /** Adds ([index] -1) or edits a text shortcut. */
    private fun editSnippet(list: MutableList<Snippets.Snippet>, index: Int) {
        val cur = list.getOrNull(index)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val key = EditText(this).apply { hint = L.t(a, "الاختصار، مثلاً ;sig"); setText(cur?.key ?: ";"); textDirection = View.TEXT_DIRECTION_LTR; setSingleLine() }
        val text = EditText(this).apply { hint = L.t(a, "النص اللي هيتكتب"); setText(cur?.text ?: ""); minLines = 2 }
        box.addView(key); box.addView(text)
        android.app.AlertDialog.Builder(this, dialogTheme)
            .setTitle(if (cur == null) L.t(a, "ضيف اختصار") else cur.key)
            .setView(box)
            .setPositiveButton(L.t(a, "حفظ")) { _, _ ->
                val k = key.text.toString().trim(); val v = text.text.toString()
                if (!Snippets.validKey(k) || v.isBlank()) { Toast.makeText(a, L.t(a, "الاختصار لازم يكون حرفين أو أكتر من غير مسافات، والنص مش فاضي"), Toast.LENGTH_LONG).show(); return@setPositiveButton }
                val sn = Snippets.Snippet(k, v)
                list.removeAll { it.key == k && it !== cur }
                val at = list.indexOf(cur)
                if (at >= 0) list[at] = sn else list.add(sn)
                prefs.edit().putString(Prefs.SNIPPETS, Snippets.encode(list)).apply(); build()
            }
            .setNegativeButton(L.t(a, "إلغاء"), null)
            .show()
    }

    /** "YOUR TYPING EXPERIENCE / Glass Keyboard. / Intelligent. Personal. Private." with the keyboard mark. */
    private fun header() {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(12), dp(4), dp(10)) }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = L.t(a, "تجربة الكتابة بتاعتك"); textSize = 12f; setTextColor(muted); typeface = bold; letterSpacing = 0.12f
        })
        texts.addView(TextView(this).apply {
            val name = getString(R.string.app_name)
            text = android.text.SpannableString("$name.").apply {
                setSpan(android.text.style.ForegroundColorSpan(link), name.length, name.length + 1, 0)
            }
            textSize = 32f; setTextColor(fg); typeface = Fonts.w(800); textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(0, dp(2), 0, dp(2))
        })
        texts.addView(TextView(this).apply { text = L.t(a, "ذكي. شخصي. خاص."); textSize = 14f; setTextColor(muted); typeface = semi })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // the app's own icon (its gradient and keyboard drawing, cropped the way the launcher crops it), not a generic keyboard glyph
        row.addView(FrameLayout(this).apply {
            background = getDrawable(R.drawable.ic_launcher_bg)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(22).toFloat()) }
            }
            clipToOutline = true
            addView(ImageView(this@SettingsActivity).apply { setImageResource(R.drawable.ic_launcher_fg); scaleType = ImageView.ScaleType.FIT_XY },
                FrameLayout.LayoutParams(dp(102), dp(102), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(68), dp(68)))
        col.addView(row)
    }

    /**
     * The keyboard as it looks now (its theme, its first row of letters), whether it is on, a few numbers about
     * your typing, and a box to try it in.
     */
    private fun previewCard(active: Boolean) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = cardBg(dp(22).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = L.t(a, "معاينة الكيبورد"); textSize = 18f; setTextColor(fg); typeface = bold },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            text = L.t(a, if (active) "شغّال" else "مش مفعّل"); textSize = 13f; typeface = bold
            setTextColor(if (active) good else if (dark) 0xFFFBBF24.toInt() else 0xFFB45309.toInt())
            background = round(if (active) (if (dark) 0xFF14342A.toInt() else 0xFFDCFCE7.toInt()) else (if (dark) 0xFF3A2E12.toInt() else 0xFFFEF3C7.toInt()), dp(14).toFloat()); setPadding(dp(12), dp(5), dp(12), dp(5))
            if (!active) setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        })
        box.addView(top)

        // the first row of letters in the keyboard's own colours
        val t = KbTheme.current(this)
        val lang = prefs.getString(Prefs.LANG, "ar") ?: "ar"
        val letters = if (lang == "ar") "ضصثقفغعهخح" else Layouts.SHAPES[Prefs.layout(prefs, lang)]!![0].uppercase()
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; layoutDirection = if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            background = round(if (t.glass || t.liquid) (if (t.dark) 0xFF1A2333.toInt() else 0xFFE4E7EE.toInt()) else (t.bg or 0xFF000000.toInt()), dp(14).toFloat())
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        letters.forEach { ch ->
            keys.addView(TextView(this).apply {
                text = ch.toString(); textSize = 17f; gravity = Gravity.CENTER; setTextColor(t.fg); typeface = if (t.liquid) Typeface.DEFAULT else semi
                background = round(if (Color.alpha(t.key) < 0x60) 0x33FFFFFF else t.key, dp(8).toFloat())
                setPadding(0, dp(10), 0, dp(10))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        box.addView(keys, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })

        // theme and size; the arrow opens the look page
        val themeName = mapOf("auto" to "تلقائي", "light" to "فاتح", "dark" to "غامق", "glass" to "زجاجي")[prefs.getString(Prefs.THEME, "auto")]
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0)
            setOnClickListener { page = "الشكل"; build() }
        }
        info.addView(TextView(this).apply {
            text = L.t(a, "كيبورد على مقاسك") + "  ·  " + (themeName?.let { L.t(a, it) } ?: "Liquid") + "  ·  " + prefs.getInt(Prefs.HEIGHT, 100) + "%"
            textSize = 13f; setTextColor(muted); typeface = semi
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        info.addView(TextView(this).apply { text = if (L.isRtl(a)) "↖" else "↗"; textSize = 18f; setTextColor(link); typeface = bold })
        box.addView(info)

        // three numbers: languages, words learned, clipboard items
        // the number comes from reading the learned-words files: the last known one is shown, and it is refreshed away from the screen's thread
        val learned = learnedCache
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
        listOf(Prefs.enabledLangs(prefs).size to "لغات", learned to "كلمة اتعلمها", ClipStore.shared(this).count() to "في الحافظة").forEach { (n, label) ->
            stats.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = round(chip, dp(12).toFloat()); setPadding(dp(6), dp(10), dp(6), dp(10))
                addView(TextView(this@SettingsActivity).apply {
                    text = if (n < 0) "…" else String.format(java.util.Locale.US, "%,d", n); textSize = 18f; setTextColor(fg); typeface = bold; gravity = Gravity.CENTER
                    tag = label
                })
                addView(TextView(this@SettingsActivity).apply { text = L.t(a, label); textSize = 11f; setTextColor(muted); gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        box.addView(stats)
        if (System.currentTimeMillis() - learnedAt > 20_000) {
            learnedAt = System.currentTimeMillis()
            Thread {
                val n = Prefs.ALL_LANGS.sumOf { l ->
                    runCatching { java.io.File(filesDir, "learned_$l.tsv").takeIf { it.exists() }?.useLines { it.count { x -> x.isNotBlank() } } ?: 0 }.getOrDefault(0)
                }
                learnedCache = n
                runOnUiThread { if (!isDestroyed) stats.findViewWithTag<TextView>("كلمة اتعلمها")?.text = String.format(java.util.Locale.US, "%,d", n) }
            }.start()
        }

        box.addView(EditText(this).apply {
            hint = L.t(a, "جرّب الكتابة هنا"); setTextColor(fg); setHintTextColor(muted); textSize = 16f
            background = round(chip, dp(12).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    /** Every settings page as a tile, two per row. */
    private fun grid() {
        val list = pages.entries.toList()
        col.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        for (i in list.indices step 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0..1) {
                val e = list.getOrNull(i + k)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }
                if (e == null) { row.addView(View(this), lp); continue }
                row.addView(tile(e.key, e.value.first, tileSub(e.key, e.value.second)), lp)
            }
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(-dp(5), 0, -dp(5), 0) })
        }
    }

    /** A tile's second line; the clipboard's says how much is in it. */
    private fun tileSub(title: String, sub: String): String {
        if (title != "الحافظة") return L.t(a, sub)
        val st = ClipStore.shared(this)
        return L.f(a, L.t(a, "{0} عنصر · {1} قسم"), st.count(), st.cats().size)
    }

    private fun tile(title: String, icon: Int, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(16))
        minimumHeight = dp(126)
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, round(Color.WHITE, dp(20).toFloat()))
        setOnClickListener { page = title; build() }
        addView(FrameLayout(this@SettingsActivity).apply {
            background = round(tileIcon, dp(12).toFloat())
            addView(ImageView(this@SettingsActivity).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(acc) }) },
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(TextView(this@SettingsActivity).apply { text = L.t(a, title); textSize = 16f; setTextColor(fg); typeface = bold; setPadding(0, dp(12), 0, dp(2)) })
        addView(TextView(this@SettingsActivity).apply { text = sub; textSize = 12f; setTextColor(muted); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
    }

    private fun footer() {
        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
        col.addView(TextView(this).apply {
            text = getString(R.string.app_name) + "  ·  " + ver; textSize = 12f; setTextColor(faint); gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR; setPadding(0, dp(18), 0, dp(4))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // ------------------------------------------------------------------ building blocks
    private fun round(c: Int, r: Float) = GradientDrawable().apply { setColor(c); cornerRadius = r }

    private inner class Section(val box: LinearLayout) {
        private var count = 0
        fun add(v: View, lp: LinearLayout.LayoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT), divider: Boolean = true) {
            if (count > 0 && divider) box.addView(View(this@SettingsActivity).apply { setBackgroundColor(this@SettingsActivity.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(16) })
            box.addView(v, lp); count++
        }

        private fun rowBase(title: String, sub: String?): Pair<LinearLayout, LinearLayout> {
            val r = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            val t = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            t.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(fg); tag = "title" })
            t.addView(TextView(this@SettingsActivity).apply { text = sub ?: ""; textSize = 13f; setTextColor(muted); tag = "sub"; visibility = if (sub == null) View.GONE else View.VISIBLE })
            r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return r to t
        }

        fun actionRow(title: String, sub: String?, trailing: String?, click: () -> Unit): LinearLayout {
            val (r, t) = rowBase(title, sub)
            (t.getChildAt(0) as TextView).setTextColor(link)
            t.getChildAt(1).visibility = View.VISIBLE.takeIf { sub != null } ?: View.GONE
            if (trailing != null) r.addView(TextView(this@SettingsActivity).apply {
                text = trailing; textSize = 18f; typeface = semi; setTextColor(if (trailing == "✓") good else muted); setPadding(dp(12), 0, 0, 0)
            })
            r.setOnClickListener { click() }
            r.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, null)
            add(r); return r
        }

        fun switchRowRaw(title: String, sub: String?, on: Boolean, change: (Boolean) -> Unit): LinearLayout {
            val (r, _) = rowBase(title, sub)
            val sw = Switch(this@SettingsActivity).apply {
                isChecked = on; setOnCheckedChangeListener { _, c -> change(c) }
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = android.content.res.ColorStateList(states, intArrayOf(acc, if (dark) 0xFFCBD5E1.toInt() else 0xFFFFFFFF.toInt()))
                trackTintList = android.content.res.ColorStateList(states, intArrayOf((acc and 0x00FFFFFF) or 0x88000000.toInt(), if (dark) 0xFF475569.toInt() else 0xFFD6D3C9.toInt()))
            }
            r.addView(sw)
            r.setOnClickListener { sw.toggle() }
            add(r); return r
        }

        /** A plain row (title and a line under it) with nothing to tap. */
        fun infoRowRaw(title: String, sub: String?): LinearLayout { val (r, _) = rowBase(title, sub); add(r); return r }

        /** A small heading inside a page, splitting it into groups. */
        fun header(title: String) = add(TextView(this@SettingsActivity).apply {
            text = title; textSize = 13f; setTextColor(link); typeface = semi; setPadding(dp(16), dp(16), dp(16), dp(4))
        }, divider = false)

        /** A text box saved to [key] as you type. */
        fun textField(hint: String, key: String, multi: Boolean) = add(EditText(this@SettingsActivity).apply {
            this.hint = hint; setText(prefs.getString(key, "")); setTextColor(fg); setHintTextColor(muted); textSize = 15f
            textDirection = View.TEXT_DIRECTION_LTR
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or
                (if (multi) android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            background = round(chip, dp(10).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { prefs.edit().putString(key, e?.toString() ?: "").apply() }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), dp(6), dp(14), dp(10)) }, divider = false)

        fun switchRow(title: String, sub: String?, key: String, def: Boolean) =
            switchRowRaw(title, sub, prefs.getBoolean(key, def)) { prefs.edit().putBoolean(key, it).apply() }

        fun segmentRow(title: String, opts: List<Pair<String, String>>, current: String?, pick: (String) -> Unit) {
            val box = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(14)) }
            box.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(fg) })
            val seg = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.HORIZONTAL; background = round(chip, dp(10).toFloat()); setPadding(dp(3), dp(3), dp(3), dp(3)) }
            // a tap moves the highlight here, in place: the page is not built again for it
            val cells = ArrayList<TextView>()
            fun mark(sel: String?) = cells.forEachIndexed { i, tv ->
                val on = opts[i].first == sel
                tv.typeface = if (on) semi else Typeface.DEFAULT
                tv.setTextColor(if (on) onAcc else fg)
                tv.background = if (on) round(acc, dp(8).toFloat()) else null
            }
            opts.forEach { (id, label) ->
                seg.addView(TextView(this@SettingsActivity).apply {
                    text = label; textSize = 14f; gravity = Gravity.CENTER
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    setOnClickListener { mark(id); pick(id) }
                }.also { cells += it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            mark(current)
            box.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            add(box)
        }

        fun rangeRow(title: String, key: String, def: Int, lo: Int, hi: Int, suffix: String, resetTo: Int? = null) {
            val box = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(8)) }
            val head = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.HORIZONTAL }
            head.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(fg) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val value = TextView(this@SettingsActivity).apply { text = "${prefs.getInt(key, def)}$suffix"; textSize = 14f; setTextColor(muted); textDirection = View.TEXT_DIRECTION_LTR }
            val seek = SeekBar(this@SettingsActivity)
            if (resetTo != null) head.addView(TextView(this@SettingsActivity).apply {
                text = L.f(this@SettingsActivity, L.t(this@SettingsActivity, "رجّع {0}"), "$resetTo$suffix"); textSize = 13f; setTextColor(link); typeface = semi
                setPadding(dp(12), dp(2), dp(12), dp(2))
                setOnClickListener { seek.progress = resetTo.coerceIn(lo, hi) - lo }
            })
            head.addView(value)
            box.addView(head)
            box.addView(seek.apply {
                progressTintList = android.content.res.ColorStateList.valueOf(acc); thumbTintList = android.content.res.ColorStateList.valueOf(acc)
                max = hi - lo; progress = prefs.getInt(key, def).coerceIn(lo, hi) - lo
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { val v = lo + p; prefs.edit().putInt(key, v).apply(); value.text = "$v$suffix" }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
            add(box)
        }

        fun emojiRow(name: String, face: Typeface?, selected: Boolean, file: String?, pick: () -> Unit) {
            val (r, t) = rowBase(name, null)
            t.addView(TextView(this@SettingsActivity).apply { text = "😀 🥹 😂 ❤️ 🔥 👍"; textSize = 20f; if (face != null) typeface = face; setPadding(0, dp(4), 0, 0) })
            if (file != null) r.addView(TextView(this@SettingsActivity).apply {
                text = "✕"; textSize = 16f; setTextColor(muted); setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    java.io.File(Glass.emojiDir(this@SettingsActivity), file).delete()
                    if (prefs.getString("emoji_font", "") == file) prefs.edit().putString("emoji_font", "").apply()
                    build()
                }
            })
            r.addView(TextView(this@SettingsActivity).apply {
                text = if (selected) "●" else "○"; textSize = 20f; setTextColor(if (selected) link else muted); setPadding(dp(8), 0, 0, 0)
            })
            r.setOnClickListener { pick() }
            add(r)
        }

        fun infoRow(title: String, value: String) {
            val box = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
            box.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 13f; setTextColor(muted) })
            box.addView(TextView(this@SettingsActivity).apply { text = value; textSize = 15f; setTextColor(fg); setPadding(0, dp(2), 0, 0) })
            add(box)
        }

        fun note(s: String) = add(TextView(this@SettingsActivity).apply { text = s; textSize = 13f; setTextColor(muted); setPadding(dp(16), dp(10), dp(16), dp(12)) })
    }

    private fun pageHeader(title: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), dp(4), dp(4)) }
        row.addView(ImageView(this).apply {
            setImageDrawable(getDrawable(R.drawable.ic_back)!!.mutate().apply { setTint(fg) })
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = cardBg(dp(22).toFloat())
            setOnClickListener { page = null; build() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), 0) }
        texts.addView(TextView(this).apply { text = L.t(this@SettingsActivity, title); textSize = 24f; setTextColor(fg); typeface = bold })
        pages[title]?.let { (_, sub) -> texts.addView(TextView(this).apply { text = L.t(a, sub); textSize = 13f; setTextColor(muted) }) }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row)
    }

    /**
     * Back on an inner page goes to the main page; on the main page it closes the settings. Android 13+ asks for this
     * through a back callback (the old onBackPressed is no longer called once the app targets Android 16); older phones
     * still call onBackPressed.
     */
    private var backCallback: Any? = null

    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val d = onBackInvokedDispatcher
        if (page != null && backCallback == null) {
            val cb = android.window.OnBackInvokedCallback { page = null; build() }
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        } else if (page == null) {
            (backCallback as? android.window.OnBackInvokedCallback)?.let { d.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page != null) { page = null; build() } else super.onBackPressed()
    }

    private fun section(title: String, fill: Section.() -> Unit) {
        // The main page shows "التشغيل" in full and every other heading as a row that opens its own page.
        if (page == null && title != "التشغيل") return   // the main page shows the tiles instead (see grid())
        if (page != null && page != title) return
        if (page != null) {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
            Section(box).fill()
            col.addView(View(this), LinearLayout.LayoutParams(1, dp(14)))
            col.addView(box)
            return
        }
        col.addView(TextView(this).apply { text = L.t(this@SettingsActivity, title); textSize = 13f; setTextColor(muted); typeface = semi; setPadding(dp(8), dp(22), dp(8), dp(8)) })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
        Section(box).fill()
        col.addView(box)
    }

    /** A card of rows outside the usual one-card-per-page layout. */
    private fun card(fill: Section.() -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
        Section(box).fill()
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
    }

    // ------------------------------------------------------------------ file pickers
    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "emoji.ttf"

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            EXPORT_LEARNED -> Thread {
                val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(Backup.export(filesDir).toByteArray()) } }.isSuccess
                runOnUiThread { Toast.makeText(this, if (ok) L.t(this@SettingsActivity, "اتصدّرت ✓") else L.t(this@SettingsActivity, "مقدرتش أكتب الملف"), Toast.LENGTH_SHORT).show() }
            }.start()
            IMPORT_LEARNED -> Thread {
                val n = runCatching { Backup.import(filesDir, contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }.getOrDefault(-1)
                runOnUiThread { Toast.makeText(this, if (n >= 0) L.t(this@SettingsActivity, "اتضاف ✓") else L.t(this@SettingsActivity, "الملف ده مش نسخة من الكيبورد"), Toast.LENGTH_SHORT).show() }
            }.start()
            PICK_BG -> Thread {
                val ok = runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }!!
                    val blurred = Glass.makeBlurred(bmp)
                    Glass.bgFile(this).outputStream().use { blurred.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    prefs.edit().putString(Prefs.THEME, "glass").apply()
                }.isSuccess
                runOnUiThread { Toast.makeText(this, if (ok) L.t(this@SettingsActivity, "الخلفية اتغيّرت") else L.t(this@SettingsActivity, "مقدرتش أفتح الصورة"), Toast.LENGTH_SHORT).show(); build() }
            }.start()
            PICK_FONT -> Thread {
                // fonts are tens of megabytes: copied and checked away from the screen's thread
                val name = displayName(uri).replace(Regex("[^A-Za-z0-9._ -]"), "_").let { if (it.contains('.')) it else "$it.ttf" }
                val f = java.io.File(Glass.emojiDir(this), name)
                val ok = runCatching {
                    contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    if (!FontCheck.isFont(f)) error("not a font")
                }.isSuccess
                if (!ok) f.delete()
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (ok) prefs.edit().putString("emoji_font", f.name).apply()
                    Toast.makeText(this, if (ok) L.t(this@SettingsActivity, "الخط اتضاف واتختار") else L.t(this@SettingsActivity, "الملف ده مش خط صالح"), Toast.LENGTH_SHORT).show()
                    build()
                }
            }.start()
        }
    }
}
