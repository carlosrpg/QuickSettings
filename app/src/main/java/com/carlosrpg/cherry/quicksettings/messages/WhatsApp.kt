package com.carlosrpg.cherry.quicksettings.messages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * WhatsApp Automotive, the app that keeps WhatsApp Web open in the car and locks each account to its owner's phone.
 * It answers only apps signed with its own key, and knows nothing of an account whose phone is not connected, so
 * nothing here has to check who is in the car.
 */
object WhatsApp {
    const val PACKAGE = "com.carlosrpg.whatsappauto"
    private const val AUTHORITY = "$PACKAGE.assistant"
    private const val TAG = "QsWhatsApp"

    fun installed(context: Context) = context.packageManager.resolveContentProvider(AUTHORITY, 0) != null

    /** The sound of voice message [id] in [chat], fetched into a file to play; null when it could not be had. */
    suspend fun voiceFile(context: Context, chat: String?, id: String): java.io.File? {
        val answer = call(context, "voice", JSONObject().put("chat", chat).put("message", id))
        val audio = answer.optString("audio").takeIf { answer.optBoolean("ok") && it.isNotEmpty() }
            ?: return null.also { android.util.Log.w(TAG, "voice message not fetched: ${answer.optString("error")}") }
        return withContext(Dispatchers.IO) {
            java.io.File(context.cacheDir, "voice-message").apply { writeBytes(android.util.Base64.decode(audio, android.util.Base64.DEFAULT)) }
        }
    }

    /** Android 11 gives an app off screen the microphone only through a service that an app with a window showing started: this one. */
    fun holdMicrophone(context: Context) {
        runCatching { context.startForegroundService(Intent().setClassName(PACKAGE, "$PACKAGE.CallService")) }.onFailure { Log.w(TAG, "call service not started", it) }
    }

    /** Its screen, asking for the microphone. */
    fun askMicrophone(context: Context) {
        runCatching { context.startActivity(Intent().setClassName(PACKAGE, "$PACKAGE.MainActivity").putExtra("microphone", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "not opened", it) }
    }

    /** One of its methods (status, chats, messages, find, send, read, voice, call; see its AssistantProvider). {ok, error} at the least. */
    suspend fun call(context: Context, method: String, args: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        try {
            val answer = context.contentResolver.call(Uri.parse("content://$AUTHORITY"), method, args.toString(), null)?.getString("json")
            if (answer != null) JSONObject(answer) else failed("not_installed")
        } catch (e: IllegalArgumentException) {
            failed("not_installed")
        } catch (e: SecurityException) {
            failed("signed_with_another_key")
        } catch (e: Exception) {
            Log.w(TAG, "$method failed", e)
            failed("no_answer")
        }
    }

    private fun failed(why: String) = JSONObject().put("ok", false).put("error", why)
}
