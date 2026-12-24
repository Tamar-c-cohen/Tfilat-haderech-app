package com.tefilathaderech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Speaks a Hebrew sentence through text-to-speech, ducking other audio
 * (Waze, music) while it talks. Prefers Google's engine when installed,
 * because some phone makers' built-in engines have no Hebrew voice.
 *
 * [onReady] is called on the main thread once the engine has started (true = Hebrew works).
 * [onDone] is always called on the main thread after speaking, also when speaking failed.
 */
class Speaker(
    ctx: Context,
    private val onReady: ((Boolean) -> Unit)? = null,
    private val onDone: (() -> Unit)? = null
) : TextToSpeech.OnInitListener {

    companion object {
        private const val GOOGLE_TTS = "com.google.android.tts"
    }

    private val appCtx = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()

    private var ready = false
    private var failed = false
    private var pending: String? = null
    private var finished = true

    /** True once the engine is up and a Hebrew voice is available. */
    var hebrewAvailable = false
        private set

    private val tts: TextToSpeech = if (isInstalled(GOOGLE_TTS)) {
        TextToSpeech(appCtx, this, GOOGLE_TTS)
    } else {
        TextToSpeech(appCtx, this)
    }

    private fun isInstalled(pkg: String): Boolean = try {
        appCtx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: Exception) {
        false
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            main.post { onReady?.invoke(false) }
            if (pending != null) { pending = null; finish() }
            return
        }
        val r = tts.setLanguage(Locale.forLanguageTag("he-IL"))
        hebrewAvailable = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setAudioAttributes(attrs)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish()
            override fun onError(utteranceId: String?, errorCode: Int) = finish()
        })
        ready = true
        val ok = hebrewAvailable
        main.post { onReady?.invoke(ok) }
        pending?.let { pending = null; speak(it) }
    }

    fun speak(text: String) {
        finished = false
        if (failed) { finish(); return }
        if (!ready) { pending = text; return }
        if (!hebrewAvailable) { finish(); return }
        audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tefilat_haderech")
    }

    private fun finish() {
        main.post {
            if (finished) return@post
            finished = true
            try { audio.abandonAudioFocusRequest(focus) } catch (_: Exception) {}
            onDone?.invoke()
        }
    }

    fun shutdown() {
        try { tts.stop(); tts.shutdown() } catch (_: Exception) {}
        try { audio.abandonAudioFocusRequest(focus) } catch (_: Exception) {}
    }
}
