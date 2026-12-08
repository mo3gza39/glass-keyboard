package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class CardNumberTest {
    @Test fun cardNumbersAreNeverLearned() {
        // test card numbers (they pass the Luhn check), with and without separators, in Western and Arabic digits
        assertTrue(TokenStore.looksLikeCard("4111111111111111"))
        assertTrue(TokenStore.looksLikeCard("4111-1111-1111-1111"))
        assertTrue(TokenStore.looksLikeCard("٤١١١١١١١١١١١١١١١"))
        assertTrue(TokenStore.looksLikeCard("5500005555555559"))
        assertFalse(TokenStore.learnable("4111111111111111"))
    }

    @Test fun otherNumbersStillAre() {
        assertFalse(TokenStore.looksLikeCard("4111111111111112"))   // fails Luhn
        assertFalse(TokenStore.looksLikeCard("01012345678"))        // a phone number: 11 digits
        assertFalse(TokenStore.learnable("01012345678"))           // local numbers are not kept
        assertTrue(TokenStore.learnable("+201012345678"))          // international ones are
        assertTrue(TokenStore.learnable("ali@example.com"))
    }

    @Test fun purgeKeepsOnlyEmailsAndInternationalNumbers() {
        val dir = Files.createTempDirectory("kb").toFile()
        File(dir, TokenStore.FILE).writeText("1234\t3\nali@example.com\t2\n01012345678\t5\n+201012345678\t4")
        TokenStore.purgeNumbersOnce(dir)
        assertEquals("ali@example.com\t2\n+201012345678\t4", File(dir, TokenStore.FILE).readText())
    }
}

class FontCheckTest {
    @Test fun recognisesFontsAndRefusesPages() {
        assertTrue(FontCheck.hasFontMagic(byteArrayOf(0, 1, 0, 0)))
        assertTrue(FontCheck.hasFontMagic("OTTO".toByteArray()))
        assertTrue(FontCheck.hasFontMagic("ttcf".toByteArray()))
        assertFalse(FontCheck.hasFontMagic("<!DO".toByteArray()))   // an HTML error page
        assertFalse(FontCheck.hasFontMagic("{\"su".toByteArray()))   // a JSON error
    }

    @Test fun sha256OfAKnownText() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", FontCheck.sha256(ByteArrayInputStream("abc".toByteArray())))
    }

    @Test fun everyRemoteFontIsPinnedAndScanned() {
        for (f in RemoteFont.ALL) {
            assertEquals(64, f.sha256.length)
            assertTrue(f.scan.contains(f.sha256))                   // the scan report is for exactly this file
            assertTrue(f.url.startsWith("https://pixeldrain.com/api/file/"))
        }
    }
}

class BackupCountTest {
    @Test fun countsOnlyWhatTheBackupBrought() {
        val dir = Files.createTempDirectory("kb").toFile()
        File(dir, "learned_en.tsv").writeText("hello\t3\nworld\t2")
        val n = Backup.import(dir, "${Backup.HEADER}\n@@ learned_en.tsv\nhello\t5\nnew\t1\n")
        assertEquals(2, n)
        assertEquals(setOf("hello\t5", "world\t2", "new\t1"), File(dir, "learned_en.tsv").readLines().toSet())
        assertFalse(File(dir, "learned_en.tsv.tmp").exists())
    }
}

class LearnedCapTest {
    @Test fun learnedWordsStayUnderTheCap() {
        val d = Dictionary("en", Files.createTempDirectory("kb").toFile()) { File("src/main/assets/dict_en.txt").inputStream() }.also { it.load() }
        d.learn("keepme", null, 50)
        for (i in 0 until Dictionary.MAX_LEARNED + 2_100) d.learn("w" + Integer.toString(i, 26).map { 'a' + Character.digit(it, 26) }.joinToString(""), null)
        val f = Dictionary::class.java.getDeclaredField("learned").apply { isAccessible = true }
        val size = (f.get(d) as Map<*, *>).size
        assertTrue("size $size", size <= Dictionary.MAX_LEARNED + 2_000)
        assertTrue(d.knows("keepme"))   // the most used word survives the trim
    }
}

class SoundMigrationTest {
    @Test fun soundNamesMoveOnceAndKeepTheSameSound() {
        val p = FakePrefs()
        p.edit().putString(Prefs.SOUND, "ios").apply()
        Prefs.migrate(p); assertEquals("modern", p.getString(Prefs.SOUND, null))
        Prefs.migrate(p); assertEquals("modern", p.getString(Prefs.SOUND, null))   // the second start leaves it alone
        val q = FakePrefs(); q.edit().putString(Prefs.SOUND, "modern").apply()
        Prefs.migrate(q); assertEquals("classic", q.getString(Prefs.SOUND, null))
    }
}

/** A small in-memory SharedPreferences for tests that don't need Android. */
class FakePrefs : android.content.SharedPreferences {
    private val m = HashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = m
    override fun getString(k: String, d: String?) = m[k] as String? ?: d
    override fun getStringSet(k: String, d: MutableSet<String>?) = @Suppress("UNCHECKED_CAST") (m[k] as MutableSet<String>?) ?: d
    override fun getInt(k: String, d: Int) = m[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = m[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = m[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = m[k] as Boolean? ?: d
    override fun contains(k: String) = m.containsKey(k)
    override fun registerOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
        override fun putString(k: String, v: String?) = apply { m[k] = v }
        override fun putStringSet(k: String, v: MutableSet<String>?) = apply { m[k] = v }
        override fun putInt(k: String, v: Int) = apply { m[k] = v }
        override fun putLong(k: String, v: Long) = apply { m[k] = v }
        override fun putFloat(k: String, v: Float) = apply { m[k] = v }
        override fun putBoolean(k: String, v: Boolean) = apply { m[k] = v }
        override fun remove(k: String) = apply { m.remove(k) }
        override fun clear() = apply { m.clear() }
        override fun commit() = true
        override fun apply() {}
    }
}
