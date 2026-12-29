package ca.phantomnomad.larderlists.domain

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import ca.phantomnomad.larderlists.data.AppSettings
import java.util.Locale

/**
 * Warnings while scanning, so you know without looking at the screen that a scan needs a second
 * look: the name came back in another language, or the barcode isn't known.
 *
 * - Spoken: says "French name" or "Not found" (in the phone's voice).
 * - Tones: two quick beeps for another language, a low buzz for not found.
 * Each also buzzes in its own pattern, so it's felt when the phone is on vibrate or silent.
 * Sounds follow the media volume, like the scanner beep.
 */
class ScanAlerts(context: Context) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var tones: ToneGenerator? = null

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

    private fun mode() = AppSettings.get(app).scanAlerts.value

    /** Sounds only when the ringer is on: on vibrate or silent, the buzz alone. */
    private fun soundAllowed() = audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL

    private fun speech(): TextToSpeech? {
        tts?.let { return it }
        val engine = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.language = Locale.getDefault()
            }
        }
        tts = engine
        return engine
    }

    /** Starts the voice early, so the first warning isn't late. */
    fun warmUp() {
        if (mode() == AppSettings.ScanAlerts.SPOKEN) speech()
    }

    /** The name came back in another language. [words] is what's said, like "French name". */
    fun wrongLanguage(words: String) {
        buzz(longArrayOf(0, 60, 80, 60))
        alert(words, ToneGenerator.TONE_PROP_BEEP2, 250)
    }

    /** It's going on a shopping list, but the household already has some. [words]: "Already have bacon, 2 in Freezer". */
    fun alreadyHave(words: String) {
        buzz(longArrayOf(0, 80, 80, 80, 80, 80))
        alert(words, ToneGenerator.TONE_PROP_PROMPT, 300, queue = true)
    }

    /** Using something up, but it isn't in any on-hand list. */
    fun notOnHand() {
        buzz(longArrayOf(0, 350))
        alert("Not on hand", ToneGenerator.TONE_PROP_NACK, 400)
    }

    /** The barcode isn't in the product database. */
    fun notFound() {
        buzz(longArrayOf(0, 350))
        alert("Not found", ToneGenerator.TONE_PROP_NACK, 400)
    }

    /** It couldn't be looked up (no connection). */
    fun lookupFailed() {
        buzz(longArrayOf(0, 350))
        alert("Couldn't look it up", ToneGenerator.TONE_PROP_NACK, 400)
    }

    /** [queue]: say it after anything already being said (like "French name"), instead of cutting it off. */
    private fun alert(words: String, tone: Int, toneMs: Int, queue: Boolean = false) {
        val mode = mode()
        if (mode == AppSettings.ScanAlerts.OFF || !soundAllowed()) return
        if (mode == AppSettings.ScanAlerts.SPOKEN) {
            val voice = speech()
            if (voice != null && ttsReady) {
                voice.speak(words, if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, "larder-scan")
                return
            }
            // The voice isn't ready (or the phone has none): beep instead, this time.
        }
        runCatching {
            val gen = tones ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tones = it }
            gen.startTone(tone, toneMs)
        }
    }

    private fun buzz(pattern: LongArray) {
        if (mode() == AppSettings.ScanAlerts.OFF) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        runCatching { v.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
        tones?.release()
        tones = null
    }
}
