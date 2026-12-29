package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.wheel.WheelKeyAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps Android Auto from opening the phone's assistant while the voice button is held, by telling the car that an
 * assistant is already in use. Android Auto looks from 600 ms into the press and again until the release, so the state
 * goes on before that and off only after the release. A short press never turns it on: it pauses Android Auto's music.
 */
internal class AssistantHold(
    private val scope: CoroutineScope,
    private val armMs: Long = 350,
    private val lingerMs: Long = 400,
    /** For a release that never arrives: Android Auto's music must not stay on hold. */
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

    private fun CoroutineScope.switch(on: Boolean) = synchronized(this@AssistantHold) {
        // Under the lock: a key that came first has cancelled this and decided on its own.
        if (isActive && active != on && setActive(on)) active = on
    }
}
