package com.glass.keyboard

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Where background work runs. Work tied to a screen (the keyboard, the settings, a panel) uses that screen's own scope
 * and stops when it closes. Work that belongs to the app (saving what was learned, loading the dictionaries) runs in
 * [app] and finishes even if the keyboard closes meanwhile.
 *
 * A failure in background work never takes the keyboard down: it is dropped, as the executors before it did with
 * their runCatching around every task.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal object Background {
    private val ignore = CoroutineExceptionHandler { _, _ -> }

    /** Lives as long as the app's process. */
    val app = CoroutineScope(SupervisorJob() + Dispatchers.Default + ignore)

    /** One task at a time, in the order they were started: saves land in order, an older one never lands last. */
    fun serial(): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** At most [n] tasks at a time (the GIF previews). */
    fun parallel(n: Int): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(n)

    /** A scope for a screen: its work stops when [CoroutineScope.cancel][kotlinx.coroutines.cancel] is called on it. */
    fun screen() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + ignore)

    /** Runs [block] on [dispatcher] in the app scope (the replacement for executor.execute). */
    fun run(dispatcher: CoroutineDispatcher, block: () -> Unit) { app.launch(dispatcher) { block() } }
}
