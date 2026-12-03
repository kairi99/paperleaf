// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.kairi99.scanner

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** How long the layout model and the OCR engine stay in memory after their last use. */
const val IDLE_RELEASE_MS = 30_000L

/** Runs a task once after a delay; closing the result cancels it. Injected so tests need no real time. */
fun interface IdleScheduler {
    fun schedule(delayMs: Long, task: Runnable): AutoCloseable
}

/** Never fires (the default in tests that don't care). */
val NoIdleScheduler = IdleScheduler { _, _ -> AutoCloseable { } }

/** One daemon thread; the release itself is short and never touches the UI. */
fun threadIdleScheduler(): IdleScheduler {
    val pool = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "idle-release").apply { isDaemon = true } }
    return IdleScheduler { ms, task -> pool.schedule(task, ms, TimeUnit.MILLISECONDS).let { f -> AutoCloseable { f.cancel(false) } } }
}

/** [touch] (re)starts the countdown; [action] runs when it ends without another touch. */
class IdleTimer(private val scheduler: IdleScheduler, private val delayMs: Long = IDLE_RELEASE_MS, private val action: () -> Unit) {
    private var pending: AutoCloseable? = null

    @Synchronized fun touch() {
        pending?.close()
        pending = scheduler.schedule(delayMs) { action() }
    }
}

/** Memory-trim levels at which idle native objects are freed at once: RUNNING_LOW (10) and above, which includes UI_HIDDEN (20). */
fun shouldReleaseOnTrim(level: Int) = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW

/** Calls each of [releasers] (each one skips work that is running) when [level] asks for it. */
fun releaseOnTrim(level: Int, vararg releasers: () -> Unit) {
    if (shouldReleaseOnTrim(level)) releasers.forEach { it() }
}
