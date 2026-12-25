package dev.agentphone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale

interface Listener {
    companion object {
        /** On-phone speech if the user has it, or else the phone's own service. */
        fun make(context: Context, store: Store, events: Dictation.Events): Listener =
            if (store.ownDictation && SpeechPack.ready(context)) LocalDictation(context, events)
            else {
                Wake.Handover.take()?.microphone?.release() // The phone's service opens its own.
                Dictation(context, store, events)
            }
    }

    fun start()
    fun stop()

    /** The user says they are done talking, so don't wait for a silence. */
    fun finish()
}

/**
 * Turns speech into text. Phones ship with several speech services and the default one is not always
 * the one that works, so this goes through them until one does, and remembers it.
 */
class Dictation(private val context: Context, private val store: Store, private val events: Events) : Listener {
    interface Events {
        fun onListening()
        fun onWords(text: String)
        fun onLevel(level: Float)
        fun onDone(text: String)
        fun onFailed(message: String)
    }

    private class Attempt(val name: String, val key: String, val language: String?, val create: () -> SpeechRecognizer)

    private var recognizer: SpeechRecognizer? = null
    private var attempts = emptyList<Attempt>()
    private val failures = mutableListOf<String>()
    private var heard = Transcript()
    private var giveUpAt = 0L

    override fun start() {
        failures.clear()
        giveUpAt = SystemClock.elapsedRealtime() + PATIENCE
        attempts = findAttempts()
        if (attempts.isEmpty()) events.onFailed("This phone has no speech service. Type instead.") else tryNext()
    }

    override fun stop() {
        attempts = emptyList()
        recognizer?.destroy()
        recognizer = null
    }

    override fun finish() {
        giveUpAt = 0
        recognizer?.stopListening()
    }

    private fun findAttempts(): List<Attempt> {
        val installed = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo }
            .sortedBy { info -> PREFERRED.indexOf(info.packageName).let { if (it < 0) PREFERRED.size else it } }
        val found = mutableListOf<Attempt>()
        for (service in installed) {
            val name = service.applicationInfo.loadLabel(context.packageManager).toString()
            val component = ComponentName(service.packageName, service.name)
            found += Attempt(name, component.flattenToShortString(), null) { SpeechRecognizer.createSpeechRecognizer(context, component) }
        }
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            found += Attempt("Phone default", "default", null) { SpeechRecognizer.createSpeechRecognizer(context) }
        }
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            found += Attempt("On this phone", "device", null) { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            // Often only the US English pack is installed, whatever the phone's own English is.
            if (Locale.getDefault().language == "en" && Locale.getDefault().country != "US") {
                found += Attempt("On this phone, US English", "device-us", "en-US") { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            }
        }
        return found.sortedBy { if (it.key == store.speechService) 0 else 1 }
    }

    private fun tryNext() {
        val attempt = attempts.firstOrNull()
        if (attempt == null) {
            val detail = failures.joinToString("\n")
            store.speechProblem = detail
            events.onFailed("Speech recognition isn't working:\n$detail\nType instead for now.")
            return
        }
        attempts = attempts.drop(1)
        run(attempt)
    }

    private fun run(attempt: Attempt, reopened: Boolean = false) {
        val began = SystemClock.elapsedRealtime()
        recognizer?.destroy()
        heard = Transcript()
        val current = try {
            attempt.create()
        } catch (e: RuntimeException) {
            Log.w(TAG, "${attempt.name} could not start", e)
            failures += "${attempt.name}: could not start"
            tryNext()
            return
        }
        recognizer = current
        current.setRecognitionListener(object : RecognitionListener {
            private val live get() = recognizer === current

            override fun onReadyForSpeech(params: Bundle?) { if (live) events.onListening() }
            override fun onRmsChanged(level: Float) { if (live) events.onLevel(((level + 2) / 12).coerceIn(0f, 1f)) }
            override fun onPartialResults(results: Bundle) {
                if (live) best(results)?.let { heard.partial(it); events.onWords(heard.text) }
            }
            override fun onResults(results: Bundle) {
                if (!live) return
                // Some services send the words as partial results and then finish with nothing.
                val text = heard.finish(best(results))
                if (text.isBlank()) silence() else { worked(attempt); events.onDone(text) }
            }
            override fun onError(error: Int) {
                if (!live) return
                Log.i(TAG, "${attempt.name} (${attempt.key}) failed: $error")
                when {
                    heard.text.isNotBlank() -> { worked(attempt); events.onDone(heard.text) }
                    // Reopened too soon after the last try; it needs a little longer to let go.
                    reopened && error in setOf(SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT) &&
                        SystemClock.elapsedRealtime() < giveUpAt -> later(700) { run(attempt) }
                    error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> silence()
                    else -> {
                        failures += "${attempt.name}: ${explain(error)}"
                        if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                            try {
                                current.triggerModelDownload(request(attempt)) // Ready for next time.
                            } catch (e: RuntimeException) {
                                Log.i(TAG, "No language download: ${e.message}")
                            }
                        }
                        later { tryNext() }
                    }
                }
            }

            /**
             * The service heard nothing. They close the microphone after a couple of seconds, which is
             * too soon for someone still thinking, so open it again until they have had a fair chance.
             */
            private fun silence() {
                val now = SystemClock.elapsedRealtime()
                when {
                    now - began < 500 -> { // Gave up at once: broken, not quiet.
                        failures += "${attempt.name}: stopped listening straight away"
                        later { tryNext() }
                    }
                    now < giveUpAt -> later { run(attempt, reopened = true) }
                    else -> events.onFailed("I didn't catch that")
                }
            }

            // Services need a moment to let go of the microphone.
            private fun later(millis: Long = 300, next: () -> Unit) {
                Handler(Looper.getMainLooper()).postDelayed({ if (live) next() }, millis)
            }

            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (live) events.onLevel(0f) }
            override fun onEvent(type: Int, params: Bundle?) {}
        })
        current.startListening(request(attempt))
    }

    private fun worked(attempt: Attempt) {
        store.speechService = attempt.key
        store.speechProblem = ""
    }

    private fun request(attempt: Attempt) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, attempt.language ?: Locale.getDefault().toLanguageTag())
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        // Multi-step commands have pauses in them; don't cut the user off at the first one.
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)

    private fun best(results: Bundle) =
        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.ifBlank { null }

    private fun explain(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "no internet"
        SpeechRecognizer.ERROR_AUDIO -> "couldn't use the microphone"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "it has no microphone permission"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "doesn't know ${Locale.getDefault().displayName}"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "${Locale.getDefault().displayName} isn't downloaded"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "busy"
        else -> "error $error"
    }

    companion object {
        private const val TAG = "AgentPhone"
        private const val PATIENCE = 10_000L
        private val PREFERRED = listOf("com.google.android.googlequicksearchbox", "com.google.android.tts", "com.google.android.as")
    }
}

