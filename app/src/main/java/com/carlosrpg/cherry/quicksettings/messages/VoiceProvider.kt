package com.carlosrpg.cherry.quicksettings.messages

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.carlosrpg.cherry.quicksettings.agent.Assistant
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.settings.CarApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Speech to text for WhatsApp Automotive and CarDeck: `call("dictate")` listens for one sentence and returns {ok, text}. The
 * assistant holds the microphone on this car, so another app that opened it would hear nothing. `call("stop")` ends that
 * listening, and the waiting call returns with no text; {ok} says whether there was one. Only for apps signed with this
 * app's key.
 *
 * Also the size the patched Waze and Maps draw themselves at: `call("ui_dpi")` returns {dpi}, the calling app's.
 */
class VoiceProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method == "ui_dpi") return Bundle().apply {
            CarApp.entries.firstOrNull { it.asksDpi && it.packageName == callingPackage }?.let { putInt("dpi", context!!.app.settings.config.value.dpiOf(it)) }
        }
        if (context!!.packageManager.checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("only for apps signed with the same key")
        }
        if (method == "stop") return Bundle().apply {
            putBoolean("ok", runBlocking { withContext(Dispatchers.Main) { Assistant.instance?.stopDictating() == true } })
        }
        val assistant = Assistant.instance?.takeIf { method == "dictate" && it.canListen() } ?: return Bundle().apply { putBoolean("ok", false) }
        // A binder thread: the assistant lives on the main one.
        val text = runBlocking { withContext(Dispatchers.Main) { assistant.dictate() } }
        return Bundle().apply { putBoolean("ok", true); putString("text", text) }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
