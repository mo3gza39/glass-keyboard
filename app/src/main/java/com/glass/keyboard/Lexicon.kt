package com.glass.keyboard

import android.content.Context

/** One [Dictionary] per language for the whole app, so the keyboard and the spell checker don't load the word list twice. */
object Lexicon {
    private val dicts = HashMap<String, Dictionary>()
    private val loader = Background.serial()

    /** The dictionary for [lang]; it loads in the background the first time, then [onReady] runs (on the loader thread). */
    @Synchronized fun get(ctx: Context, lang: String, onReady: (() -> Unit)? = null): Dictionary = dicts.getOrPut(lang) {
        Dictionary(ctx.applicationContext, lang).also { d ->
            d.blockOffensive = Prefs.blockOffensive(Prefs.of(ctx))
            Background.run(loader) {
                runCatching { d.load() }
                onReady?.invoke()
                runCatching { d.warmUp() }      // the short-prefix caches, so the first key doesn't pay for them
            }
        }
    }
}
