package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class RecordedAudioClip(
    val filePath: String,
    val durationMs: Long,
    val waveformCsv: String,
)

object WavFormatHelper {
    const val SAMPLE_RATE_HZ: Int = 16_000
    const val CHANNELS: Int = 1
    const val BITS_PER_SAMPLE: Int = 16
    private const val WAV_HEADER_SIZE = 44

    fun buildWavHeaderBytes(
        totalAudioBytes: Long,
        sampleRate: Int = SAMPLE_RATE_HZ,
        channels: Int = CHANNELS,
        bitsPerSample: Int = BITS_PER_SAMPLE,
    ): ByteArray {
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val chunkSize = (totalAudioBytes + 36L).coerceAtMost(0xFFFFFFFFL).toInt()
        val dataSize = totalAudioBytes.coerceAtMost(0xFFFFFFFFL).toInt()

        return ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte())
            put('I'.code.toByte())
            put('F'.code.toByte())
            put('F'.code.toByte())
            putInt(chunkSize)
            put('W'.code.toByte())
            put('A'.code.toByte())
            put('V'.code.toByte())
            put('E'.code.toByte())
            put('f'.code.toByte())
            put('m'.code.toByte())
            put('t'.code.toByte())
            put(' '.code.toByte())
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // PCM linear format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate.toInt())
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put('d'.code.toByte())
            put('a'.code.toByte())
            put('t'.code.toByte())
            put('a'.code.toByte())
            putInt(dataSize)
        }.array()
    }

    fun writeWavHeader(
        raf: RandomAccessFile,
        totalAudioBytes: Long,
        sampleRate: Int = SAMPLE_RATE_HZ,
        channels: Int = CHANNELS,
        bitsPerSample: Int = BITS_PER_SAMPLE,
    ) {
        raf.seek(0L)
        raf.write(buildWavHeaderBytes(totalAudioBytes, sampleRate, channels, bitsPerSample))
    }

    fun readWavDurationMs(path: String): Long = runCatching {
        val file = File(path)
        if (!file.exists() || file.length() < WAV_HEADER_SIZE) return@runCatching 0L
        FileInputStream(file).use { input ->
            val hdr = ByteArray(WAV_HEADER_SIZE)
            if (input.read(hdr) < WAV_HEADER_SIZE) return@runCatching 0L
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val byteRate = bb.getInt(28).coerceAtLeast(1)
            val payloadBytes = (file.length() - WAV_HEADER_SIZE).coerceAtLeast(0L)
            (payloadBytes * 1000L) / byteRate
        }
    }.getOrDefault(0L)

    fun extractWaveformCsvFromWav(path: String, barCount: Int = 36): String = runCatching {
        val file = File(path)
        if (!file.exists() || file.length() <= WAV_HEADER_SIZE) return@runCatching defaultFlatWaveformCsv(barCount)
        val payloadSize = (file.length() - WAV_HEADER_SIZE).toInt().coerceAtLeast(0)
        val sampleCount = payloadSize / 2
        if (sampleCount <= 0) return@runCatching defaultFlatWaveformCsv(barCount)

        val rawBytes = ByteArray(payloadSize)
        FileInputStream(file).use { input ->
            input.skip(WAV_HEADER_SIZE.toLong())
            var readTotal = 0
            while (readTotal < payloadSize) {
                val n = input.read(rawBytes, readTotal, payloadSize - readTotal)
                if (n <= 0) break
                readTotal += n
            }
        }
        val shorts = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val total = shorts.remaining()
        if (total <= 0) return@runCatching defaultFlatWaveformCsv(barCount)

        val buckets = FloatArray(barCount)
        val step = max(1, total / barCount)
        var maxPeak = 1f
        for (i in 0 until barCount) {
            val start = (i * total) / barCount
            val end = min(total, max(start + 1, ((i + 1) * total) / barCount))
            val stride = max(1, step / 24)
            var peak = 0
            var idx = start
            while (idx < end) {
                val v = abs(shorts.get(idx).toInt())
                if (v > peak) peak = v
                idx += stride
            }
            val amp = peak.toFloat() / 32768f
            buckets[i] = amp
            if (amp > maxPeak) maxPeak = amp
        }
        val normFactor = if (maxPeak > 0.08f) 1f / maxPeak else 1f
        buckets.joinToString(",") { raw ->
            val scaled = (raw * normFactor).coerceIn(0.08f, 1.0f)
            String.format(Locale.US, "%.2f", scaled)
        }
    }.getOrDefault(defaultFlatWaveformCsv(barCount))

    fun defaultFlatWaveformCsv(barCount: Int = 36): String =
        List(barCount) { "0.18" }.joinToString(",")

    fun parseWaveformCsv(csv: String, targetBars: Int = 36): List<Float> {
        val parsed = csv.split(',')
            .mapNotNull { it.trim().toFloatOrNull()?.coerceIn(0.05f, 1f) }
        if (parsed.isEmpty()) return List(targetBars) { 0.22f }
        if (parsed.size == targetBars) return parsed
        return List(targetBars) { idx ->
            val mapped = ((idx.toFloat() / targetBars.coerceAtLeast(1)) * parsed.size)
                .toInt()
                .coerceIn(0, parsed.lastIndex)
            parsed[mapped]
        }
    }

    fun computeRmsNormalized(buffer: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = buffer[i].toDouble()
            sumSq += v * v
        }
        val rms = sqrt(sumSq / count)
        if (rms <= 1.0) return 0f
        val db = 20.0 * log10(rms / 32767.0)
        // Map -48 dB .. -4 dB cleanly onto 0..1
        return ((db + 48.0) / 44.0).toFloat().coerceIn(0f, 1f)
    }

    fun cleanTextForSpeech(raw: String): String {
        val withoutThink = raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<thought>[\\s\\S]*?</thought>", RegexOption.IGNORE_CASE), " ")
        return withoutThink
            .replace(Regex("```[\\s\\S]*?```"), " code block omitted. ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("[*_~#>|]"), " ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

class WavVoiceRecorder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var targetFile: File? = null
    private val recordingFlag = AtomicBoolean(false)
    private val startedAtMs = AtomicBoolean(false)
    private var startEpochMs: Long = 0L

    private val _liveRms = MutableStateFlow(0f)
    val liveRms: StateFlow<Float> = _liveRms.asStateFlow()

    private val _liveBars = MutableStateFlow<List<Float>>(emptyList())
    val liveBars: StateFlow<List<Float>> = _liveBars.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(outputFile: File): Boolean {
        stopInternal(deleteFile = true)
        val minBuf = AudioRecord.getMinBufferSize(
            WavFormatHelper.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return false
        val bufferSize = max(minBuf * 2, 4096)

        val record = createBestAudioRecord(bufferSize) ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return false
        }

        outputFile.parentFile?.mkdirs()
        targetFile = outputFile
        _liveRms.value = 0f
        _liveBars.value = emptyList()
        _elapsedMs.value = 0L

        val raf = runCatching {
            RandomAccessFile(outputFile, "rw").apply {
                setLength(0L)
                write(WavFormatHelper.buildWavHeaderBytes(0L))
            }
        }.getOrElse {
            runCatching { record.release() }
            return false
        }

        audioRecord = record
        recordingFlag.set(true)
        startedAtMs.set(true)
        startEpochMs = System.currentTimeMillis()

        runCatching { record.startRecording() }.getOrElse {
            recordingFlag.set(false)
            runCatching { raf.close() }
            runCatching { record.release() }
            runCatching { outputFile.delete() }
            audioRecord = null
            return false
        }

        captureJob = scope.launch {
            val shortBuf = ShortArray(1024)
            val byteBuf = ByteArray(shortBuf.size * 2)
            var totalBytes = 0L
            val bars = ArrayList<Float>(64)
            try {
                while (isActive && recordingFlag.get()) {
                    val read = record.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        var bIdx = 0
                        for (i in 0 until read) {
                            val s = shortBuf[i].toInt()
                            byteBuf[bIdx++] = (s and 0xFF).toByte()
                            byteBuf[bIdx++] = ((s ushr 8) and 0xFF).toByte()
                        }
                        raf.write(byteBuf, 0, read * 2)
                        totalBytes += read * 2L

                        val rms = WavFormatHelper.computeRmsNormalized(shortBuf, read)
                        _liveRms.value = rms
                        _elapsedMs.value = (System.currentTimeMillis() - startEpochMs).coerceAtLeast(0L)
                        bars.add(rms.coerceAtLeast(0.08f))
                        if (bars.size > 48) {
                            bars.removeAt(0)
                        }
                        _liveBars.value = bars.toList()
                    }
                }
            } finally {
                runCatching {
                    WavFormatHelper.writeWavHeader(raf, totalBytes)
                    raf.close()
                }
                runCatching { record.stop() }
                runCatching { record.release() }
            }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecord(bufferSize: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
        )
        for (src in sources) {
            val candidate = runCatching {
                AudioRecord(
                    src,
                    WavFormatHelper.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            runCatching { candidate?.release() }
        }
        return null
    }

    suspend fun stop(): RecordedAudioClip? = withContext(Dispatchers.IO) {
        recordingFlag.set(false)
        captureJob?.join()
        captureJob = null
        audioRecord = null
        val file = targetFile ?: return@withContext null
        targetFile = null
        if (!file.exists() || file.length() <= 44L) {
            runCatching { file.delete() }
            return@withContext null
        }
        val duration = WavFormatHelper.readWavDurationMs(file.absolutePath)
            .coerceAtLeast(_elapsedMs.value)
        val csv = WavFormatHelper.extractWaveformCsvFromWav(file.absolutePath)
        RecordedAudioClip(
            filePath = file.absolutePath,
            durationMs = duration,
            waveformCsv = csv,
        )
    }

    fun cancel() {
        stopInternal(deleteFile = true)
    }

    private fun stopInternal(deleteFile: Boolean) {
        recordingFlag.set(false)
        runCatching { captureJob?.cancel() }
        captureJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        if (deleteFile) {
            targetFile?.let { runCatching { it.delete() } }
            targetFile = null
        }
        _liveRms.value = 0f
        _liveBars.value = emptyList()
        _elapsedMs.value = 0L
    }
}

class VoiceClipPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null

    private val _playingKey = MutableStateFlow<String?>(null)
    val playingKey: StateFlow<String?> = _playingKey.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    fun togglePlayPause(clipKey: String, filePath: String) {
        val currentKey = _playingKey.value
        val player = mediaPlayer
        if (currentKey == clipKey && player != null) {
            if (_isPlaying.value) {
                runCatching { player.pause() }
                _isPlaying.value = false
            } else {
                runCatching { player.start() }
                _isPlaying.value = true
                startProgressTicker()
            }
            return
        }
        playClip(clipKey, filePath)
    }

    private fun playClip(clipKey: String, filePath: String) {
        stop()
        val file = File(filePath)
        if (!file.exists()) return
        val player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setDataSource(filePath)
            setOnCompletionListener {
                _isPlaying.value = false
                _progress.value = 0f
                _playingKey.value = null
                tickerJob?.cancel()
            }
            setOnErrorListener { _, _, _ ->
                stop()
                true
            }
            prepare()
            start()
        }
        mediaPlayer = player
        _playingKey.value = clipKey
        _isPlaying.value = true
        _progress.value = 0f
        startProgressTicker()
    }

    private fun startProgressTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && _isPlaying.value) {
                val p = mediaPlayer ?: break
                val dur = p.duration.coerceAtLeast(1)
                val pos = p.currentPosition.coerceIn(0, dur)
                _progress.value = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                delay(60L)
            }
        }
    }

    fun stop() {
        tickerJob?.cancel()
        tickerJob = null
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        _playingKey.value = null
        _isPlaying.value = false
        _progress.value = 0f
    }
}

