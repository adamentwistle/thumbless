package dev.agentphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Listens for "Hey Thumbless". The sound is checked on the phone by a small model and thrown away; nothing
 * is recorded or sent. It lets go of the microphone whenever anything else wants it.
 */
class Wake(private val service: PhoneService, private val store: Store) {
    private val main = Handler(Looper.getMainLooper())
    private val power = service.getSystemService(PowerManager::class.java)
    private val audio = service.getSystemService(AudioManager::class.java)
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "thumbless:wake").apply { setReferenceCounted(false) }
    private var ear: Ear? = null
    private var othersRecording = false
    private var told = ""

    /** Our own dictation or voice is using the sound. */
    var paused = false
        set(value) { field = value; update() }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = update()
    }

    private val recordings = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            val ours = ear?.session
            othersRecording = configs.any { it.clientAudioSessionId != ours }
            // Our own recorder takes a moment to come and go, so look again once things have settled.
            main.removeCallbacks(settle)
            main.postDelayed(settle, 400)
        }
    }
    private val settle = Runnable {
        val ours = ear?.session
        othersRecording = audio.activeRecordingConfigurations.any { it.clientAudioSessionId != ours }
        update()
    }

    fun begin() {
        service.registerReceiver(
            changes,
            IntentFilter().apply {
                for (action in listOf(Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED)) addAction(action)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        audio.registerAudioRecordingCallback(recordings, main)
        update()
    }

    fun end() {
        service.unregisterReceiver(changes)
        audio.unregisterAudioRecordingCallback(recordings)
        main.removeCallbacksAndMessages(null)
        hush()
    }

    /** Starts or stops listening to match the settings and what the phone is doing. Main thread only. */
    fun update() {
        val screenOn = power.isInteractive
        val wanted = store.wakeOn && SpeechPack.wakeReady(service) && !paused && !othersRecording && !service.agent.busy &&
            service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            shouldListen(store.wakeWhen, screenOn, charging())
        val state = "wake ${if (wanted) "listening" else "off"}: screen=$screenOn paused=$paused others=$othersRecording busy=${service.agent.busy}"
        if (state != told) Log.i(TAG, state)
        told = state
        if (!wanted) return hush()
        // Android lets the processor sleep with the screen off, and then nothing would be heard.
        if (screenOn) awake.release() else @SuppressLint("WakelockTimeout") awake.acquire()
        if (ear == null) ear = Ear(SpeechPack.home(service)) { microphone, before -> main.post { heard(microphone, before) } }.also { it.start() }
    }

    private fun hush() {
        ear?.stop()
        ear = null
        awake.release()
    }

    private fun charging() = (service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("plugged", 0) ?: 0) != 0

    private fun heard(microphone: AudioRecord, before: FloatArray) {
        ear = null
        awake.acquire(20_000) // Long enough for the screen to come on.
        Log.i(TAG, "wake phrase heard")
        if (service.agent.busy || service.overlay.question != null) {
            microphone.release()
            return update()
        }
        // Left recording, so what is said straight after the wake phrase isn't lost.
        Handover.give(microphone, before)
        service.startActivity(
            Intent(service, MainActivity::class.java).setAction(MainActivity.ACTION_WAKE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** The microphone, on its way from the wake phrase to dictation. */
    object Handover {
        /** [before] is the last couple of seconds, because the phrase is only recognised once it is over. */
        class Held(val microphone: AudioRecord, val before: FloatArray)

        private var held: Held? = null
        private val main = Handler(Looper.getMainLooper())

        @Synchronized fun give(microphone: AudioRecord, before: FloatArray) {
            held?.microphone?.release()
            held = Held(microphone, before)
            main.postDelayed({ drop(microphone) }, 5000) // Nobody came for it.
        }

        @Synchronized fun take(): Held? = held.also { held = null }

        @Synchronized private fun drop(microphone: AudioRecord) {
            if (held?.microphone !== microphone) return
            microphone.release()
            held = null
        }
    }

    private class Ear(private val home: File, private val onHeard: (AudioRecord, FloatArray) -> Unit) {
        @Volatile private var running = true
        @Volatile var session = -1
            private set

        fun start() = Thread(::listen, "wake").start()
        fun stop() { running = false }

        @SuppressLint("MissingPermission") // Checked before starting.
        private fun listen() {
            val microphone = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, RATE * 2 * 6)
            session = microphone.audioSessionId
            var passedOn = false
            var spotter: KeywordSpotter? = null
            try {
                if (microphone.state != AudioRecord.STATE_INITIALIZED) return
                spotter = open()
                // Two at once: one hears everything, the other starts again after each silence. Each catches phrases the
                // other misses, which took detection across a desk from 79% to 95% in testing.
                val steady = spotter.createStream("")
                var fresh = spotter.createStream("")
                var quiet = 0
                var still = 0
                var floor = 30f
                microphone.startRecording()
                val chunk = ShortArray(RATE / 10)
                val gain = Gain()
                val recent = ArrayDeque<FloatArray>() // Two seconds, overwritten all the time.
                val rested = ArrayDeque<FloatArray>()
                while (running) {
                    val count = microphone.read(chunk, 0, chunk.size)
                    if (count <= 0) return
                    val peak = (0 until count).maxOf { kotlin.math.abs(chunk[it].toInt()) }
                    quiet = if (peak < 200) quiet + 1 else 0
                    // Someone across the room can be quieter than that, so resting takes silence by this microphone's own standard.
                    floor = minOf(peak.toFloat().coerceAtLeast(1f), floor * 1.01f + 0.1f)
                    still = if (peak < (floor * 2).coerceIn(60f, 200f)) still + 1 else 0
                    if (quiet == 10) {
                        fresh.release()
                        fresh = spotter.createStream("")
                    }
                    recent.addLast(FloatArray(count) { chunk[it] / 32768f })
                    if (recent.size > 20) recent.removeFirst()
                    val sound = gain.lift(chunk, count)
                    // Working through silence costs a quarter of a processor core for nothing. The last moment of it is
                    // kept, because a word starts more softly than it goes on.
                    if (still > 10) {
                        rested.addLast(sound)
                        if (rested.size > 5) rested.removeFirst()
                        continue
                    }
                    val sounds = rested + sound
                    rested.clear()
                    val heard = listOf(steady, fresh).map { stream ->
                        var found = false
                        for (one in sounds) stream.acceptWaveform(one, RATE)
                        while (spotter.isReady(stream)) {
                            spotter.decode(stream)
                            if (spotter.getResult(stream).keyword.isNotEmpty()) found = true
                        }
                        found
                    }
                    if (heard.none { it }) continue
                    if (!running) return
                    passedOn = true
                    onHeard(microphone, recent.flatMap { it.asList() }.toFloatArray())
                    return
                }
            } catch (e: RuntimeException) {
                Log.e(TAG, "Wake phrase listening failed", e)
            } finally {
                if (!passedOn) microphone.release()
                spotter?.release()
            }
        }

        private fun open(): KeywordSpotter {
            fun file(name: String) = File(home, "wake/$name-epoch-12-avg-2-chunk-16-left-64.int8.onnx").path
            val phrases = File(home, "wake/phrases.txt").apply { writeText(PHRASES) }
            return KeywordSpotter(
                null,
                KeywordSpotterConfig(
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(file("encoder"), file("decoder"), file("joiner")),
                        tokens = File(home, "wake/tokens.txt").path,
                        numThreads = 1,
                    ),
                    keywordsFile = phrases.path,
                    maxActivePaths = 8,
                    numTrailingBlanks = 1,
                ),
            )
        }
    }

    /** Lifts quiet speech to an even loudness without blowing up silence. */
    class Gain {
        private var peak = 0.05f

        fun lift(chunk: ShortArray, count: Int): FloatArray {
            var loudest = 0f
            for (i in 0 until count) loudest = maxOf(loudest, kotlin.math.abs(chunk[i] / 32768f))
            peak = maxOf(loudest, peak * 0.985f, 0.02f)
            val by = minOf(0.5f / peak, 12f)
            return FloatArray(count) { chunk[it] / 32768f * by }
        }
    }

    companion object {
        private const val TAG = "AgentPhone"
        private const val RATE = 16_000

        // The phrases in the pieces the model works in, with the ways "Thumbless" tends to be heard. Tested on
        // 5.4 hours of read speech with no false alarms; change the numbers only with a test like that.
        private val PHRASES = listOf("▁HE Y", "▁OKAY").flatMap { hey ->
            listOf("▁TH UM B LES S", "▁TH UM B ▁LE S S", "▁TH UM B LES").map { "$hey $it :1.5 #0.1 @WAKE" }
        }.joinToString("\n", postfix = "\n")

        enum class When(val title: String, val about: String) {
            SCREEN("Only while the screen is on", "Uses the least battery"),
            CHARGING("Also while it's charging", "Good for a phone on a desk stand"),
            ALWAYS("Always", "Uses noticeably more battery"),
        }

        fun shouldListen(setting: When, screenOn: Boolean, charging: Boolean) =
            screenOn || setting == When.ALWAYS || (setting == When.CHARGING && charging)

        /**
         * Takes the wake phrase off the front of what was said. Dictation spells it many ways: Thumbless, Thumbalus,
         * Dumblus, Tumblrus. So it goes by how close the word is, and leaves ordinary sentences alone.
         */
        fun trim(text: String): String {
            val words = Regex("\\S+").findAll(text).toList()
            fun plain(i: Int) = words.getOrNull(i)?.value.orEmpty().lowercase().filter { it in 'a'..'z' }
            val name = if (plain(0) in GREETINGS) 1 else 0
            val slack = if (name == 1) 5 else 2 // Without a "hey" in front it has to be a much better match.
            val used = when {
                isName(plain(name), slack) -> name + 1
                plain(name).endsWith("mb") && isName(plain(name) + plain(name + 1), slack) -> name + 2
                else -> 0
            }
            val from = if (used == 0) 0 else words.getOrNull(used)?.range?.first ?: return ""
            return text.substring(from).trim().replaceFirstChar(Char::uppercase)
        }

        private val GREETINGS = setOf("hey", "hay", "hi", "okay", "ok", "pay")

        private fun isName(word: String, slack: Int) = word.length in 6..11 && ("umb" in word || "omb" in word || "emb" in word || "ump" in word) && distance(word, "thumbless") <= slack

        private fun distance(a: String, b: String): Int {
            var row = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val next = IntArray(b.length + 1) { i + 1 }
                for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
                row = next
            }
            return row[b.length]
        }
    }
}
