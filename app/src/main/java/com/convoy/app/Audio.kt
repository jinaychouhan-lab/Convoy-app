package com.convoy.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * All sound runs natively so it keeps working in the background and goes through the car:
 * spoken alerts (TTS), incoming walkie clips, and recording from the car screen.
 * Uses the "navigation guidance" audio channel, so music ducks while it plays.
 */
object Audio : TextToSpeech.OnInitListener {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val pendingSpeech = ArrayList<String>()
    private val clips = ArrayDeque<File>()
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var tones: ToneGenerator? = null

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        tts = TextToSpeech(app, this)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (!ttsReady) return
        tts?.setAudioAttributes(attrs)
        tts?.setLanguage(Locale("en", "IN"))
        val queued = pendingSpeech.toList()
        pendingSpeech.clear()
        queued.forEach { speak(it) }
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        main.post {
            if (!ttsReady) { pendingSpeech.add(text); return@post }
            tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "c" + System.nanoTime())
        }
    }

    // ---------- incoming walkie clips ----------
    fun playClip(mime: String, b64: String) {
        if (!::app.isInitialized) return
        val bytes = try { Base64.decode(b64, Base64.DEFAULT) } catch (e: Exception) { return }
        val ext = when {
            mime.contains("webm") -> "webm"
            mime.contains("ogg") -> "ogg"
            else -> "m4a"
        }
        val f = File(app.cacheDir, "clip_${System.nanoTime()}.$ext")
        try { f.writeBytes(bytes) } catch (e: Exception) { return }
        main.post {
            clips.addLast(f)
            if (player == null) playNext()
        }
    }

    private fun playNext() {
        val f = clips.removeFirstOrNull()
        if (f == null) { releaseFocus(); return }
        requestFocus()
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(attrs)
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener { mp -> mp.release(); f.delete(); player = null; playNext() }
            p.setOnErrorListener { mp, _, _ -> mp.release(); f.delete(); player = null; playNext(); true }
            p.prepare()
            p.start()
        } catch (e: Exception) {
            p.release(); f.delete(); player = null; playNext()
        }
    }

    private fun requestFocus() {
        if (focus != null) return
        val am = app.getSystemService(AudioManager::class.java) ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs).build()
        am.requestAudioFocus(req)
        focus = req
    }

    private fun releaseFocus() {
        val req = focus ?: return
        app.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req)
        focus = null
    }

    // ---------- recording from the car screen ----------
    private var recorder: MediaRecorder? = null
    private var recFile: File? = null
    private var recStart = 0L
    val recording: Boolean get() = recorder != null

    fun hasMic(): Boolean = ::app.isInitialized &&
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startRecording(): Boolean {
        if (!hasMic()) return false
        stopRecording(send = false)
        val f = File(app.cacheDir, "ptt.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(22050)
            r.setAudioEncodingBitRate(32000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            return false
        }
        recorder = r
        recFile = f
        recStart = SystemClock.elapsedRealtime()
        beep(true)
        return true
    }

    /** Stops recording. When [send] is true the clip goes to the convoy. Returns true if sent. */
    fun stopRecording(send: Boolean): Boolean {
        val r = recorder ?: return false
        recorder = null
        val secs = (SystemClock.elapsedRealtime() - recStart) / 1000.0
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        r.release()
        val f = recFile ?: return false
        recFile = null
        beep(false)
        if (!ok || !send || secs < 0.5) { f.delete(); return false }
        val b64 = try { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) } catch (e: Exception) { null }
        f.delete()
        if (b64 == null) return false
        val cmd = JSONObject()
            .put("t", "voice")
            .put("mime", "audio/mp4")
            .put("data", b64)
            .put("dur", secs)
        return ConvoyStore.command(cmd)
    }

    private fun beep(start: Boolean) {
        try {
            if (tones == null) tones = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            tones?.startTone(if (start) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_ACK, 140)
        } catch (e: Exception) { /* no beep, no problem */ }
    }
}