class TtsReplySynthesizer(context: Context) {
    private val appContext = context.applicationContext
    private val initDeferred = CompletableDeferred<Boolean>()
    private val utteranceWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val activeUtteranceCount = java.util.concurrent.atomic.AtomicInteger(0)

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    @Volatile
    private var tts: TextToSpeech? = null

    init {
        val listener = TextToSpeech.OnInitListener { status ->
            val ok = status == TextToSpeech.SUCCESS
            if (ok) {
                runCatching { tts?.setLanguage(Locale.getDefault()) }
            }
            initDeferred.complete(ok)
        }
        tts = TextToSpeech(appContext, listener).apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    if (utteranceId?.startsWith("stream_") == true) {
                        _isSpeaking.value = true
                    }
                }

                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { utteranceWaiters.remove(it)?.complete(true) }
                    if (utteranceId?.startsWith("stream_") == true) {
                        if (activeUtteranceCount.decrementAndGet() <= 0) {
                            activeUtteranceCount.set(0)
                            _isSpeaking.value = false
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { utteranceWaiters.remove(it)?.complete(false) }
                    if (utteranceId?.startsWith("stream_") == true) {
                        if (activeUtteranceCount.decrementAndGet() <= 0) {
                            activeUtteranceCount.set(0)
                            _isSpeaking.value = false
                        }
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    onError(utteranceId)
                }
            })
        }
    }

    private suspend fun awaitReady(): Boolean {
        return withTimeoutOrNull(5000L) { initDeferred.await() } ?: false
    }

    suspend fun synthesizeToWavFile(text: String, outFile: File): RecordedAudioClip? {
        val cleaned = WavFormatHelper.cleanTextForSpeech(text)
        if (cleaned.isBlank()) return null
        if (!awaitReady()) return null
        val engine = tts ?: return null
        outFile.parentFile?.mkdirs()
        val uttId = "synth_${UUID.randomUUID()}"
        val waiter = CompletableDeferred<Boolean>()
        utteranceWaiters[uttId] = waiter

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, uttId)
        }
        val rc = engine.synthesizeToFile(cleaned.take(3500), params, outFile, uttId)
        if (rc != TextToSpeech.SUCCESS) {
            utteranceWaiters.remove(uttId)
            return null
        }
        val ok = withTimeoutOrNull(30_000L) { waiter.await() } ?: false
        if (!ok || !outFile.exists() || outFile.length() <= 44L) {
            return null
        }
        val durationMs = WavFormatHelper.readWavDurationMs(outFile.absolutePath)
        val waveformCsv = WavFormatHelper.extractWaveformCsvFromWav(outFile.absolutePath)
        return RecordedAudioClip(
            filePath = outFile.absolutePath,
            durationMs = durationMs,
            waveformCsv = waveformCsv,
        )
    }

    suspend fun speakChunk(text: String, flushPrevious: Boolean = false) {
        val cleaned = WavFormatHelper.cleanTextForSpeech(text)
        if (cleaned.isBlank()) return
        if (!awaitReady()) return
        val engine = tts ?: return
        val uttId = "stream_${UUID.randomUUID()}"
        val queueMode = if (flushPrevious) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        if (flushPrevious) {
            activeUtteranceCount.set(0)
        }
        activeUtteranceCount.incrementAndGet()
        _isSpeaking.value = true
        val rc = engine.speak(cleaned, queueMode, Bundle(), uttId)
        if (rc != TextToSpeech.SUCCESS) {
            if (activeUtteranceCount.decrementAndGet() <= 0) {
                activeUtteranceCount.set(0)
                _isSpeaking.value = false
            }
        }
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
        activeUtteranceCount.set(0)
        _isSpeaking.value = false
    }

    fun shutdown() {
        stopSpeaking()
        utteranceWaiters.values.forEach { it.complete(false) }
        utteranceWaiters.clear()
        runCatching { tts?.shutdown() }
        tts = null
    }
}

