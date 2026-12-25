package dev.agentphone

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** Speech models that run on the phone itself: fetched once, then used with no internet and no Google. */
object SpeechPack {
    private const val TAG = "AgentPhone"
    private const val BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
    const val SIZE = "610 MB"

    private class Part(val folder: String, val path: String, val sha256: String)

    private val PARTS = listOf(
        Part("hear", "asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2", "a9f4d77966a4e739464084347424dbaf284f905534cf9864b76bdeb684de4bcc"),
        Part("speak", "tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"),
        Part("notice", "asr-models/silero_vad.onnx", "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
    )

    private val WAKE = Part("wake", "kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2", "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a")
    const val WAKE_SIZE = "18 MB"

    private val worker = Executors.newSingleThreadExecutor()

    /** What is happening now, or null when nothing is. */
    @Volatile var progress: String? = null
        private set
    @Volatile var problem: String? = null
        private set
    @Volatile private var cancelled = false

    fun home(context: Context) = File(context.noBackupFilesDir, "speech")

    /** Each folder only appears under its final name once it is complete. */
    fun ready(context: Context) = PARTS.all { File(home(context), it.folder).isDirectory }

    fun wakeReady(context: Context) = File(home(context), WAKE.folder).isDirectory

    /** The wake phrase stays: it is separate, small, and has its own switch. */
    fun remove(context: Context) {
        cancelled = true
        worker.execute { PARTS.forEach { File(home(context), it.folder).deleteRecursively() } }
    }

    fun fetch(context: Context, wifiOnly: Boolean, done: () -> Unit) = fetch(context, PARTS, wifiOnly, done)

    fun fetchWake(context: Context, done: () -> Unit) = fetch(context, listOf(WAKE), wifiOnly = false, done)

    private fun fetch(context: Context, parts: List<Part>, wifiOnly: Boolean, done: () -> Unit) {
        if (progress != null) return
        val app = context.applicationContext
        problem = null
        cancelled = false
        progress = "Starting"
        worker.execute {
            try {
                for ((index, part) in parts.withIndex()) {
                    if (!File(home(app), part.folder).isDirectory) install(app, part, if (parts.size == 1) "it" else "${index + 1} of ${parts.size}", wifiOnly)
                }
                progress = null
                Handler(Looper.getMainLooper()).post(done)
            } catch (e: Exception) {
                Log.w(TAG, "Speech download failed", e)
                if (!cancelled) problem = e.message ?: "The download failed"
                progress = null
            }
        }
    }

    private fun install(context: Context, part: Part, step: String, wifiOnly: Boolean) {
        val file = download(context, part, step, wifiOnly)
        try {
            progress = "Checking $step"
            if (sha256(file) != part.sha256) throw IOException("A download arrived damaged. Try again.")
            progress = "Unpacking $step"
            val temporary = File(home(context), "${part.folder}.new").apply { deleteRecursively(); mkdirs() }
            if (part.path.endsWith(".tar.bz2")) unpack(file, temporary) else file.copyTo(File(temporary, "model.onnx"))
            if (!temporary.renameTo(File(home(context), part.folder))) throw IOException("Could not save the files.")
        } finally {
            file.delete()
        }
    }

    /** Android's own downloader, so it carries on if the app closes and picks up after a lost connection. */
    private fun download(context: Context, part: Part, step: String, wifiOnly: Boolean): File {
        val manager = context.getSystemService(DownloadManager::class.java)
        val target = File(context.getExternalFilesDir(null) ?: throw IOException("No storage available."), part.path.substringAfterLast('/'))
        target.delete()
        val id = manager.enqueue(
            DownloadManager.Request(Uri.parse("$BASE/${part.path}"))
                .setTitle("Thumbless speech, $step")
                .setAllowedOverMetered(!wifiOnly)
                .setDestinationUri(Uri.fromFile(target)),
        )
        while (true) {
            if (cancelled) {
                manager.remove(id)
                throw IOException("Cancelled")
            }
            manager.query(DownloadManager.Query().setFilterById(id)).use { row ->
                if (!row.moveToFirst()) throw IOException("The download was cancelled.")
                fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
                val total = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                when (number(DownloadManager.COLUMN_STATUS).toInt()) {
                    DownloadManager.STATUS_SUCCESSFUL -> return target
                    DownloadManager.STATUS_FAILED ->
                        throw IOException("The download failed (code ${number(DownloadManager.COLUMN_REASON)}).")
                    DownloadManager.STATUS_PAUSED -> progress = "Waiting for " + if (wifiOnly) "Wi-Fi" else "a connection"
                    else -> if (total > 0) {
                        progress = "Downloading $step, ${100 * number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR) / total}%"
                    }
                }
            }
            Thread.sleep(700)
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Flattens the archive: every file these models need sits directly in its one top folder. */
    private fun unpack(archive: File, into: File) {
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16), true)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (cancelled) throw IOException("Cancelled")
                val parts = entry.name.removePrefix("./").split('/')
                // Skips test recordings, and anything with a path that could escape the folder.
                if (entry.isDirectory || parts.size != 2 || parts.last() in setOf("", "..")) continue
                File(into, parts.last()).outputStream().use { tar.copyTo(it, 1 shl 16) }
            }
        }
    }
}

