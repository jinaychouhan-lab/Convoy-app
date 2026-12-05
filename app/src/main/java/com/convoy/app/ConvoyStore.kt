package com.convoy.app

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * The bridge between the phone app (web UI running in a WebView) and the car screens.
 * The web app publishes a small snapshot of the trip; the car sends commands back.
 */
object ConvoyStore {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private val eventListeners = LinkedHashSet<(String) -> Unit>()

    @Volatile var snapshot: JSONObject? = null
        private set

    /** Runs a line of JavaScript in the phone app. Null when the phone app isn't open. */
    @Volatile var webSink: ((String) -> Unit)? = null

    val connected: Boolean get() = webSink != null && snapshot != null

    fun publish(json: String) {
        val obj = try { JSONObject(json) } catch (e: Exception) { return }
        snapshot = obj
        main.post { listeners.toList().forEach { it() } }
    }

    fun clear() {
        snapshot = null
        main.post { listeners.toList().forEach { it() } }
    }

    fun event(text: String) {
        main.post { eventListeners.toList().forEach { it(text) } }
    }

    /** Sends a command to the web app. Returns false when the phone app isn't running. */
    fun command(cmd: JSONObject): Boolean {
        val sink = webSink ?: return false
        val js = "window.convoyCmd&&window.convoyCmd($cmd)"
        main.post { sink(js) }
        return true
    }

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
    fun listenEvents(l: (String) -> Unit) { eventListeners.add(l) }
    fun unlistenEvents(l: (String) -> Unit) { eventListeners.remove(l) }

    // ---- small helpers for the car screens ----
    fun people(): List<JSONObject> {
        val arr: JSONArray = snapshot?.optJSONArray("people") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun person(id: String): JSONObject? = people().firstOrNull { it.optString("id") == id }
}