/** Reads text aloud, in the voice the user picked or else the most natural one on the phone. */
class Speaker(private val context: Context, private val store: Store, private val onReady: () -> Unit = {}) {
    private var ready = false
    private var waiting: String? = null
    private var waitingDone: () -> Unit = {}
    private val local = LocalVoice(context)
    private lateinit var tts: TextToSpeech

    init {
        // Phone makers often set their own robotic engine as the default.
        val google = "com.google.android.tts"
        val installed = context.packageManager.queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .any { it.serviceInfo.packageName == google }
        tts = TextToSpeech(context, { status -> Handler(Looper.getMainLooper()).post { started(status) } }, if (installed) google else null)
    }

    private fun started(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (!ready) return
        onReady()
        waiting?.let { say(it, waitingDone) }
        waiting = null
    }

    /** Voices for the phone's language, most natural first, the user's own accent before others. */
    fun voices(): List<Voice> {
        if (!ready) return emptyList()
        val here = Locale.getDefault()
        return tts.voices.orEmpty()
            .filter { it.locale.language == here.language && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features && !it.name.endsWith("-language") }
            .sortedWith(
                compareByDescending<Voice> { it.locale.country == here.country }
                    .thenByDescending { it.quality }
                    .thenByDescending { it.isNetworkConnectionRequired } // The online versions sound more human.
                    .thenBy { it.name },
            )
    }

    /** [done] runs once it has finished talking. */
    fun say(text: String, done: () -> Unit = {}) {
        val own = store.voice.removePrefix(OWN).toIntOrNull().takeIf { store.voice.startsWith(OWN) }
        if (SpeechPack.ready(context) && (own != null || store.voice.isEmpty())) {
            if (ready) tts.stop()
            local.say(text, own ?: 0, store.voiceSpeed, done)
            return
        }
        local.quiet()
        if (!ready) {
            waiting = text
            waitingDone = done
            return
        }
        val voices = voices()
        (voices.firstOrNull { it.name == store.voice } ?: voices.firstOrNull())?.let { tts.voice = it }
        tts.setSpeechRate(store.voiceSpeed)
        val id = "agent-${++said}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(finished: String?) { if (finished == id) Handler(Looper.getMainLooper()).postDelayed(done, 150) }
            @Deprecated("Deprecated in Java")
            override fun onError(failed: String?) = onDone(failed)
        })
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private var said = 0

    /** Stops talking. */
    fun quiet() {
        local.quiet()
        if (ready) tts.stop()
    }

    fun close() {
        local.quiet()
        tts.shutdown()
    }

    companion object {
        /** Marks a chosen voice as one of ours, e.g. "own:3". */
        const val OWN = "own:"
    }
}

/**
 * Puts together what was said. After a pause some services start again from nothing, so the words
 * before the pause have to be kept here or they are lost.
 */
class Transcript {
    private var kept = ""
    private var current = ""

    val text get() = join(kept, current)

    fun partial(words: String) {
        if (words.isBlank()) return
        if (startsOver(words)) kept = join(kept, current)
        current = words.trim()
    }

    /** The final version replaces the partial one it completes. */
    fun finish(words: String?): String {
        if (words != null) partial(words)
        // Some services do give the whole thing at the end.
        if (kept.isNotEmpty() && current.lowercase().startsWith(kept.lowercase())) kept = ""
        return text
    }

    private fun startsOver(words: String): Boolean {
        if (current.isEmpty()) return false
        val old = current.lowercase().split(" ")
        val new = words.trim().lowercase().split(" ")
        // Services do change their mind about a word or two, but not about most of the sentence.
        val same = old.zip(new).count { (a, b) -> a == b }
        return same == 0 && new.size < old.size
    }

    private fun join(a: String, b: String) = listOf(a, b).filter { it.isNotEmpty() }.joinToString(" ")
}
