package com.carlosrpg.cherry.quicksettings.messages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.carlosrpg.cherry.quicksettings.media.EventRing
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
    private val TRACED = setOf("find", "send", "call")

    /** Calls, messages and searches of the assistant, and whatever failed, for the debug screen: names, never a message or a whole number. */
    val events = EventRing(30)

    fun version(context: Context): String = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0).versionName }.getOrNull() ?: "not installed"

    /** What [method] came to, in one line; null when there is nothing to learn from it. */
    fun trace(method: String, args: JSONObject, answer: JSONObject): String? {
        val ok = answer.optBoolean("ok")
        if (ok && method !in TRACED) return null
        fun names(key: String) = answer.optJSONArray(key)?.let { list -> " $key ${list.length()}${(0 until list.length()).map { hideNumber(list.getJSONObject(it).optString("name")) }}" }.orEmpty()
        val said = args.optString("to").let { if (it.isEmpty()) "" else " \"${hideNumber(it)}\"" }
        val offered = answer.optJSONArray("names")?.let { " offered ${it.length()} names" }.orEmpty()
        val rest = listOf("error", "blocked", "looked", "pages").filter(answer::has).joinToString("") { " $it: ${answer.get(it)}" }
        return "$method$said -> ${if (ok) "ok" else "failed"}${names("found")}$offered$rest"
    }

    /** All but the last four digits of a phone number. */
    private fun hideNumber(s: String) = s.replace(Regex("\\d(?=(?:\\D*\\d){4})"), "*")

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

    /** One of its methods (status, chats, contacts, messages, find, send, read, voice, call; see its AssistantProvider). {ok, error} at the least. */
    suspend fun call(context: Context, method: String, args: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val answer = try {
            val answer = context.contentResolver.call(Uri.parse("content://$AUTHORITY"), method, args.toString(), null)?.getString("json")
            if (answer != null) JSONObject(answer) else failed("not_installed")
        } catch (e: IllegalArgumentException) {
            failed("not_installed")
        } catch (e: SecurityException) {
            failed("signed_with_another_key")
        } catch (e: Exception) {
            Log.w(TAG, "$method failed", e)
            failed("no_answer").put("pages", e.toString())
        }
        trace(method, args, answer)?.let(events::add)
        answer.apply { remove("looked"); remove("pages") } // for the log, not for the model
    }

    private fun failed(why: String) = JSONObject().put("ok", false).put("error", why)
}