class HandsFreeSpeechController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    val isAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(appContext)

    fun startListening(
        onPartial: (String) -> Unit,
        onRms: (Float) -> Unit,
        onSpeechEnd: () -> Unit,
        onFinalResult: (String) -> Unit,
        onError: (Int, String) -> Unit,
    ) {
        mainHandler.post {
            stopAndDestroyInternal()
            if (!isAvailable) {
                onError(-1, "On-device Speech Recognition service is unavailable.")
                return@post
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    onRms(norm)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    onSpeechEnd()
                }

                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Microphone capture error"
                        SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
                        else -> "Speech recognition error ($error)"
                    }
                    onError(error, msg)
                }

                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = list?.firstOrNull()?.trim().orEmpty()
                    onFinalResult(text)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = list?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        onPartial(text)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
            }
            runCatching { sr.startListening(intent) }.onFailure { err ->
                onError(-2, err.message ?: "Failed starting speech recognizer")
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
        }
    }

    fun destroy() {
        mainHandler.post {
            stopAndDestroyInternal()
        }
    }

    private fun stopAndDestroyInternal() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}

/**
 * Energy-based VAD recorder used in Hands-Free Mode when sending raw voice audio directly to
 * an audio-capable model (Gemma 3n / GGUF + audio mmproj) without an intermediate STT step.
 */
