package com.ribin.lumentv

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * "Home pressed while LumenTV is already in front" -> reset the screen to its resting state.
 *
 * MainActivity is singleTask, so every Home press arrives as onNewIntent(MAIN/HOME), whether we
 * were in front or are coming back from another app. The activity's own state can't tell the
 * two apart there: a resumed activity is paused around onNewIntent, and a stopped one is
 * restarted BEFORE it (Android 10+), so both look "started". What does differ is whether we
 * were stopped since we last resumed: coming back from an app we were, in front we were not.
 */
internal object HomeReset {
    val presses = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // true from onStop until the next onResume (which comes after onNewIntent)
    @Volatile var stoppedSinceResume = false

    fun onNewIntent(intent: Intent) {
        if (intent.action != Intent.ACTION_MAIN || !intent.hasCategory(Intent.CATEGORY_HOME)) return
        BootLaunch.cancel() // Home during the "Opening X…" window means stay on Home
        if (!stoppedSinceResume) presses.tryEmit(Unit)
    }
}

/** Runs [onReset] for each Home press that found LumenTV already in front. */
@Composable
internal fun HomeResetEffect(onReset: suspend () -> Unit) {
    val reset by rememberUpdatedState(onReset)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> HomeReset.stoppedSinceResume = true
                Lifecycle.Event.ON_RESUME -> HomeReset.stoppedSinceResume = false
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) { HomeReset.presses.collect { reset() } }
}
