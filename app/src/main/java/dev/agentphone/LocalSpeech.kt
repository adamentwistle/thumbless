package dev.agentphone

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** Speech models that run on the phone itself: fetched once, then used with no internet and no Google. */
object SpeechPack {
    private const val TAG = "AgentPhone"
    /** Our own copies, because the originals can be replaced without warning and then fail their checksums. */
    private const val BASE = "https://github.com/adamentwistle/thumbless/releases/download/speech-1"
    const val SIZE = "610 MB"

    internal class Part(val folder: String, val file: String, val sha256: String)

    private val PARTS = listOf(
        Part("hear", "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2", "32138e576b4f074155bb3c51f3a7c242c741948b5fce2c6e670cfbf43ccd4775"),
        Part("speak", "sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"),
        Part("notice", "silero_vad.onnx", "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
    )

    private val WAKE = Part("wake", "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2", "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a")
    const val WAKE_SIZE = "18 MB"

    /** The two downloads run side by side, so the small one never waits for the big one. */
    val speech = Job(PARTS)
    val wake = Job(listOf(WAKE))

    fun home(context: Context) = File(context.noBackupFilesDir, "speech")

    /** Each folder only appears under its final name once it is complete. */
    fun ready(context: Context) = PARTS.all { File(home(context), it.folder).isDirectory }

    fun wakeReady(context: Context) = File(home(context), WAKE.folder).isDirectory

    class Job internal constructor(private val parts: List<Part>) {
        private val worker = Executors.newSingleThreadExecutor()

        /** What is happening now, or null when nothing is. */
        @Volatile var progress: String? = null
            private set
        @Volatile var problem: String? = null
            private set

        /** Can be changed while it waits. */
        @Volatile var wifiOnly = false
        @Volatile private var cancelled = false
        @Volatile private var call: Call? = null

        fun remove(context: Context) {
            cancelled = true
            call?.cancel()
            worker.execute {
                for (part in parts) {
                    File(home(context), part.folder).deleteRecursively()
                    partial(context, part).delete()
                }
            }
        }

        fun fetch(context: Context, wifiOnly: Boolean, done: () -> Unit) {
            this.wifiOnly = wifiOnly
            if (progress != null) return
            val app = context.applicationContext
            problem = null
            cancelled = false
            progress = "Starting"
            worker.execute {
                try {
                    dropOldDownloads(app)
                    for ((index, part) in parts.withIndex()) {
                        if (!File(home(app), part.folder).isDirectory) install(app, part, if (parts.size == 1) "it" else "${index + 1} of ${parts.size}")
                    }
                    progress = null
                    Handler(Looper.getMainLooper()).post(done)
                } catch (e: Exception) {
                    Log.w(TAG, "Speech download failed", e)
                    if (!cancelled) problem = e.message ?: "The download failed."
                    progress = null
                }
            }
        }

        private fun install(context: Context, part: Part, step: String) {
            val file = download(context, part, step)
            try {
                progress = "Checking $step"
                if (sha256(file) != part.sha256) throw IOException("A download arrived damaged.")
                progress = "Unpacking $step"
                val temporary = File(home(context), "${part.folder}.new").apply { deleteRecursively(); mkdirs() }
                if (part.file.endsWith(".tar.bz2")) unpack(file, temporary) { cancelled } else file.copyTo(File(temporary, "model.onnx"))
                if (!temporary.renameTo(File(home(context), part.folder))) throw IOException("Could not save the files.")
            } finally {
                file.delete()
            }
        }

        /**
         * Not Android's own downloader: that counts Wi-Fi as mobile data whenever a VPN such as Tailscale says it is
         * metered, and then waits for ever. What has arrived is kept, so a lost connection carries on where it stopped.
         */
        private fun download(context: Context, part: Part, step: String): File {
            val file = partial(context, part)
            val lock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "thumbless:download")
            while (true) {
                if (cancelled) throw IOException("Cancelled")
                if (wifiOnly && !onWifi(context)) {
                    progress = "Waiting for Wi-Fi"
                } else {
                    lock.acquire(60 * 60 * 1000L)
                    try {
                        if (receive(context, part, file, step)) return file
                    } catch (e: IOException) {
                        if (cancelled) throw e
                        Log.i(TAG, "Download interrupted, trying again: $e")
                        progress = "Waiting for a connection"
                    } finally {
                        if (lock.isHeld) lock.release()
                    }
                }
                Thread.sleep(2000)
            }
        }

        /** True once the whole file is here. An IOException is worth another try; anything else is not. */
        private fun receive(context: Context, part: Part, file: File, step: String): Boolean {
            val had = file.length()
            val request = Request.Builder().url("$BASE/${part.file}")
            if (had > 0) request.header("Range", "bytes=$had-")
            val call = client.newCall(request.build()).also { call = it }
            call.execute().use { response ->
                if (response.code == 416) return true // Nothing left to send. The checksum decides whether it is right.
                if (response.code == 429 || response.code >= 500) throw IOException("HTTP ${response.code}")
                check(response.isSuccessful) { "The download failed (code ${response.code})." }
                val resumed = response.code == 206
                var have = if (resumed) had else 0L
                val body = response.body ?: throw IOException("Empty answer")
                val total = have + body.contentLength()
                check(file.parentFile!!.usableSpace > total - have + SPARE) { "Not enough space on this phone." }
                var checked = SystemClock.elapsedRealtime()
                FileOutputStream(file, resumed).use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) return true
                        out.write(buffer, 0, count)
                        have += count
                        progress = "Downloading $step, ${100 * have / total.coerceAtLeast(1)}%"
                        if (cancelled) throw IOException("Cancelled")
                        val now = SystemClock.elapsedRealtime()
                        if (now - checked > 1000) {
                            checked = now
                            if (wifiOnly && !onWifi(context)) return false
                        }
                    }
                }
            }
        }
    }

    private const val SPARE = 50_000_000L

    private val client by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }

    private fun partial(context: Context, part: Part) = File(home(context).apply { mkdirs() }, part.file + ".part")

    /** Looks past a VPN at what is carrying it. */
    private fun onWifi(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val now = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        fun NetworkCapabilities.wifi() = hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (now.wifi()) return true
        if (!now.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || now.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false
        @Suppress("DEPRECATION") // The replacement only reports changes; this needs the answer now.
        return manager.allNetworks.any { manager.getNetworkCapabilities(it)?.wifi() == true }
    }

    /** Up to 0.9 these were handed to Android, which may still be holding one that never started. */
    private fun dropOldDownloads(context: Context) {
        val manager = context.getSystemService(DownloadManager::class.java)
        manager.query(DownloadManager.Query())?.use { row ->
            while (row.moveToNext()) manager.remove(row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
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
    private fun unpack(archive: File, into: File, cancelled: () -> Boolean) {
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16), true)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (cancelled()) throw IOException("Cancelled")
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

/** How long a silence means the user has finished, going by what they have said so far. */
object Pause {
    /** Milliseconds. Also used while it isn't known yet what was said. */
    const val LONGEST = 1700
    private const val TRAILING = 2200

    private val unfinished = ("a an and are as at because but by for from he her his i if in into is it's its like my of on or our plus she so than that the their then they to um uh er " +
        "was we what when where which who will with would you your saying called about").split(" ").toSet()

    /** People stop to think in the middle of a message far more than in the middle of "turn on the torch". */
    private val writing = setOf("tell", "text", "message", "say", "saying", "reply", "write", "send", "email", "ask", "note", "remind")

    fun after(text: String): Int {
        val words = Regex("[\\p{L}\\p{N}'’]+").findAll(text.lowercase()).map { it.value.replace('’', '\'') }.toList()
        val end = text.trimEnd().lastOrNull() ?: return LONGEST
        return when {
            words.isEmpty() -> LONGEST
            words.last() in unfinished || end == ',' || end == '-' || end == '…' || text.trimEnd().endsWith("...") -> TRAILING
            end !in ".?!" || words.size < 2 -> LONGEST
            words.any { it in writing } -> 1350
            else -> 900
        }
    }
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
        var stirred = false // whether there was any sound since it was read ahead
        var speechEnds = -1 // Position in samples of the last speech heard.
        var shownAt = 0
        var checked = before == null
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
            if (speaking && sound.size >= command) {
                speechEnds = sound.size
                saidMore = true
            }
            while (!vad.empty()) vad.pop()

            if (speechEnds < 0) {
                if (finished || SystemClock.elapsedRealtime() - began > PATIENCE) {
                    tell { onFailed("I didn't catch that") }
                    return
                }
                if (!checked) {
                    if (sound.size < before!!.size + SHORT) continue
                    checked = true
                    readShort(sound.copy())
                }
                // Keep just enough from before the first word that its start isn't clipped.
                if (sound.size > command) sound.keepLast(RATE)
                continue
            }
            val quiet = sound.size - speechEnds
            if (guessing == speechEnds && loudness > QUIET) stirred = true
            // Read it while waiting to see whether there is more, so the words are there when the wait is over.
            if (quiet > GUESS_AFTER && guessing != speechEnds) {
                guessing = speechEnds
                stirred = false
                val now = speechEnds
                val soFar = sound.copy()
                Models.hearing.use { if (running && guessing == now) guess = now to it.read(soFar) }
            }
            // Something may have been said since that the detector hasn't noticed, so then it is all read again.
            val known = guess?.takeIf { it.first == speechEnds && !stirred && !finished }?.second
            val pause = if (known == null) Pause.LONGEST else Pause.after(known)
            if (finished || quiet > RATE / 1000 * pause || sound.size > LONGEST) {
                if (known.isNullOrEmpty()) finish(sound.copy(), if (stirred || finished) -1 else speechEnds) else {
                    Log.i("AgentPhone", "local dictation: known after ${quiet * 1000 / RATE}ms of quiet")
                    microphoneClosed()
                    tell { onDone(known) }
                }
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

    /** Where the speech ended that is being read ahead, and what it said. More speech makes both out of date. */
    @Volatile private var guessing = -1
    @Volatile private var guess: Pair<Int, String>? = null

    @Volatile private var saidMore = false

    /** "Hey Thumbless, what did I miss?" in one breath can be over before listening has properly begun. */
    private fun readShort(sound: FloatArray) = Models.hearing.use { model ->
        val text = model.read(sound)
        val command = Wake.trim(text)
        // Without the phrase in front, there is no telling what this was.
        if (saidMore || command.equals(text, ignoreCase = true) || command.count { it == ' ' } < 1) return@use
        Log.i("AgentPhone", "short command, said with the wake phrase")
        tell { onDone(text) }
    }

    private fun finish(sound: FloatArray, ends: Int) {
        microphoneClosed()
        Models.hearing.use { model ->
            val began = SystemClock.elapsedRealtime()
            // One thing at a time is read, so if this was being read ahead, that is done by now.
            val text = guess?.takeIf { it.first == ends }?.second?.ifEmpty { null } ?: model.read(sound)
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
        const val GUESS_AFTER = RATE * 4 / 10
        const val QUIET = 0.012f
        const val TAIL = RATE * 7 / 10
        const val LONGEST = RATE * 60
        const val SHORT = RATE * 3 / 2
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
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(rate * 4 * 30) // Room for half a minute, so writing never waits on playing.
                .build().also {
                    // Otherwise Android stays silent until the whole half minute is full, which a normal answer never manages.
                    it.setStartThresholdInFrames(rate / 10)
                    it.play()
                    track = it
                }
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
