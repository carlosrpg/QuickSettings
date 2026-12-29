package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.wheel.WheelKeyAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps an assistant from opening on the voice button: a state that goes on [armMs] into a press and off [lingerMs]
 * after the release. A press released before [armMs] never turns it on.
 *
 * As set by default it is for Android Auto, which opens the phone's assistant from 600 ms into the press, looking again
 * until the release, unless the car says an assistant is in use. That pauses its music, so a short press must not do it.
 */
internal class AssistantHold(
    private val scope: CoroutineScope,
    private val armMs: Long = 350,
    private val lingerMs: Long = 400,
    /** For a release that never arrives: the state must not stay on. */
    private val maxMs: Long = 15_000,
    private val setActive: (Boolean) -> Boolean,
) {
    private var job: Job? = null
    private var active = false

    @Synchronized
    fun onKey(action: Int) {
        when (action) {
            WheelKeyAction.PRESS -> {
                job?.cancel()
                job = scope.launch {
                    delay(armMs)
                    switch(true)
                    delay(maxMs)
                    switch(false)
                }
            }
            WheelKeyAction.RELEASE, WheelKeyAction.LONG_RELEASE -> {
                job?.cancel()
                if (active) job = scope.launch {
                    delay(lingerMs)
                    switch(false)
                }
            }
        }
    }

    /** Turns the state off even if this did not turn it on: the app may have died during a press. */
    @Synchronized
    fun reset() {
        job?.cancel()
        setActive(false)
        active = false
    }

    private fun CoroutineScope.switch(on: Boolean) = synchronized(this@AssistantHold) {
        // Under the lock: a key that came first has cancelled this and decided on its own.
        if (isActive && active != on && setActive(on)) active = on
    }
}
