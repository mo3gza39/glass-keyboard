package com.glass.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The screens' texts in the five languages: none missing, the same placeholders everywhere, the right plural forms. */
class StringResourcesTest {
    private val res = File("src/main/res")
    private val locales = listOf("values-ar", "values-fr", "values-es", "values-de")

    private fun strings(dir: String): Map<String, String> = File(res, dir).listFiles { f -> f.name.startsWith("strings") }!!
        .flatMap { f -> Regex("""<string name="([^"]+)"([^>]*)>(.*?)</string>""").findAll(f.readText()).filter { "translatable=\"false\"" !in it.groupValues[2] }
            .map { it.groupValues[1] to it.groupValues[3] }.toList() }.toMap()

    private fun plurals(dir: String): Map<String, Map<String, String>> =
        Regex("""<plurals name="([^"]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(File(res, "$dir/plurals.xml").readText())
            .associate { m -> m.groupValues[1] to Regex("""<item quantity="(\w+)">(.*?)</item>""").findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] } }

    private fun placeholders(s: String) = Regex("""%(\d)\$[sd]""").findAll(s).map { it.groupValues[1] }.toSet()

    @Test fun everyTextIsInEveryLanguage() {
        val en = strings("values").filterKeys { it != "app_name" }
        assertTrue(en.size > 250)
        for (d in locales) {
            val other = strings(d)
            assertEquals("missing in $d", emptySet<String>(), en.keys - other.keys)
            assertEquals("only in $d", emptySet<String>(), other.keys - en.keys)
            for ((k, v) in en) assertEquals("placeholders of $k in $d", placeholders(v), placeholders(other.getValue(k)))
            for ((k, v) in other) assertTrue("$k in $d is empty", v.isNotBlank())
        }
    }

    @Test fun pluralsHaveTheFormsEachLanguageNeeds() {
        val en = plurals("values")
        for (d in locales) assertEquals(d, en.keys, plurals(d).keys)
        // Arabic has six plural forms; the others need at least "one" and "other"
        for ((name, forms) in plurals("values-ar")) assertEquals(name, setOf("zero", "one", "two", "few", "many", "other"), forms.keys)
        for (d in listOf("values", "values-fr", "values-es", "values-de")) for ((name, forms) in plurals(d)) assertTrue("$name in $d", forms.keys.containsAll(setOf("one", "other")))
    }

    @Test fun noOldStyleTextLookupIsLeft() {
        // texts used to be looked up by their Arabic sentence; every screen now uses string resources
        val left = File("src/main/java/com/glass/keyboard").walk().filter { it.isFile }.filter { Regex("""\bL\.[tf]\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), left)
    }
}
