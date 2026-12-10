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
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("DEPRECATION")
class SettingsActivity : Activity() {
    internal val prefs by lazy { Prefs.of(this) }
    internal lateinit var col: LinearLayout
    /** Where each page was scrolled to ("" = the main page), so going back lands where you left it. */
    private val scrollPos = HashMap<String, Int>()
    private var builtFor: String? = null
    /** The first build after the activity was recreated: the page opens where it was, not from the top. */
    private var restoreScroll = false
    private var learnedCache = -1
    private var learnedAt = 0L
    private var scroll: ScrollView? = null
    internal var dark = false
    /** null = the main page (the tiles); otherwise the page that is open. */
    internal var page: SettingsPage? = null

    // Dark: deep navy, slate cards, one soft indigo accent. Light: Claude's warm paper tones, with the picture's navy
    // in place of the orange as the one accent. The settings follow the phone's day / night setting.
    internal val bg get() = if (dark) 0xFF111827.toInt() else 0xFFEEF1F6.toInt()
    internal val card get() = if (dark) 0xFF1E293B.toInt() else 0xFFFFFFFF.toInt()
    private val tileIcon get() = if (dark) 0xFF1F2E52.toInt() else 0xFFE5EBFF.toInt()
    internal val fg get() = if (dark) 0xFFF1F5F9.toInt() else 0xFF111827.toInt()
    internal val muted get() = if (dark) 0xFF94A3B8.toInt() else 0xFF5B6474.toInt()
    internal val faint get() = if (dark) 0xFF64748B.toInt() else 0xFF9AA3B2.toInt()
    internal val divider get() = if (dark) 0xFF2B384C.toInt() else 0xFFE5E9F0.toInt()
    internal val chip get() = if (dark) 0xFF0F172A.toInt() else 0xFFF1F4F9.toInt()
    internal val acc get() = if (dark) 0xFF6B8CFF.toInt() else 0xFF3D5AFE.toInt()
    /** Tappable text: the accent in the dark; in the light a clearer blue, because the navy is too close to the body text to tell it apart. */
    internal val link get() = if (dark) acc else 0xFF3D5AFE.toInt()
    /** Text on an [acc] background. */
    internal val onAcc get() = if (dark) 0xFF111827.toInt() else 0xFFFAF9F5.toInt()
    internal val good get() = if (dark) 0xFF22C55E.toInt() else 0xFF15803D.toInt()
    internal val ripple get() = if (dark) 0x22FFFFFF else 0x14000000
    /** Light cards get a hairline edge, as Claude's do; dark ones stand out on their own. */
    internal fun cardBg(r: Float) = GradientDrawable().apply { setColor(card); cornerRadius = r; if (!dark) setStroke(dp(1), divider) }
    /** A switch in the settings' colours. */
    internal fun themedSwitch(on: Boolean) = GlassSwitch(this, glassAcc, dark).apply { isChecked = on }
    /** The glass controls' fill: the settings' accent, a touch deeper in the dark so the white pill stands out on it. */
    internal val glassAcc get() = if (dark) 0xFF3D5AFE.toInt() else 0xFF3D5AFE.toInt()
    internal val semi = Fonts.w(600)
    internal val bold = Fonts.w(700)
    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    /** Dialogs follow the phone's day / night setting, like the page under them. */
    internal val dialogTheme get() = if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    companion object {
        /** Words in each language's dictionary (read once, in the background). */
        private val dictSize = java.util.concurrent.ConcurrentHashMap<String, Int>()
        const val EXTRA_PAGE = "page"
        /** Written in the picked letter font under the weight slider: Arabic, Latin and both kinds of digits. */
        const val KEY_FONT_SAMPLE = "أبجد هوز  Abc  ١٢٣ 123"
        /** Opened from the "new Build" notification: the About page with the update sheet on top. */
        const val EXTRA_UPDATE = "update"
        /** The update sheet is on screen (its download then opens Downloads itself, no notification needed). */
        @Volatile var showingUpdate = false
        /** Turn on when the GitHub repository is made public: "Know more about us" then shows in About. */
        const val PICK_BG = 1; const val PICK_FONT = 2; const val EXPORT_LEARNED = 3; const val IMPORT_LEARNED = 4
    }