class HandsFreeVadAudioCapture {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private val active = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun startCaptureTurn(
        outputFile: File,
        onRms: (Float) -> Unit,
        onCaptured: (RecordedAudioClip) -> Unit,
        onError: (String) -> Unit,
    ) {
        stop()
        val minBuf = AudioRecord.getMinBufferSize(
            WavFormatHelper.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError("Microphone hardware unavailable.")
            return
        }
        val bufSize = max(minBuf * 2, 4096)
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                WavFormatHelper.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize,
            )
        }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record?.release() }
            onError("Microphone initialization failed.")
            return
        }

        outputFile.parentFile?.mkdirs()
        active.set(true)

        captureJob = scope.launch {
            val shortBuf = ShortArray(1024)
            val byteBuf = ByteArray(shortBuf.size * 2)
            var totalBytes = 0L
            var raf: RandomAccessFile? = null
            var heardSpeech = false
            var speechFrames = 0
            var lastSpeechEpoch = System.currentTimeMillis()
            val turnStart = lastSpeechEpoch

            try {
                raf = RandomAccessFile(outputFile, "rw").apply {
                    setLength(0L)
                    write(WavFormatHelper.buildWavHeaderBytes(0L))
                }
                record.startRecording()

                while (isActive && active.get()) {
                    val read = record.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        var bIdx = 0
                        for (i in 0 until read) {
                            val s = shortBuf[i].toInt()
                            byteBuf[bIdx++] = (s and 0xFF).toByte()
                            byteBuf[bIdx++] = ((s ushr 8) and 0xFF).toByte()
                        }
                        raf.write(byteBuf, 0, read * 2)
                        totalBytes += read * 2L

                        val rms = WavFormatHelper.computeRmsNormalized(shortBuf, read)
                        withContext(Dispatchers.Main) { onRms(rms) }

                        val now = System.currentTimeMillis()
                        if (rms >= 0.22f) {
                            speechFrames++
                            if (speechFrames >= 3) {
                                heardSpeech = true
                            }
                            lastSpeechEpoch = now
                        } else if (heardSpeech && (now - lastSpeechEpoch) >= 1350L) {
                            break
                        } else if (!heardSpeech && (now - turnStart) >= 12_000L) {
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { raf?.close() }
                runCatching { outputFile.delete() }
                withContext(Dispatchers.Main) {
                    onError(t.message ?: "Hands-free capture error")
                }
                return@launch
            } finally {
                runCatching {
                    if (raf != null) {
                        WavFormatHelper.writeWavHeader(raf, totalBytes)
                        raf.close()
                    }
                }
                runCatching { record.stop() }
                runCatching { record.release() }
            }

            if (!active.get()) {
                runCatching { outputFile.delete() }
                return@launch
            }
            active.set(false)
            val dur = WavFormatHelper.readWavDurationMs(outputFile.absolutePath)
            if (!heardSpeech || dur < 350L) {
                runCatching { outputFile.delete() }
                withContext(Dispatchers.Main) {
                    onError("NO_SPEECH")
                }
                return@launch
            }
            val csv = WavFormatHelper.extractWaveformCsvFromWav(outputFile.absolutePath)
            val clip = RecordedAudioClip(outputFile.absolutePath, dur, csv)
            withContext(Dispatchers.Main) { onCaptured(clip) }
        }
    }

    fun stop() {
        active.set(false)
        runCatching { captureJob?.cancel() }
        captureJob = null
    }
}

