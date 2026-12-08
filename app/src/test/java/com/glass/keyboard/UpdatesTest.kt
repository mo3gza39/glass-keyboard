package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The latest-release answer from GitHub is read into a Build number, the APK's address and its size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdatesTest {
    private fun release(tag: String, apk: String? = "Glass-Keyboard-Build-9.apk", pre: Boolean = false): String {
        val assets = org.json.JSONArray().put(org.json.JSONObject().put("name", "notes.txt").put("size", 3).put("browser_download_url", "https://x/notes.txt"))
        if (apk != null) assets.put(org.json.JSONObject().put("name", apk).put("size", 6_400_000).put("browser_download_url", "https://github.com/mo3gza39/glass-keyboard/releases/download/build-9/$apk"))
        return org.json.JSONObject().put("tag_name", tag).put("name", "Glass Keyboard Build 9").put("draft", false).put("prerelease", pre)
            .put("body", "## Glass Keyboard Build 9\n- one").put("assets", assets).toString()
    }

    @Test fun readsTheBuildItsApkAndSize() {
        val r = Updates.parse(release("build-9"))!!
        assertEquals(9, r.build)
        assertEquals(6_400_000L, r.size)
        assertEquals("Glass-Keyboard-Build-9.apk", r.fileName)
        assertEquals(r, Updates.Release.fromJson(r.json()))
    }

    @Test fun ignoresWhatIsNotABuild() {
        assertNull(Updates.parse(release("v2.60")))
        assertNull(Updates.parse(release("build-9", apk = null)))
        assertNull(Updates.parse(release("build-9", pre = true)))
        assertNull(Updates.parse("not json"))
    }
}