    /** The page's background work (downloads, file import/export, counting): stops when the page closes. */
    internal val scope = Background.screen()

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
        sub.text = a.getString(R.string.starting_download)
        val file = java.io.File(Glass.emojiDir(this), f.fileName)
        scope.launch(Dispatchers.IO) {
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
                            if (pct != last) { last = pct; runOnUiThread { sub.text = if (pct >= 0) a.getString(R.string.downloading, pct) else a.getString(R.string.downloading_mb, done / 1048576) } }
                        }
                    } }
                    val hash = md.digest().joinToString("") { "%02x".format(it) }
                    if (hash != f.sha256 || !FontCheck.isFont(tmp)) error("not the checked file")
                } finally { conn.disconnect() }
                tmp.copyTo(file, overwrite = true)
            }.isSuccess
            NetLog.log(f.url, NetLog.Kind.EMOJI_FONT, ok)
            tmp.delete()
            withContext(Dispatchers.Main) {
                downloading = false
                if (isDestroyed) return@withContext
                if (ok) { prefs.edit().putString("emoji_font", file.name).apply(); Toast.makeText(this@SettingsActivity, this@SettingsActivity.getString(R.string.downloaded_and_selected, f.name), Toast.LENGTH_SHORT).show(); build() }
                else sub.text = a.getString(R.string.download_failed_check_your_connection_and)
            }
        }
    }

    /** On mobile data, a big download asks first ("~[mb] MB from your mobile data"); on Wi-Fi it starts right away. */
    private fun confirmData(mb: String, go: () -> Unit) {
        if (!Net.metered(this)) { go(); return }
        android.app.AlertDialog.Builder(this, dialogTheme).setTitle(a.getString(R.string.not_on_wi_fi))
            .setMessage(a.getString(R.string.this_download_is_about_mb_and, mb))
            .setPositiveButton(a.getString(R.string.download_2)) { _, _ -> go() }
            .setNegativeButton(a.getString(R.string.cancel), null).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        NetLog.init(this); Stats.init(this)
        super.onCreate(savedInstanceState)
        Prefs.migrate(prefs)
        SettingsPage.from(intent?.getStringExtra(EXTRA_PAGE))?.let { page = it }
        // the first time the app opens: the welcome screens, once
        if (savedInstanceState == null && page == null && WelcomeActivity.due(this)) startActivity(Intent(this, WelcomeActivity::class.java))
        else askNotifications()
        Updates.schedule(this)
        // turned the screen / the system closed the page in the background: the page and where it was scrolled come back
        if (savedInstanceState != null) {
            page = SettingsPage.from(savedInstanceState.getString("page"))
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

    override fun onResume() {
        super.onResume(); build()
        if (intent?.getBooleanExtra(EXTRA_UPDATE, false) == true) { intent.removeExtra(EXTRA_UPDATE); openUpdate() }
    }

    /** The update sheet for the Build found last; if none is known (yet), look now. */
    private fun openUpdate() {
        Updates.found(this)?.let { showUpdateSheet(it); return }
        scope.launch { withContext(Dispatchers.IO) { Updates.check(this@SettingsActivity, announce = false) }?.let { build(); showUpdateSheet(it) } }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page?.name)
        val here = page?.name ?: ""
        scroll?.let { scrollPos[here] = it.scrollY }
        out.putBundle("scroll", Bundle().also { b -> scrollPos.forEach { (k, v) -> b.putInt(k, v) } })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        SettingsPage.from(intent.getStringExtra(EXTRA_PAGE))?.let { page = it }
        setIntent(intent)
    }

    // ------------------------------------------------------------------ page
    internal fun build() {
        // the same page built again (a switch was flipped): stay put; another page: its own spot (inner pages from the top)
        val key = page?.name ?: ""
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
        if (page == SettingsPage.CLIPBOARD) { clipPage(); return }

        // on the main page only what still needs doing; nothing at all once the keyboard is on and its checker chosen
        if (page == null && (!enabled || !current || !SpellSetup.isOurs(this))) setupSection {
            if (!enabled) actionRow(this@SettingsActivity.getString(R.string.enable_the_keyboard), this@SettingsActivity.getString(R.string.in_android_s_keyboard_settings), "⚠️") {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
            if (!current) actionRow(this@SettingsActivity.getString(R.string.make_it_your_main_keyboard), null, "⚠️") { imm.showInputMethodPicker() }
            // The red underlines on Arabic came from the phone's spell checker, which checks every text field in the phone's only
            // system language (English). The keyboard brings its own checker, which leaves Arabic alone. Nothing is shown here
            // while it is the chosen one; the rows come back if it is not (a new phone, a reset).
            if (!SpellSetup.isOurs(this@SettingsActivity)) {
                actionRow(this@SettingsActivity.getString(R.string.spell_checker),
                    this@SettingsActivity.getString(R.string.the_phone_s_spell_checker_underlines), "⚠️") {
                    runCatching { startActivity(Intent("android.settings.SPELL_CHECKER_SETTINGS")) }
                        .onFailure { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                }
                if (!SpellSetup.canWrite(this@SettingsActivity)) actionRow(this@SettingsActivity.getString(R.string.choose_the_checker_automatically_one_command),
                    this@SettingsActivity.getString(R.string.from_a_computer_once_with_the) + "\n" + SpellSetup.adbCommand(this@SettingsActivity), null) {
                    getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("adb", SpellSetup.adbCommand(this@SettingsActivity)))
                    Toast.makeText(this@SettingsActivity, this@SettingsActivity.getString(R.string.copied), Toast.LENGTH_SHORT).show()
                }
                else actionRow(this@SettingsActivity.getString(R.string.choose_the_keyboard_s_checker_now), this@SettingsActivity.getString(R.string.permission_granted_the_keyboard_picks_it), null) {
                    val ok = SpellSetup.select(this@SettingsActivity)
                    Toast.makeText(this@SettingsActivity, this@SettingsActivity.getString(if (ok) R.string.chosen else R.string.not_changed), Toast.LENGTH_SHORT).show()
                    build()
                }
            }
        }

        section(SettingsPage.LOOK) {
            segmentRow(this@SettingsActivity.getString(R.string.theme), listOf("auto" to this@SettingsActivity.getString(R.string.auto), "light" to this@SettingsActivity.getString(R.string.light), "dark" to this@SettingsActivity.getString(R.string.dark), "glass" to this@SettingsActivity.getString(R.string.glass), "liquid" to "Liquid", "material" to this@SettingsActivity.getString(R.string.theme_material)), prefs.getString(Prefs.THEME, "auto")) {
                prefs.edit().putString(Prefs.THEME, it).apply()
            }
            note(this@SettingsActivity.getString(R.string.theme_material_note))
            val hasBg = Glass.bgFile(this@SettingsActivity).exists()
            actionRow(if (hasBg) this@SettingsActivity.getString(R.string.change_the_glass_background_picture) else this@SettingsActivity.getString(R.string.pick_a_picture_for_the_glass), this@SettingsActivity.getString(R.string.the_picture_is_blurred_behind_the), null) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_BG)
            }
            if (hasBg) actionRow(this@SettingsActivity.getString(R.string.back_to_the_default_background), null, null) { Glass.bgFile(this@SettingsActivity).delete(); build() }
            keyFontRows()
            rangeRow(this@SettingsActivity.getString(R.string.keyboard_size), Prefs.HEIGHT, 100, 70, 140, "%", resetTo = 105)
            switchRow(this@SettingsActivity.getString(R.string.small_symbols_on_the_letters), this@SettingsActivity.getString(R.string.like_1_above_each_letter_they), Prefs.HINTS, true)
            switchRow(this@SettingsActivity.getString(R.string.real_blur_behind_the_keyboard), this@SettingsActivity.getString(R.string.for_the_liquid_theme_on_android), Prefs.REAL_BLUR, true)
            switchRow(this@SettingsActivity.getString(R.string.key_preview_above_the_key), null, Prefs.POPUP, true)
            segmentRow(this@SettingsActivity.getString(R.string.number_shape), listOf("ar" to this@SettingsActivity.getString(R.string.arabic), "en" to "English 123"), prefs.getString(Prefs.DIGITS, "ar")) {
                prefs.edit().putString(Prefs.DIGITS, it).apply()
            }
            note(this@SettingsActivity.getString(R.string.long_press_a_digit_for_the))
            switchRow(this@SettingsActivity.getString(R.string.emoji_row_above_the_letters), this@SettingsActivity.getString(R.string.your_8_most_used_emoji_one), Prefs.EMOJI_ROW, false)
            segmentRow(a.getString(R.string.one_handed_mode), listOf("off" to a.getString(R.string.off), "left" to a.getString(R.string.left_hand), "right" to a.getString(R.string.right_hand)),
                prefs.getString(Prefs.ONE_HAND, "off")) { prefs.edit().putString(Prefs.ONE_HAND, it).apply { if (it != "off") putString("one_hand_side", it) }.apply() }
            note(a.getString(R.string.one_handed_note))
        }

        section(SettingsPage.SOUND) {
            segmentRow(this@SettingsActivity.getString(R.string.key_sound), listOf("modern" to "Modern", "classic" to this@SettingsActivity.getString(R.string.classic), "off" to this@SettingsActivity.getString(R.string.none)), prefs.getString(Prefs.SOUND, "modern")) {
                prefs.edit().putString(Prefs.SOUND, it).apply()
            }
            rangeRow(this@SettingsActivity.getString(R.string.volume), Prefs.VOLUME, 60, 0, 100, "%")
            switchRow(this@SettingsActivity.getString(R.string.vibrate_on_key_press), null, Prefs.HAPTIC, false)
            // how strong the keyboard's buzz is; while you slide it you feel each strength (at most one buzz every 80 ms)
            var felt = 0L
            rangeRow(a.getString(R.string.haptic_strength), Prefs.HAPTIC_STRENGTH, Haptics.DEFAULT, Haptics.MIN, Haptics.MAX, "%", resetTo = Haptics.DEFAULT) { v ->
                val now = android.os.SystemClock.uptimeMillis()
                if (now - felt >= 80) { felt = now; Haptics.buzz(a, strength = v) }
            }
            if (!Haptics.canSetStrength(a)) note(a.getString(R.string.haptic_strength_length_only))
            note(this@SettingsActivity.getString(R.string.no_sound_while_the_phone_is))
        }

        section(SettingsPage.LANGUAGES) {
            // the keyboard as a whole is Arabic; switching gives English merged with one more language (or English alone)
            segmentRow(a.getString(R.string.foreign_language), listOf("" to a.getString(R.string.as_enabled), "es" to "Eng / Esp", "de" to "Eng / Deu", "fr" to "Eng / Fra"), Prefs.second(prefs)) {
                prefs.edit().putString(Prefs.SECOND, it).apply(); build()
            }
            val pair = Prefs.second(prefs)
            if (pair.isNotEmpty()) note(a.getString(R.string.the_keyboard_is_arabic_when_you))
            header(a.getString(R.string.active_languages))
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
                if (l != "ar") segmentRow(a.getString(R.string.letter_layout), listOf("qwerty" to "QWERTY", "azerty" to "AZERTY", "qwertz" to "QWERTZ"), Prefs.layout(prefs, l)) {
                    prefs.edit().putString(Prefs.layoutKey(l), it).apply(); build()
                }
                switchRow(a.getString(R.string.auto_correction), null, Prefs.autocorrectKey(l), true)
            }
            note(a.getString(R.string.arabic_has_a_standard_and_egyptian))
        }

        section(SettingsPage.TYPING) {
            switchRow(a.getString(R.string.auto_correction), a.getString(R.string.fixes_the_word_when_you_press), Prefs.AUTOCORRECT, true)
            switchRow(a.getString(R.string.suggestion_strip), a.getString(R.string.next_word_corrections_and_emoji_above), Prefs.SUGG, true)
            switchRow(a.getString(R.string.space_after_pick), a.getString(R.string.space_after_pick_sub), Prefs.SPACE_AFTER_PICK, true)
            switchRow(a.getString(R.string.block_offensive), a.getString(R.string.block_offensive_sub), Prefs.BLOCK_OFFENSIVE, BuildConfig.BLOCK_OFFENSIVE)
            note(a.getString(R.string.correction_for_each_language_is_on))
            if (Build.VERSION.SDK_INT >= 30) switchRow(a.getString(R.string.autofill_suggestions),
                a.getString(R.string.passwords_cards_and_addresses_saved_in), Prefs.INLINE_AUTOFILL, true)
            switchRow(a.getString(R.string.quick_commands), a.getString(R.string.type_at_the_end_of_a), Prefs.COMMANDS, true)
            actionRow(a.getString(R.string.learned_words), a.getString(R.string.learned_words_sub), "›") { page = SettingsPage.LEARNED; build() }
        }

        section(SettingsPage.GESTURES) {
            switchRow(a.getString(R.string.swipe_on_the_space_bar_to), a.getString(R.string.when_on_the_key_is_hidden), Prefs.SWIPE, true)
            infoRow(a.getString(R.string.trackpad), a.getString(R.string.long_press_space_and_move_your))
            infoRow(a.getString(R.string.backspace_swipe), a.getString(R.string.swipe_from_backspace_towards_the_letters))
            infoRow(a.getString(R.string.double_space), a.getString(R.string.two_spaces_in_a_row_type))
            infoRow(a.getString(R.string.swipe_hide_title), a.getString(R.string.swipe_hide_sub))
            switchRow(a.getString(R.string.hide_button_title), a.getString(R.string.hide_button_sub), Prefs.HIDE_BUTTON, true)
        }

        section(SettingsPage.EMOJI) {
            val active = Glass.activeEmojiFont(this@SettingsActivity)
            emojiRow(this@SettingsActivity.getString(R.string.phone_emoji), null, active == null, null) { prefs.edit().putString("emoji_font", "").apply(); build() }
            Glass.emojiFonts(this@SettingsActivity).forEach { f ->
                val face = runCatching { Typeface.createFromFile(f) }.getOrNull()
                emojiRow(f.nameWithoutExtension, face, active?.name == f.name, f.name) { prefs.edit().putString("emoji_font", f.name).apply(); build() }
            }
            // Ready-made fonts you can download straight into the keyboard; each one was checked on VirusTotal.
            RemoteFont.ALL.forEach { f ->
                val file = java.io.File(Glass.emojiDir(this@SettingsActivity), f.fileName)
                if (file.exists()) return@forEach
                val row = actionRow(a.getString(R.string.download, f.name), a.getString(R.string.mb_needs_internet, f.sizeMb), "↓") {}
                row.setOnClickListener { confirmData(f.sizeMb.toString()) { downloadFont(f, row) } }
                actionRow(a.getString(R.string.scanned_on_virustotal), a.getString(R.string.scan_report_for, f.name), "›") {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(f.scan))) }
                }
            }
            actionRow(this@SettingsActivity.getString(R.string.add_an_emoji_font_from_your), this@SettingsActivity.getString(R.string.any_ttf_emoji_font_on_the), "+") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FONT)
            }
            note(this@SettingsActivity.getString(R.string.this_font_only_changes_how_emoji))
            // V only: the GIF key is typed once and kept encrypted on this phone (Build has it built in)
            if (BuildConfig.USER_GIPHY_KEY && BuildConfig.GIPHY_KEY.isEmpty()) {
                header("GIF")
                val stored = GifKey.isStored(a)
                actionRow(a.getString(R.string.giphy_key), a.getString(if (stored) R.string.saved_and_encrypted_on_this_phone else R.string.enter_it_once_to_turn_on), if (stored) "✕" else "+") {
                    if (stored) { GifKey.clear(a); build(); return@actionRow }
                    askText(a.getString(R.string.giphy_key), "", secret = true) { k -> runCatching { GifKey.save(a, k) }; build() }
                }
            }
        }

        section(SettingsPage.TRANSLATION) {
            switchRow(this@SettingsActivity.getString(R.string.online_translation_google), this@SettingsActivity.getString(R.string.much_better_with_dialects_the_text), Prefs.TR_ONLINE, true)
            header(a.getString(R.string.mymemory_email))
            textField(a.getString(R.string.mymemory_email_hint), Prefs.MM_EMAIL, multi = false)
            note(a.getString(R.string.mymemory_email_note))
            val status = actionRow(this@SettingsActivity.getString(R.string.download_translation_languages), this@SettingsActivity.getString(R.string.once_about_30_mb_per_language), "↓") {}
            status.setOnClickListener { confirmData((Prefs.enabledLangs(prefs).count { it != "en" } * 30).toString()) {
                val sub = status.findViewWithTag<TextView>("sub")
                sub.text = this@SettingsActivity.getString(R.string.downloading_2)
                Translate.downloadAll(Prefs.enabledLangs(prefs)) { ok, fail ->
                    sub.text = if (fail == 0) this@SettingsActivity.getString(R.string.languages_downloaded_translation_works_offline) else this@SettingsActivity.getString(R.string.downloaded_failed_check_your_connection_and, ok, fail)
                }
            } }
        }

        section(SettingsPage.PRIVACY) {
            header(a.getString(R.string.stays_on_the_phone))
            note(a.getString(R.string.what_you_type_stays_on_the))
            header(a.getString(R.string.sent_outside))
            note(a.getString(R.string.online_translation_if_on_the_text))
            header(a.getString(R.string.learning))
            switchRow(a.getString(R.string.learn_from_my_typing), a.getString(R.string.new_words_numbers_and_words_that), Prefs.LEARN, true)
            actionRow(a.getString(R.string.clear_learned_words), a.getString(R.string.the_keyboard_learns_words_numbers_and), null) {
                Prefs.ALL_LANGS.forEach { Dictionary(a, it).clearLearned() }
                TokenStore.clearAll(filesDir)
                Toast.makeText(a, a.getString(R.string.cleared), Toast.LENGTH_SHORT).show()
            }
            infoRow(a.getString(R.string.incognito_3), a.getString(R.string.from_the_incognito_button_on_the))
            actionRow(a.getString(R.string.network_activity), a.getString(R.string.network_activity_sub), "›") { page = SettingsPage.NETLOG; build() }
            actionRow(a.getString(R.string.clipboard), a.getString(R.string.keep_time_and_sections_are_on), "›") { page = SettingsPage.CLIPBOARD; build() }
            header(a.getString(R.string.your_data))
            actionRow(a.getString(R.string.export_learned_words_and_numbers), a.getString(R.string.one_file_you_can_keep_and), null) {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                    .putExtra(Intent.EXTRA_TITLE, Backup.FILE_NAME), EXPORT_LEARNED)
            }
            actionRow(a.getString(R.string.import_from_a_file), a.getString(R.string.adds_to_what_you_have_without), null) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_LEARNED)
            }
            var armed = false
            val wipe = actionRow(a.getString(R.string.delete_all_my_data), a.getString(R.string.learned_words_the_clipboard_pinned_too), null) {}
            (wipe.findViewWithTag<TextView>("title")).setTextColor(Color.rgb(226, 72, 72))
            wipe.setOnClickListener {
                if (!armed) { armed = true; wipe.findViewWithTag<TextView>("sub").text = a.getString(R.string.tap_again_to_confirm); return@setOnClickListener }
                Prefs.ALL_LANGS.forEach { Dictionary(a, it).clearLearned() }
                TokenStore.clearAll(filesDir)
                ClipStore.wipeAll(a)
                EmojiHistory.clear(prefs)
                AppModes.clear(prefs); AppModes.clearIcons(a); Stats.clear(); NetLog.clear()
                learnedCache = 0; learnedAt = System.currentTimeMillis()   // the numbers on the main page show the wipe at once
                Toast.makeText(a, a.getString(R.string.cleared), Toast.LENGTH_SHORT).show()
                build()
            }
        }

        // pages of their own (SettingsExtra.kt)
        appModesPage(); statsPage(); learnedPage(); netLogPage()

        aboutPage()
        if (page == null) { grid(); footer() }
    }

    // ------------------------------------------------------------------ clipboard page
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 || requestCode == 8) build()   // the screenshots switch / the installed apps: the page shows what is now allowed
    }

    private var clipTab = "all"
    private var clipQuery = ""

    /** The clipboard on its own page: search, tabs (kinds and your sections), each item with pin / copy / file / delete. */
    private fun clipPage() {
        val store = ClipStore.shared(this)
        store.purge()
        val search = EditText(this).apply {
            hint = "🔍  " + a.getString(R.string.search_the_clipboard); setText(clipQuery); setSingleLine()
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
            tabs += "all" to a.getString(R.string.all)
            tabs += "pinned" to "📌 " + a.getString(R.string.pinned_2)
            tabs += ClipTabs.kinds(this)
            store.cats().forEach { tabs += "cat:$it" to "📁 $it" }
            if (tabs.none { it.first == clipTab }) clipTab = "all"
            tabs.forEach { (id, label) ->
                tabsRow.addView(chip("$label  ${store.filtered(id).size}", id == clipTab) { clipTab = id; render() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            tabsRow.addView(chip("+ " + a.getString(R.string.new_section), false) { askText(a.getString(R.string.section_name), "") { n -> store.addCat(n); clipTab = "cat:${n.trim().take(24)}"; render() } })
        }
        fun renderList() {
            listBox.removeAllViews()
            val items = store.filtered(clipTab, clipQuery)
            if (items.isEmpty()) listBox.addView(TextView(this).apply {
                text = a.getString(if (clipQuery.isBlank()) R.string.nothing_here_yet else R.string.no_results); textSize = 15f; setTextColor(muted); gravity = Gravity.CENTER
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
            actionRow(a.getString(R.string.new_text), a.getString(R.string.write_a_text_to_keep_and), "+") {
                askText(a.getString(R.string.new_text), "", multi = true) { txt -> store.addNote(txt, clipTab.removePrefix("cat:").takeIf { clipTab.startsWith("cat:") } ?: ""); render() }
            }
            if (clipTab.startsWith("cat:")) {
                val name = clipTab.substring(4)
                actionRow(a.getString(R.string.rename_section), name, null) {
                    askText(a.getString(R.string.section_name), name) { n ->
                        val nn = n.trim().take(24)
                        if (nn.isEmpty() || nn == name || nn in store.cats()) return@askText
                        val moved = store.filtered(clipTab)
                        store.addCat(nn); moved.forEach { store.setCat(it, nn) }; store.removeCat(name); clipTab = "cat:$nn"; render()
                    }
                }
                actionRow(a.getString(R.string.delete_section), a.getString(R.string.its_items_go_back_to_the), null) { store.removeCat(name); clipTab = "all"; render(); build() }
            }
        }
        card {
            // screenshots: the new one in the strip, the last week's at the top of the keyboard's clipboard
            switchRowRaw(a.getString(R.string.shots_setting), a.getString(R.string.shots_setting_sub), Shots.enabled(prefs)) { on ->
                prefs.edit().putBoolean(Prefs.SHOTS, on).apply()
                if (on && !Shots.allowed(a)) a.requestPermissions(arrayOf(Shots.permission()), 7)
            }
            if (Shots.enabled(prefs) && !Shots.allowed(a))
                actionRow(a.getString(R.string.shots_show_here), a.getString(R.string.shots_allow), "›") { a.requestPermissions(arrayOf(Shots.permission()), 7) }
        }
        card {
            segmentRow(a.getString(R.string.keep_clipboard_items_for), listOf("1" to a.getString(R.string.n_1_hour), "24" to a.getString(R.string.n_1_day), "168" to a.getString(R.string.n_1_week), "0" to a.getString(R.string.always)),
                prefs.getInt(Prefs.CLIP_KEEP, 168).toString()) { prefs.edit().putInt(Prefs.CLIP_KEEP, it.toInt()).apply() }
            note(a.getString(R.string.pinned_items_and_those_in_your))
            var armed = false
            val clr = actionRow(a.getString(R.string.clear_all_except_pinned), null, null) {}
            clr.setOnClickListener {
                if (!armed) { armed = true; clr.findViewWithTag<TextView>("title").text = a.getString(R.string.tap_again_to_confirm); return@setOnClickListener }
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
        val kind = mapOf("link" to "🔗 " + a.getString(R.string.link), "email" to "✉️ " + a.getString(R.string.email), "phone" to "🔢 " + a.getString(R.string.number), "text" to "📝 " + a.getString(R.string.text))[c.kind]
        val age = ClipStore.shared(a).let { if (c.pinned || c.cat.isNotEmpty()) "" else "  ·  " + it.ageLabel(a, c) }
        meta.addView(TextView(this@SettingsActivity).apply {
            text = kind + age + (if (c.cat.isNotEmpty()) "  ·  📁 ${c.cat}" else "") + (if (c.text.length > 400) "  ·  " + a.resources.getQuantityString(R.plurals.characters_count, c.text.length, c.text.length) else "")
            textSize = 12f; setTextColor(muted)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun act(sym: String, on: Boolean = true, click: () -> Unit) = meta.addView(TextView(this@SettingsActivity).apply {
            text = sym; textSize = 17f; alpha = if (on) 1f else 0.45f; setPadding(dp(9), dp(6), dp(9), dp(6)); setOnClickListener { click() }
        })
        act("📌", c.pinned) { store.togglePin(c); render() }
        act("📁") {
            val cats = store.cats()
            val names = (listOf(a.getString(R.string.no_section)) + cats + ("+ " + a.getString(R.string.new_section))).toTypedArray()
            android.app.AlertDialog.Builder(a, dialogTheme).setTitle(a.getString(R.string.put_in_a_section)).setItems(names) { _, i ->
                when {
                    i == 0 -> { store.setCat(c, ""); render() }
                    i <= cats.size -> { store.setCat(c, cats[i - 1]); render() }
                    else -> askText(a.getString(R.string.section_name), "") { n -> store.addCat(n); store.setCat(c, n.trim().take(24)); render() }
                }
            }.show()
        }
        act("🗑") { store.remove(c); render() }
        addView(meta)
        setOnClickListener {
            getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("clip", c.text))
            Toast.makeText(a, a.getString(R.string.copied), Toast.LENGTH_SHORT).show()
        }
    }

    /** A small dialog with one text box. */
    internal fun askText(title: String, value: String, multi: Boolean = false, secret: Boolean = false, done: (String) -> Unit) {
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val e = EditText(this).apply {
            setText(value); if (multi) minLines = 3 else setSingleLine()
            // a key is typed like a password: hidden, and the keyboard learns nothing from it
            if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(e)
        android.app.AlertDialog.Builder(this, dialogTheme).setTitle(title).setView(box)
            .setPositiveButton(a.getString(R.string.save)) { _, _ -> e.text.toString().takeIf { it.isNotBlank() }?.let(done) }
            .setNegativeButton(a.getString(R.string.cancel), null).show()
    }

    /** "Arabic · Egyptian + standard · 120,000 words" style line under a language. */
    private fun langInfo(l: String): String {
        val kind = when (l) { "ar" -> a.getString(R.string.standard_and_egyptian); else -> Prefs.layout(prefs, l).uppercase() }
        val n = dictSize[l] ?: return kind
        return kind + " · " + a.resources.getQuantityString(R.plurals.words_count, n, String.format(java.util.Locale.US, "%,d", n))
    }

    /** Counts the words of [l]'s dictionary once, in the background, and puts the number under its row. */
    private fun fillDictSize(l: String, row: LinearLayout) {
        if (dictSize.containsKey(l)) return
        scope.launch(Dispatchers.IO) {
            val n = runCatching { assets.open("dict_$l.txt").bufferedReader().useLines { it.count { x -> x.isNotBlank() } } }.getOrNull()
                ?: return@launch
            dictSize[l] = n
            withContext(Dispatchers.Main) { row.findViewWithTag<TextView>("sub")?.apply { text = langInfo(l); visibility = View.VISIBLE } }
        }
    }


    /** The app's mark and name on one line, "YOUR TYPING EXPERIENCE · Intelligent. Personal. Private." under them. */
    private fun header() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(14), dp(4), dp(12)) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // the app's own icon (its gradient and keyboard drawing, cropped the way the launcher crops it)
        row.addView(FrameLayout(this).apply {
            background = getDrawable(R.drawable.ic_launcher_bg)
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(13).toFloat()) }
            }
            clipToOutline = true; elevation = dp(3).toFloat()
            addView(ImageView(this@SettingsActivity).apply { setImageResource(R.drawable.ic_launcher_fg); scaleType = ImageView.ScaleType.FIT_XY },
                FrameLayout.LayoutParams(dp(66), dp(66), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        row.addView(TextView(this).apply {
            val name = getString(R.string.app_name)
            text = android.text.SpannableString("$name.").apply {
                setSpan(android.text.style.ForegroundColorSpan(link), name.length, name.length + 1, 0)
            }
            textSize = 26f; setTextColor(fg); typeface = Fonts.w(800); maxLines = 2; setLineSpacing(0f, 0.92f)
            textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)
        box.addView(TextView(this).apply {
            text = a.getString(R.string.your_typing_experience); textSize = 11f; setTextColor(muted); typeface = bold; letterSpacing = 0.14f
            setPadding(0, dp(12), 0, dp(2))
        })
        box.addView(TextView(this).apply { text = a.getString(R.string.intelligent_personal_private); textSize = 15f; setTextColor(fg); typeface = semi; alpha = 0.85f })
        col.addView(box)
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
        top.addView(TextView(this).apply { text = a.getString(R.string.live_keyboard_preview); textSize = 18f; setTextColor(fg); typeface = bold },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            text = a.getString(if (active) R.string.active else R.string.not_enabled); textSize = 13f; typeface = bold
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
        val themeName = mapOf("auto" to R.string.auto, "light" to R.string.light, "dark" to R.string.dark, "glass" to R.string.glass, "material" to R.string.theme_material)[prefs.getString(Prefs.THEME, "auto")]
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0)
            setOnClickListener { page = SettingsPage.LOOK; build() }
        }
        info.addView(TextView(this).apply {
            text = a.getString(R.string.personalized_keyboard) + "  ·  " + (themeName?.let { a.getString(it) } ?: "Liquid") + "  ·  " + prefs.getInt(Prefs.HEIGHT, 100) + "%"
            textSize = 13f; setTextColor(muted); typeface = semi
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        info.addView(TextView(this).apply { text = if (L.isRtl(a)) "↖" else "↗"; textSize = 18f; setTextColor(link); typeface = bold })
        box.addView(info)

        // three numbers: languages, words learned, clipboard items
        // the number comes from reading the learned-words files: the last known one is shown, and it is refreshed away from the screen's thread
        val learned = learnedCache
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
        listOf(Prefs.enabledLangs(prefs).size to R.plurals.stat_languages, learned to R.plurals.stat_words_learned, ClipStore.shared(this).count() to R.plurals.stat_in_clipboard).forEach { (n, label) ->
            stats.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = round(chip, dp(12).toFloat()); setPadding(dp(6), dp(10), dp(6), dp(10))
                addView(TextView(this@SettingsActivity).apply {
                    text = if (n < 0) "…" else String.format(java.util.Locale.US, "%,d", n); textSize = 18f; setTextColor(fg); typeface = bold; gravity = Gravity.CENTER
                    tag = "n$label"
                })
                addView(TextView(this@SettingsActivity).apply { text = resources.getQuantityString(label, maxOf(n, 0)); textSize = 11f; setTextColor(muted); gravity = Gravity.CENTER; tag = "l$label" })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        box.addView(stats)
        if (System.currentTimeMillis() - learnedAt > 20_000) {
            learnedAt = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                val n = Prefs.ALL_LANGS.sumOf { l ->
                    runCatching { java.io.File(filesDir, "learned_$l.tsv").takeIf { it.exists() }?.useLines { it.count { x -> x.isNotBlank() } } ?: 0 }.getOrDefault(0)
                }
                learnedCache = n
                withContext(Dispatchers.Main) {
                    if (isDestroyed) return@withContext
                    stats.findViewWithTag<TextView>("n${R.plurals.stat_words_learned}")?.text = String.format(java.util.Locale.US, "%,d", n)
                    stats.findViewWithTag<TextView>("l${R.plurals.stat_words_learned}")?.text = resources.getQuantityString(R.plurals.stat_words_learned, n)
                }
            }
        }

        box.addView(EditText(this).apply {
            hint = a.getString(R.string.try_typing_here); setTextColor(fg); setHintTextColor(muted); textSize = 16f
            background = round(chip, dp(12).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    /** Every settings page as a tile, two per row. */
    private fun grid() {
        val list = SettingsPage.entries.filter { it.tile }
        col.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        for (i in list.indices step 2) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0..1) {
                val e = list.getOrNull(i + k)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }
                if (e == null) { row.addView(View(this), lp); continue }
                row.addView(tile(e, tileSub(e)), lp)
            }
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(-dp(5), 0, -dp(5), 0) })
        }
    }

    /** A tile's second line; the clipboard's says how much is in it. */
    private fun tileSub(p: SettingsPage): String {
        if (p != SettingsPage.CLIPBOARD) return a.getString(p.sub)
        val st = ClipStore.shared(this)
        return a.resources.getQuantityString(R.plurals.items_count, st.count(), st.count()) + " · " +
            a.resources.getQuantityString(R.plurals.sections_count, st.cats().size, st.cats().size)
    }

    private fun tile(p: SettingsPage, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(16))
        minimumHeight = dp(126)
        foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, round(Color.WHITE, dp(20).toFloat()))
        setOnClickListener { page = p; build() }
        addView(FrameLayout(this@SettingsActivity).apply {
            background = round(tileIcon, dp(12).toFloat())
            addView(ImageView(this@SettingsActivity).apply { setImageDrawable(getDrawable(p.icon)!!.mutate().apply { setTint(acc) }) },
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(TextView(this@SettingsActivity).apply { text = a.getString(p.title); textSize = 16f; setTextColor(fg); typeface = bold; setPadding(0, dp(12), 0, dp(2)) })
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
    internal fun round(c: Int, r: Float) = GradientDrawable().apply { setColor(c); cornerRadius = r }

    internal inner class Section(val box: LinearLayout) {
        private var count = 0
        fun add(v: View, lp: LinearLayout.LayoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT), divider: Boolean = true) {
            if (count > 0 && divider) box.addView(View(this@SettingsActivity).apply { setBackgroundColor(this@SettingsActivity.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(16) })
            box.addView(v, lp); count++
        }

        internal fun rowBase(title: String, sub: String?): Pair<LinearLayout, LinearLayout> {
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
            // the press fills the row (a mask keeps the ripple inside it; without one it spread as a circle over the page)
            r.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), null, android.graphics.drawable.ColorDrawable(Color.WHITE))
            add(r); return r
        }

        fun switchRowRaw(title: String, sub: String?, on: Boolean, change: (Boolean) -> Unit): LinearLayout {
            val (r, _) = rowBase(title, sub)
            val sw = themedSwitch(on).apply { setOnCheckedChangeListener { _, c -> change(c) } }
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

        /** [perRow]: at most this many options on a line (0 = as many as fit). */
        fun segmentRow(title: String, opts: List<Pair<String, String>>, current: String?, perRow: Int = 0, pick: (String) -> Unit) {
            val box = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(14)) }
            box.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(fg) })
            // all the options on one line when every name fits whole; with a big font or a narrow phone they go on two
            // (or three) lines instead, so a name is never broken in the middle ("Mater / ial")
            val seg = SegmentGrid(this@SettingsActivity).apply { background = round(chip, dp(10).toFloat()); setPadding(dp(3), dp(3), dp(3), dp(3)); maxPerRow = perRow }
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
                    text = label; textSize = 14f; gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    setOnClickListener { mark(id); pick(id) }
                }.also { cells += it })
            }
            mark(current)
            box.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            add(box)
        }

        /**
         * The letter font: System and Heavy on one line, Naskh Roboto under them, then a weight slider with three stops
         * and a sample written in what the keyboard will show. Heavy has no light file, so its light stop is the System
         * font, and the note under the sample says so.
         */
        fun keyFontRows() {
            val ctx = this@SettingsActivity
            var font = prefs.getString(Prefs.KEY_FONT, "system")?.takeIf { it in Fonts.KEY_FONTS } ?: "system"
            var step = prefs.getInt(Prefs.KEY_WEIGHT, Fonts.DEFAULT_WEIGHT).takeIf { it in Fonts.WEIGHTS } ?: Fonts.DEFAULT_WEIGHT
            val sample = TextView(ctx).apply {
                text = KEY_FONT_SAMPLE; textSize = 22f; setTextColor(fg); gravity = Gravity.CENTER
                background = round(chip, dp(10).toFloat()); setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            val fallback = TextView(ctx).apply { text = ctx.getString(R.string.key_weight_heavy_light); textSize = 13f; setTextColor(muted); setPadding(0, dp(8), 0, 0) }
            fun show() {
                sample.typeface = Fonts.faceFor(ctx, font, step, bar = false)
                fallback.visibility = if (Fonts.fileFor(font, step) == null && font != "system") View.VISIBLE else View.GONE
            }
            segmentRow(ctx.getString(R.string.key_font), listOf("system" to ctx.getString(R.string.key_font_system), "heavy" to "Heavy", "naskh" to "Naskh Roboto"),
                font, perRow = 2) { font = it; prefs.edit().putString(Prefs.KEY_FONT, it).apply(); show() }
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(14)) }
            box.addView(TextView(ctx).apply { text = ctx.getString(R.string.key_weight); textSize = 16f; setTextColor(fg) })
            box.addView(GlassSlider(ctx, glassAcc, dark).apply {
                labelColor = muted
                labels = listOf(ctx.getString(R.string.weight_light), ctx.getString(R.string.weight_medium), ctx.getString(R.string.weight_bold))
                steps = Fonts.WEIGHTS.count()
                progress = step - Fonts.WEIGHTS.first
                onChange = { p -> step = Fonts.WEIGHTS.first + p; prefs.edit().putInt(Prefs.KEY_WEIGHT, step).apply(); show() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
            box.addView(sample, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            box.addView(fallback)
            show()
            add(box)
            note(ctx.getString(R.string.key_font_note))
        }

        fun rangeRow(title: String, key: String, def: Int, lo: Int, hi: Int, suffix: String, resetTo: Int? = null, onValue: ((Int) -> Unit)? = null) {
            val box = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(8)) }
            val head = LinearLayout(this@SettingsActivity).apply { orientation = LinearLayout.HORIZONTAL }
            head.addView(TextView(this@SettingsActivity).apply { text = title; textSize = 16f; setTextColor(fg) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val value = TextView(this@SettingsActivity).apply { text = "${prefs.getInt(key, def)}$suffix"; textSize = 14f; setTextColor(muted); textDirection = View.TEXT_DIRECTION_LTR }
            val seek = GlassSlider(this@SettingsActivity, glassAcc, dark)
            if (resetTo != null) head.addView(TextView(this@SettingsActivity).apply {
                text = this@SettingsActivity.getString(R.string.reset_to, "$resetTo$suffix"); textSize = 13f; setTextColor(link); typeface = semi
                setPadding(dp(12), dp(2), dp(12), dp(2))
                setOnClickListener { seek.progress = resetTo.coerceIn(lo, hi) - lo }
            })
            head.addView(value)
            box.addView(head)
            box.addView(seek.apply {
                max = hi - lo; progress = prefs.getInt(key, def).coerceIn(lo, hi) - lo
                onChange = { p -> val v = lo + p; prefs.edit().putInt(key, v).apply(); value.text = "$v$suffix"; onValue?.invoke(v) }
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

    private fun pageHeader(p: SettingsPage) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), dp(4), dp(4)) }
        row.addView(ImageView(this).apply {
            setImageDrawable(getDrawable(R.drawable.ic_back)!!.mutate().apply { setTint(fg) })
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = cardBg(dp(22).toFloat())
            setOnClickListener { page = page?.parent; build() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), 0) }
        texts.addView(TextView(this).apply { text = getString(p.title); textSize = 24f; setTextColor(fg); typeface = bold })
        texts.addView(TextView(this).apply { text = a.getString(p.sub); textSize = 13f; setTextColor(muted) })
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
            val cb = android.window.OnBackInvokedCallback { page = page?.parent; build() }
            d.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        } else if (page == null) {
            (backCallback as? android.window.OnBackInvokedCallback)?.let { d.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page != null) { page = page?.parent; build() } else super.onBackPressed()
    }

    /** A page's rows: shown when that page is open (the main page shows tiles instead). */
    internal fun section(p: SettingsPage, fill: Section.() -> Unit) {
        if (page != p) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
        Section(box).fill()
        col.addView(View(this), LinearLayout.LayoutParams(1, dp(14)))
        col.addView(box)
    }

    /** "التشغيل" on the main page: what is still needed for the keyboard to work, shown in full above the tiles. */
    private fun setupSection(fill: Section.() -> Unit) {
        col.addView(TextView(this).apply { text = this@SettingsActivity.getString(R.string.setup); textSize = 13f; setTextColor(muted); typeface = semi; setPadding(dp(8), dp(22), dp(8), dp(8)) })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = cardBg(dp(20).toFloat()); clipToOutline = true }
        Section(box).fill()
        col.addView(box)
    }

    /** A card of rows outside the usual one-card-per-page layout. */
    internal fun card(fill: Section.() -> Unit) {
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
            EXPORT_LEARNED -> scope.launch(Dispatchers.IO) {
                val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(Backup.export(filesDir).toByteArray()) } }.isSuccess
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, if (ok) this@SettingsActivity.getString(R.string.exported) else this@SettingsActivity.getString(R.string.couldn_t_write_the_file), Toast.LENGTH_SHORT).show() }
            }
            IMPORT_LEARNED -> scope.launch(Dispatchers.IO) {
                val n = runCatching { Backup.import(filesDir, contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }.getOrDefault(-1)
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, if (n >= 0) this@SettingsActivity.getString(R.string.added) else this@SettingsActivity.getString(R.string.this_file_is_not_a_keyboard), Toast.LENGTH_SHORT).show() }
            }
            PICK_BG -> scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }!!
                    val blurred = Glass.makeBlurred(bmp)
                    Glass.bgFile(this@SettingsActivity).outputStream().use { blurred.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    prefs.edit().putString(Prefs.THEME, "glass").apply()
                }.isSuccess
                withContext(Dispatchers.Main) { Toast.makeText(this@SettingsActivity, if (ok) this@SettingsActivity.getString(R.string.background_changed) else this@SettingsActivity.getString(R.string.couldn_t_open_the_picture), Toast.LENGTH_SHORT).show(); build() }
            }
            PICK_FONT -> scope.launch(Dispatchers.IO) {
                // fonts are tens of megabytes: copied and checked away from the screen's thread
                val name = displayName(uri).replace(Regex("[^A-Za-z0-9._ -]"), "_").let { if (it.contains('.')) it else "$it.ttf" }
                val f = java.io.File(Glass.emojiDir(this@SettingsActivity), name)
                val ok = runCatching {
                    contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    if (!FontCheck.isFont(f)) error("not a font")
                }.isSuccess
                if (!ok) f.delete()
                withContext(Dispatchers.Main) {
                    if (isDestroyed) return@withContext
                    if (ok) prefs.edit().putString("emoji_font", f.name).apply()
                    Toast.makeText(this@SettingsActivity, if (ok) this@SettingsActivity.getString(R.string.font_added_and_selected) else this@SettingsActivity.getString(R.string.this_file_is_not_a_valid), Toast.LENGTH_SHORT).show()
                    build()
                }
            }
        }
    }
}