/**
 * Buffers streamed visible model text into natural spoken sentence chunks so Hands-Free
 * voice playback begins before the full generation finishes.
 */
class SentenceSpeechBuffer {
    private val pending = StringBuilder()

    fun append(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        pending.append(delta)
        val ready = mutableListOf<String>()

        while (true) {
            val text = pending.toString()
            var cutIdx = -1
            for (i in 0 until text.length) {
                val ch = text[i]
                if ((ch == '.' || ch == '!' || ch == '?') &&
                    (i + 1 < text.length && text[i + 1].isWhitespace())
                ) {
                    cutIdx = i + 1
                    break
                }
                if (ch == '\n' && i >= 12) {
                    cutIdx = i + 1
                    break
                }
            }
            if (cutIdx < 0 && text.length >= 120) {
                val lastSpace = text.lastIndexOf(' ', startIndex = 119)
                if (lastSpace >= 40) {
                    cutIdx = lastSpace + 1
                }
            }
            if (cutIdx <= 0) break

            val chunk = WavFormatHelper.cleanTextForSpeech(text.substring(0, cutIdx))
            pending.delete(0, cutIdx)
            if (chunk.isNotEmpty()) {
                ready.add(chunk)
            }
        }
        return ready
    }

    fun flush(): String? {
        if (pending.isEmpty()) return null
        val cleaned = WavFormatHelper.cleanTextForSpeech(pending.toString())
        pending.clear()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun clear() {
        pending.clear()
    }
}