/** Keeps a big model in memory between uses, and lets it go after a couple of idle minutes. */
private class Held<T : Any>(private val load: () -> T, private val release: (T) -> Unit) {
    private val thread = Executors.newSingleThreadScheduledExecutor()
    private var value: T? = null
    private var drop: ScheduledFuture<*>? = null

    fun use(work: (T) -> Unit) = thread.execute {
        drop?.cancel(false)
        try {
            work(value ?: load().also { value = it })
        } catch (e: RuntimeException) {
            Log.e("AgentPhone", "Speech model failed", e)
        }
        drop = thread.schedule({ value?.let(release); value = null }, 2, TimeUnit.MINUTES)
    }
}

private object Models {
    private const val THREADS = 4
    lateinit var home: File

    val hearing = Held({
        fun file(name: String) = File(home, "hear/$name").path
        OfflineRecognizer(
            null,
            OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(file("encoder.int8.onnx"), file("decoder.int8.onnx"), file("joiner.int8.onnx")),
                    tokens = file("tokens.txt"),
                    modelType = "nemo_transducer",
                    numThreads = THREADS,
                ),
            ),
        )
    }, OfflineRecognizer::release)

    val speaking = Held({
        fun file(name: String) = File(home, "speak/$name").path
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        file("duration_predictor.int8.onnx"), file("text_encoder.int8.onnx"), file("vector_estimator.int8.onnx"),
                        file("vocoder.int8.onnx"), file("tts.json"), file("unicode_indexer.bin"), file("voice.bin"),
                    ),
                    numThreads = THREADS,
                ),
            ),
        )
    }, OfflineTts::release)
}

/** Speech to text on the phone. Decides for itself when the user has finished, so pauses are fine. */
class LocalDictation(private val context: Context, private val events: Dictation.Events) : Listener {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    /** Live text is skipped while the last lot is still being worked out, so it can't delay the final answer. */
    @Volatile private var reading = false

    @SuppressLint("MissingPermission") // The caller has just checked it.
    override fun start() {
        Models.home = SpeechPack.home(context)
        running = true
        // Loads while the user starts talking; nothing said meanwhile is lost, because recording has begun.
        Models.hearing.use {}
        Thread({ listen() }, "dictation").start()
    }

    override fun stop() {
        running = false
    }

    @Volatile private var finished = false

    override fun finish() {
        finished = true
    }

    private fun tell(work: Dictation.Events.() -> Unit) = main.post { if (running) events.work() }

