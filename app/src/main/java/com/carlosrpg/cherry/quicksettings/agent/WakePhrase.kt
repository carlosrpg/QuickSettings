package com.carlosrpg.cherry.quicksettings.agent

import java.text.Normalizer

/** Lower case, no accents, no punctuation, single spaces: how speech text is compared. */
internal fun plain(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/**
 * Switching a safety function off takes a second, spoken yes: `confirm` is honoured only for the action the
 * car asked to confirm, and only in answer to the driver's very next words. The model cannot confirm on its own.
 */
class ConfirmGate {
    private var pending: String? = null
    private var askedAt = -1
    private var utterance = 0

    /** The driver spoke. */
    fun onUtterance() { utterance++ }

    /** The car answered NEEDS_CONFIRM for [action]. */
    fun asked(action: String) {
        pending = action
        askedAt = utterance
    }

    /** Whether [action] may go out with confirm = true now; a yes is used up by it. */
    fun confirmed(action: String): Boolean {
        val ok = pending == action && utterance == askedAt + 1
        pending = null
        return ok
    }
}
