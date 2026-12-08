package com.glass.keyboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Which pictures are screenshots, which one the strip offers, and the crop box (no Android needed). */
class ShotsLogicTest {
    @Test fun screenshotsAreToldApartFromPhotos() {
        assertTrue(Shots.isScreenshot("DCIM/Screenshots/", "Screenshot_20261207-101010_WhatsApp.jpg"))
        assertTrue(Shots.isScreenshot("Pictures/Screenshots/", "IMG_1.png"))
        assertTrue(Shots.isScreenshot("/storage/emulated/0/Pictures/Screenshots/Screenshot_2026.png", null))
        // only the Screenshots folder: a picture named like a screenshot anywhere else is not read
        assertFalse(Shots.isScreenshot("/storage/emulated/0/Pictures/", "Screenshot_2026.png"))
        assertFalse(Shots.isScreenshot("Pictures/MyScreenshotsEdits/", "a.png"))
        assertFalse(Shots.isScreenshot("DCIM/Camera/", "IMG_20261207_101010.jpg"))
        assertFalse(Shots.isScreenshot("Pictures/WhatsApp/", "IMG-20261207-WA0001.jpg"))
    }

    @Test fun aPictureGoesInAsItIsOrAsPngOrThroughTheShareMenu() {
        assertEquals("image/jpeg", Shots.typeFor("image/jpeg", arrayOf("image/*")))
        assertEquals("image/png", Shots.typeFor("image/jpeg", arrayOf("image/gif", "image/png")))
        assertEquals("image/png", Shots.typeFor("image/png", arrayOf("image/png")))
        assertNull(Shots.typeFor("image/jpeg", arrayOf("image/gif")))
        assertNull(Shots.typeFor("image/png", emptyArray()))
    }

    @Test fun theCropBoxStaysInsideThePictureAndNeverGetsTooSmall() {
        val b = CropBox(1000f, 2000f, min = 48f)
        assertTrue(b.full)
        assertEquals("lt", b.start(5f, 5f, 30f)); b.drag(200f, 300f); b.end()
        assertEquals(200f, b.l); assertEquals(300f, b.t)
        assertEquals("b", b.start(500f, 1990f, 30f)); b.drag(0f, -5000f); b.end()
        assertEquals(348f, b.b)   // never shorter than 48
        assertEquals("in", b.start(500f, 320f, 10f)); b.drag(-1000f, 0f); b.end()
        assertEquals(0f, b.l); assertEquals(800f, b.r)   // moved as a whole, stopped at the edge
        assertFalse(b.full)
        b.reset(); assertTrue(b.full)
    }
}