/** Equal cells in as few rows as keep every label whole: all in one row, else halved (6 → 3 + 3 → 2 + 2 + 2). */
class SegmentGrid(ctx: android.content.Context) : ViewGroup(ctx) {
    private var perRow = 1
    /** At most this many cells on a row (0 = no limit): 3 options with 2 give 2 on top and 1 under them. */
    var maxPerRow = 0
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val inner = w - paddingLeft - paddingRight
        val n = childCount
        val need = (0 until n).maxOfOrNull { getChildAt(it).measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED); getChildAt(it).measuredWidth } ?: 0
        perRow = maxOf(if (maxPerRow > 0) minOf(n, maxPerRow) else n, 1)
        while (perRow > 1 && need > inner / perRow) perRow = (perRow + 1) / 2
        var h = paddingTop + paddingBottom
        for (r in 0 until n step perRow) {
            val inRow = minOf(perRow, n - r); var rowH = 0
            for (i in r until r + inRow) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(inner / inRow, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rowH = maxOf(rowH, getChildAt(i).measuredHeight)
            }
            h += rowH
        }
        setMeasuredDimension(w, resolveSize(h, hSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val inner = r - l - paddingLeft - paddingRight
        var y = paddingTop
        for (s in 0 until childCount step perRow) {
            val inRow = minOf(perRow, childCount - s); val cw = inner / inRow; var rowH = 0
            for (k in 0 until inRow) {
                val c = getChildAt(s + k)
                val x = if (rtl) paddingLeft + inner - (k + 1) * cw else paddingLeft + k * cw
                c.layout(x, y, x + cw, y + c.measuredHeight); rowH = maxOf(rowH, c.measuredHeight)
            }
            y += rowH
        }
    }
}
