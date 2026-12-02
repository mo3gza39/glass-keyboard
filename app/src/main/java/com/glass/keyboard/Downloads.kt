package com.glass.keyboard

import android.content.Context
import android.net.ConnectivityManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * An emoji font the settings can download. [sha256] pins the exact file: anything else that comes back from the link
 * (an error page, a replaced file) is refused. [scan] is the file's VirusTotal report.
 */
class RemoteFont(val name: String, val pixeldrainId: String, val sizeMb: Int, val sha256: String, val scan: String) {
    /** The file itself (the /u/ address is a web page about it). */
    val url get() = "https://pixeldrain.com/api/file/$pixeldrainId?download"
    val fileName get() = "$name.ttf"

    companion object {
        val ALL = listOf(
            RemoteFont("Buffer Emoji", "3vxNtvWf", 45, "b30803353155abfc273e8757a06f72f7c3f5188d0d36c78fddf735541f0f0567",
                "https://www.virustotal.com/gui/file/b30803353155abfc273e8757a06f72f7c3f5188d0d36c78fddf735541f0f0567/detection"),
            RemoteFont("Classic", "UGkmKCFe", 10, "15671215ab769fdc7162a045d56fd7d7e477c51b04e6b3c761d914d8fdd6cc44",
                "https://www.virustotal.com/gui/file/15671215ab769fdc7162a045d56fd7d7e477c51b04e6b3c761d914d8fdd6cc44/detection"),
        )
    }
}

object FontCheck {
    /** The first bytes of a TrueType / OpenType font or collection. */
    fun hasFontMagic(head: ByteArray): Boolean {
        if (head.size < 4) return false
        if (head[0] == 0.toByte() && head[1] == 1.toByte() && head[2] == 0.toByte() && head[3] == 0.toByte()) return true
        return String(head, 0, 4, Charsets.US_ASCII) in setOf("OTTO", "true", "ttcf")
    }

    /** True when [f] starts like a font. (Typeface.createFromFile can't tell: for a file that is not a font it quietly returns the default typeface.) */
    fun isFont(f: File): Boolean = runCatching {
        f.inputStream().use { s -> val h = ByteArray(4); s.read(h) == 4 && hasFontMagic(h) }
    }.getOrDefault(false)

    fun sha256(s: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

object Net {
    /** True on mobile data (or any connection that counts the megabytes); false on Wi-Fi or when offline. */
    fun metered(ctx: Context): Boolean =
        ctx.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork != null && it.isActiveNetworkMetered } ?: false
}

/**
 * The GIF key. Build has it built in (from the GIPHY_API_KEY secret on GitHub). V can have it typed into the settings
 * once: it is encrypted with a key that Android Keystore keeps inside this phone, and stored in secure.xml, which is
 * left out of the backup (it could not be decrypted on another phone anyway).
 */
object GifKey {
    private const val ALIAS = "glass_gif_key"
    private const val PREFS = "secure"
    private const val ENTRY = "giphy"

    fun get(ctx: Context): String {
        if (BuildConfig.GIPHY_KEY.isNotEmpty()) return BuildConfig.GIPHY_KEY
        if (!BuildConfig.USER_GIPHY_KEY) return ""
        cached?.let { return it }
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ENTRY, null) ?: return ""
        return runCatching {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        }.getOrDefault("").also { cached = it }
    }

    /** True when a key was typed in the settings (V only). */
    fun isStored(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(ENTRY)

    fun save(ctx: Context, key: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        val out = c.iv + c.doFinal(key.trim().toByteArray(Charsets.UTF_8))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(ENTRY, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        cached = key.trim()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(ENTRY).apply()
        cached = null
    }

    @Volatile private var cached: String? = null

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }
}
