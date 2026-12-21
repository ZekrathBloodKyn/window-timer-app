package dev.wolsey.windowtimer.data.store

import android.content.Context
import dev.wolsey.windowtimer.WindowTimerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async

/**
 * Runs [block] in the app-wide scope and waits for its result. If the caller is cancelled,
 * because the screen that started it closed, the caller stops waiting but [block] still runs
 * to the end, so a save isn't lost. Store functions that write wrap their work in this.
 *
 * This is the pattern in developer.android.com/kotlin/coroutines/coroutines-best-practices
 * ("Creating coroutines in the business and data layer").
 */
suspend fun <T> outlivingCaller(context: Context, block: suspend () -> T): T =
    outlivingCaller((context.applicationContext as WindowTimerApp).scope, block)

/** [outlivingCaller] in a given [scope], so tests can supply their own. */
internal suspend fun <T> outlivingCaller(scope: CoroutineScope, block: suspend () -> T): T =
    scope.async { block() }.await()