/** The editor's tools on a real picture, and the keyboard sending a screenshot. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShotsRobolectricTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A test picture: left half red, right half blue, with a white stripe so pixelating has something to blur. */
    private fun picture(w: Int = 400, h: Int = 800) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until h) for (x in 0 until w) setPixel(x, y, if (x % 20 < 4) Color.WHITE else if (x < w / 2) Color.RED else Color.BLUE)
    }

    private fun shot(id: Long, ageMin: Long, now: Long) = Shot(id, Uri.EMPTY, now - ageMin * 60_000)

    @Test fun theStripOffersTheNewestUnsentScreenshotUntilItIsSent() {
        val now = 10_000_000_000L
        val list = listOf(shot(30, 1, now), shot(20, 60, now), shot(10, 60 * 30, now))   // newest first
        assertEquals(30L, Shots.pick(list, done = 0, offer = -1, now = now)?.id)
        // sent (or ✕): the next one down is older than what was sent, so nothing is offered
        assertNull(Shots.pick(list, done = 30, offer = -1, now = now))
        // only screenshots of the last day show by themselves
        assertNull(Shots.pick(listOf(shot(10, 60 * 30, now)), done = 0, offer = -1, now = now))
        // one you just edited comes first, even an old or sent one
        assertEquals(10L, Shots.pick(list, done = 30, offer = 10, now = now)?.id)
    }

    @Test fun pixelatingOnlyChangesWhereTheFingerWent() {
        val c = ShotCanvas(ctx, picture())
        c.tool = ShotCanvas.Tool.PIXEL; c.brush = 0.1f   // 40 px wide
        val before = c.bmp.getPixel(2, 400)   // white stripe, inside the stroke
        val outside = c.bmp.getPixel(2, 100)
        c.beginStroke(); c.paint(0f, 400f, 300f, 400f); c.endStroke()
        assertNotEquals(before, c.bmp.getPixel(2, 400))
        assertEquals(outside, c.bmp.getPixel(2, 100))
        assertTrue(c.canUndo)
        c.undo()
        assertEquals(before, c.bmp.getPixel(2, 400))
    }

    @Test fun theEditorOpensReadyToZoomAndATappedToolTakesOver() {
        val c = ShotCanvas(ctx, picture())
        assertNull(c.tool)   // no tool: two fingers zoom
        c.zoomBy(10f, 100f, 100f); assertEquals(6f, c.zoom, 0.01f)   // never closer than 6×
        c.zoomBy(0.01f, 100f, 100f); assertEquals(1f, c.zoom, 0.01f)  // never smaller than the whole picture
        c.tool = ShotCanvas.Tool.PIXEL; c.tool = null
        assertNull(c.tool)
    }

    @Test fun appNamesAreKeptWhileTypingThereNeverLookedUpLater() {
        val p = Prefs.of(ctx); p.edit().clear().commit()
        // never typed in: its package name, nothing asked of the phone
        assertEquals("com.example.chat", AppModes.label(p, "com.example.chat"))
        AppModes.remember(ctx, p, ctx.packageName)
        val t0 = System.currentTimeMillis()
        while (AppModes.label(p, ctx.packageName) == ctx.packageName && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertNotEquals(ctx.packageName, AppModes.label(p, ctx.packageName))
        AppModes.clear(p)
        assertEquals(ctx.packageName, AppModes.label(p, ctx.packageName))
    }

    @Test fun theInstalledAppsAreReadOnlyOnceAllowed() {
        val p = Prefs.of(ctx); p.edit().clear().commit()
        assertFalse(InstalledApps.romAsks(ctx))          // a phone without its own permission for it
        assertFalse(InstalledApps.allowed(ctx, p))       // so the keyboard asks first
        InstalledApps.setAllowed(p, true)
        assertTrue(InstalledApps.allowed(ctx, p))
        assertTrue(InstalledApps.list(ctx).none { it.first == ctx.packageName })   // never the keyboard itself
        InstalledApps.setAllowed(p, false)
        assertFalse(InstalledApps.allowed(ctx, p))
        // the phone's own parts are never listed, apps you installed are
        assertFalse(InstalledApps.userApp(ctx, "com.android.systemui"))
        assertFalse(InstalledApps.userApp(ctx, ctx.packageName))
        assertTrue(InstalledApps.userApp(ctx, "com.whatsapp"))
    }

    @Test fun croppingCutsThePictureAndKeepsTheTextsInPlace() {
        val c = ShotCanvas(ctx, picture())
        c.texts += ShotText("hi", 200f, 400f, Color.YELLOW, 40f)
        c.tool = ShotCanvas.Tool.CROP
        c.crop.start(0f, 0f, 20f); c.crop.drag(100f, 200f); c.crop.end()
        c.applyCrop()
        assertEquals(300, c.bmp.width); assertEquals(600, c.bmp.height)
        assertEquals(100f, c.texts[0].x); assertEquals(200f, c.texts[0].y)
        c.undo()
        assertEquals(400, c.bmp.width)
    }

    @Test fun theFinishedPictureHasItsTextWrittenOnIt() {
        val c = ShotCanvas(ctx, picture())
        val plain = c.render()
        c.texts += ShotText("HELLO", 200f, 400f, Color.YELLOW, 80f)
        val out = c.render()
        var diff = 0
        for (y in 360 until 440) for (x in 60 until 340) if (out.getPixel(x, y) != plain.getPixel(x, y)) diff++
        assertTrue("text pixels: $diff", diff > 500)
        // only the rendered copy has the text: the picture being edited does not
        assertEquals(plain.getPixel(200, 400), c.bmp.getPixel(200, 400))
    }

    // ---------------------------------------------------------------- sending from the keyboard

    private lateinit var ime: GlassIME
    private val committed = ArrayList<InputContentInfo>()

    private fun keyboard(types: Array<String>) {
        // the gallery itself is not looked at here (the test hands the keyboard its screenshot)
        Prefs.of(ctx).edit().clear().putString(Prefs.LANG, "en").putString(Prefs.SOUND, "off").putBoolean(Prefs.SHOTS, false).commit()
        shadowOf(ctx as android.app.Application).grantPermissions(Shots.permission())
        // FileProvider remembers each app folder for good, and every test gets a new one: forget the last test's
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        ime = Robolectric.buildService(GlassIME::class.java).create().get()
        ime.onCreateInputView()
        val field = EditText(ctx).apply { inputType = InputType.TYPE_CLASS_TEXT }
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; contentMimeTypes = types }
        val real = field.onCreateInputConnection(info)
        info.contentMimeTypes = types
        // a chat that takes pictures from the keyboard: what it was given is kept
        val ic: InputConnection = object : InputConnectionWrapper(real, false) {
            override fun commitContent(c: InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean { committed += c; return true }
        }
        for ((n, v) in listOf("mStartedInputConnection" to ic, "mInputEditorInfo" to info, "mInputStarted" to true))
            android.inputmethodservice.InputMethodService::class.java.getDeclaredField(n).apply { isAccessible = true }.set(ime, v)
        ime.onStartInputView(info, false)
        idle()
    }

    /** A screenshot file standing in for one from the gallery. */
    private fun screenshot(id: Long): Shot {
        val f = File(ctx.cacheDir, "Screenshot_$id.png")
        f.outputStream().use { picture(40, 80).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Shot(id, Uri.fromFile(f), System.currentTimeMillis())
    }

    private fun waitFor(what: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!what() && System.currentTimeMillis() - t0 < 5000) { idle(); Thread.sleep(20) }
        idle()
    }

    @Test fun theNewScreenshotShowsInTheStripAndGoesStraightIntoTheChat() {
        keyboard(arrayOf("image/png", "image/gif"))
        val s = screenshot(41)
        ime.shotOffer = s; ime.updateSuggestions(); idle()
        assertTrue(ime.bar.shot)
        ime.onShot("send")
        waitFor { committed.isNotEmpty() }
        assertEquals(1, committed.size)
        assertEquals("image/png", committed[0].description.getMimeType(0))
        assertNull(ime.shotOffer)
        assertFalse(ime.bar.shot)
        // sent: it is never offered again
        assertNull(Shots.pick(listOf(s), Prefs.of(ctx).getLong("shots_done", 0), -1))
    }

    @Test fun anAppThatTakesNoPicturesGetsItThroughTheShareMenu() {
        keyboard(emptyArray())
        val s = screenshot(42)
        ime.shotOffer = s; ime.updateSuggestions(); idle()
        ime.onShot("send")
        var started: Intent? = null
        waitFor { started = shadowOf(ctx as android.app.Application).nextStartedActivity; started != null }
        assertNotNull(started)
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
        val inner = started!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertTrue(committed.isEmpty())
    }

    @Test fun dismissedScreenshotsStayGoneAndIncognitoShowsNone() {
        keyboard(arrayOf("image/png"))
        ime.shotOffer = screenshot(43); ime.updateSuggestions(); idle()
        assertTrue(ime.bar.shot)
        ime.onShot("dismiss"); idle()
        assertFalse(ime.bar.shot)
        assertEquals(43L, Prefs.of(ctx).getLong("shots_done", 0))
        ime.shotOffer = screenshot(44)
        ime.runTool("incognito", fromPanel = false); idle()
        ime.updateSuggestions(); idle()
        assertFalse(ime.bar.shot)
    }

    @Test fun typingGivesTheStripBackToTheSuggestions() {
        keyboard(arrayOf("image/png"))
        ime.shotOffer = screenshot(46); ime.updateSuggestions(); idle()
        assertTrue(ime.bar.shot)
        for (c in "hi ") ime.onKey(if (c == ' ') Key(KT.SPACE, " ", out = " ") else Key(KT.CHAR, c.toString()), null)
        idle()
        assertFalse(ime.bar.shot)   // after a space the next-word suggestions are back, not the screenshot
        // the next time the keyboard opens it is offered again (it was not sent)
        ime.onStartInputView(ime.currentInputEditorInfo!!, false); ime.shotOffer = screenshot(46); ime.updateSuggestions(); idle()
        assertTrue(ime.bar.shot)
    }

    @Test fun anEditedScreenshotIsSentAsEdited() {
        keyboard(arrayOf("image/png"))
        val s = screenshot(45)
        Shots.editedFile(ctx, s.id).outputStream().use { picture(30, 30).compress(Bitmap.CompressFormat.PNG, 100, it) }
        Shots.offer(ctx, s)
        assertEquals(45L, Shots.pick(listOf(s), 1000, Prefs.of(ctx).getLong("shots_offer", -1))?.id)
        ime.shotOffer = s; ime.updateSuggestions(); idle()
        ime.onShot("send")
        waitFor { committed.isNotEmpty() }
        assertTrue(committed[0].contentUri.toString().endsWith("edit-45.png"))
        assertEquals(-1L, Prefs.of(ctx).getLong("shots_offer", -1))
    }
}