    @SuppressLint("MissingPermission")
    private fun listen() {
        // Six seconds, so nothing is lost if the phone is too busy to keep up for a moment.
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE * 2 * 6)
        // After the wake phrase the microphone is already running, with the start of the command in it.
        val handed = Wake.Handover.take()
        val microphone = handed?.microphone
            ?: AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        val vad = Vad(null, VadModelConfig(SileroVadModelConfig(File(Models.home, "notice/model.onnx").path, threshold = 0.45f, minSilenceDuration = 0.25f), sampleRate = RATE))
        try {
            if (microphone.state != AudioRecord.STATE_INITIALIZED) {
                tell { onFailed("Another app is using the microphone") }
                return
            }
            if (microphone.recordingState != AudioRecord.RECORDSTATE_RECORDING) microphone.startRecording()
            Log.i("AgentPhone", "dictation microphone open")
            tell { onListening() }
            hear(microphone, vad, handed?.before)
            Log.i("AgentPhone", "dictation microphone closed")
        } finally {
            microphone.release()
            vad.release()
        }
    }

    private fun hear(microphone: AudioRecord, vad: Vad, before: FloatArray?) {
        val began = SystemClock.elapsedRealtime()
        val chunk = ShortArray(WINDOW)
        val sound = Samples()
        before?.let(sound::add)
        // Up to here it is only the wake phrase, which doesn't count as having said something.
        val command = if (before == null) 0 else before.size + TAIL
        var speechEnds = -1 // Position in samples of the last speech heard.
        var shownAt = 0
        while (running) {
            val count = microphone.read(chunk, 0, chunk.size)
            if (count <= 0) {
                tell { onFailed("The microphone stopped working") }
                return
            }
            val samples = FloatArray(count) { chunk[it] / 32768f }
            val loudness = sqrt(samples.sumOf { (it * it).toDouble() } / count).toFloat()
            tell { onLevel((loudness * 9).coerceAtMost(1f)) }
            sound.add(samples)
            vad.acceptWaveform(samples)
            // Joining halfway through a sentence, the detector can take a second or more to realise that it is speech,
            // so loudness counts too. The first moment is only the end of the wake phrase.
            val speaking = vad.isSpeechDetected() || (before != null && sound.size < before.size + RATE * 5 && loudness > 0.02f)
            if (speaking && sound.size >= command) speechEnds = sound.size
            while (!vad.empty()) vad.pop()

            if (speechEnds < 0) {
                if (finished || SystemClock.elapsedRealtime() - began > PATIENCE) {
                    tell { onFailed("I didn't catch that") }
                    return
                }
                // Keep just enough from before the first word that its start isn't clipped.
                if (sound.size > command) sound.keepLast(RATE)
                continue
            }
            val quiet = sound.size - speechEnds
            if (finished || quiet > PAUSE || sound.size > LONGEST) {
                finish(sound.copy())
                return
            }
            if (!reading && sound.size - shownAt > RATE * 7 / 10 && quiet < RATE / 2) {
                reading = true
                shownAt = sound.size
                val soFar = sound.copy()
                Models.hearing.use {
                    try {
                        val text = if (running) it.read(soFar) else ""
                        if (text.isNotEmpty()) tell { onWords(text) }
                    } finally {
                        reading = false
                    }
                }
            }
        }
    }

    private fun finish(sound: FloatArray) {
        microphoneClosed()
        Models.hearing.use { model ->
            val began = SystemClock.elapsedRealtime()
            val text = model.read(sound)
            Log.i("AgentPhone", "local dictation: ${sound.size / RATE}s of speech in ${SystemClock.elapsedRealtime() - began}ms")
            tell { if (text.isEmpty()) onFailed("I didn't catch that") else onDone(text) }
        }
    }

    private fun microphoneClosed() = tell { onLevel(0f) }

    private fun OfflineRecognizer.read(sound: FloatArray): String {
        val stream = createStream()
        try {
            stream.acceptWaveform(sound, RATE)
            decode(stream)
            return getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private class Samples {
        private var data = FloatArray(RATE * 10)
        var size = 0
            private set

        fun add(more: FloatArray) {
            if (size + more.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + more.size))
            more.copyInto(data, size)
            size += more.size
        }

        fun keepLast(count: Int) {
            if (size <= count * 2) return
            data.copyInto(data, 0, size - count, size)
            size = count
        }

        fun copy() = data.copyOf(size)
    }

    private companion object {
        const val RATE = 16_000
        const val WINDOW = 512
        const val PATIENCE = 10_000L
        const val PAUSE = RATE * 17 / 10
        const val TAIL = RATE * 7 / 10
        const val LONGEST = RATE * 60
    }
}

/** Text to speech on the phone. */
class LocalVoice(private val context: Context) {
    @Volatile private var turn = 0
    private var track: AudioTrack? = null
    private var written = 0

    /** [done] runs once the last word has been heard, not merely worked out. Not called if something newer is said. */
    fun say(text: String, voice: Int, speed: Float, done: () -> Unit = {}) {
        Models.home = SpeechPack.home(context)
        val mine = ++turn
        quiet()
        Models.speaking.use { tts ->
            if (mine != turn) return@use
            // Start on the first sentence while the rest is still being worked out.
            for (sentence in sentences(text)) {
                if (mine != turn) return@use
                val began = SystemClock.elapsedRealtime()
                val audio = tts.generateWithConfig(sentence, GenerationConfig(sid = voice, speed = speed, numSteps = 8))
                Log.i("AgentPhone", "local voice: ${audio.samples.size / audio.sampleRate}s of audio in ${SystemClock.elapsedRealtime() - began}ms")
                if (mine != turn) return@use
                play(audio.samples, audio.sampleRate, mine)
            }
            val left = synchronized(this) { track?.let { (written - it.playbackHeadPosition).coerceAtLeast(0) * 1000L / it.sampleRate } ?: 0L }
            Handler(Looper.getMainLooper()).postDelayed({ if (mine == turn) done() }, left + 150)
        }
    }

    fun quiet() {
        synchronized(this) {
            track?.let { it.pause(); it.flush(); it.release() }
            track = null
            written = 0
        }
    }

    private fun play(samples: FloatArray, rate: Int, mine: Int) {
        val output = synchronized(this) {
            if (mine != turn) return
            track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(rate * 4 * 30) // Room for half a minute, so writing never waits on playing.
                .build().also { it.play(); track = it }
        }
        try {
            output.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            synchronized(this) { written += samples.size }
        } catch (e: IllegalStateException) {
            Log.i("AgentPhone", "Speech was cut short") // Something newer to say, or the user moved on.
        }
    }

    companion object {
        /** Very short pieces sound clipped on their own, so they are joined to the next one. */
        fun sentences(text: String): List<String> {
            val out = mutableListOf<String>()
            for (piece in text.trim().split(Regex("(?<=[.!?:])\\s+|\\n+")).filter { it.isNotBlank() }) {
                if (out.isNotEmpty() && out.last().length < 25) out[out.lastIndex] = out.last() + " " + piece else out += piece
            }
            return out
        }
    }
}
