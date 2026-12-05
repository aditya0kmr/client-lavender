package com.lavender.client.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.lavender.client.mesh.ANHMSCharacterState
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

object VoiceAudioSpec {
    const val SAMPLE_RATE_HZ = 16_000
    const val MAX_SECONDS = 15
    const val MAX_PCM_BYTES = SAMPLE_RATE_HZ * 2 * MAX_SECONDS // 480,000 bytes
}

class BoundedPcmBuffer(private val maxBytes: Int = VoiceAudioSpec.MAX_PCM_BYTES) {
    private val out = ByteArrayOutputStream()

    fun append(chunk: ByteArray, length: Int = chunk.size): Boolean {
        val remaining = maxBytes - out.size()
        if (remaining <= 0) return false
        val toWrite = minOf(length, remaining)
        if (toWrite > 0) out.write(chunk, 0, toWrite)
        return out.size() < maxBytes
    }

    fun size(): Int = out.size()
    fun toByteArray(): ByteArray = out.toByteArray()
    fun reset() = out.reset()
}

data class ParsedWav(val sampleRateHz: Int, val pcmData: ByteArray)

object WavParser {
    fun parse(wavBytes: ByteArray): ParsedWav? {
        if (wavBytes.size < 44) return null
        val header = String(wavBytes, 0, 4, Charsets.US_ASCII)
        val wave = String(wavBytes, 8, 4, Charsets.US_ASCII)
        if (header != "RIFF" || wave != "WAVE") return null
        val sr = ByteBuffer.wrap(wavBytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val safeSr = if (sr in 8000..48000) sr else 22050
        return ParsedWav(safeSr, wavBytes.copyOfRange(44, wavBytes.size))
    }
}

object VoiceActivityMath {
    const val SPEECH_RMS_THRESHOLD = 420.0
    const val SILENCE_HANGOVER_MS = 1100L

    fun computePcm16Rms(pcm: ByteArray, length: Int = pcm.size): Double {
        val usable = minOf(length, pcm.size) and -2
        if (usable <= 0) return 0.0
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i < usable) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumSq += sample.toDouble() * sample.toDouble()
            samples++
            i += 2
        }
        return if (samples == 0) 0.0 else kotlin.math.sqrt(sumSq / samples)
    }
}

class VoiceStateTracker {
    var current: ANHMSCharacterState = ANHMSCharacterState.IDLE
        private set

    fun onStartListening(): ANHMSCharacterState {
        current = ANHMSCharacterState.ATTENTIVE
        return current
    }

    fun onStartSpeaking(): ANHMSCharacterState {
        current = ANHMSCharacterState.SPEAKING
        return current
    }

    fun onFinishOrBargeIn(): ANHMSCharacterState {
        current = ANHMSCharacterState.IDLE
        return current
    }
}

class VoiceLoopController(
    private val context: Context,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onStatusMessage: (String) -> Unit,
    private val onOfflinePcmCaptured: (ByteArray) -> Unit = {},
    private val onSpeechAmplitude: (Float) -> Unit = {},
) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val isRecording = AtomicBoolean(false)
    private val isPlayingTrack = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var recordThread: Thread? = null
    private var playThread: Thread? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = onSpeakingChanged(true)
                    override fun onDone(utteranceId: String?) = onSpeakingChanged(false)
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = onSpeakingChanged(false)
                })
                ttsReady = true
            } else {
                ttsReady = false
            }
        }
    }

    fun isRomSttAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)
    fun isRecordingNow(): Boolean = isRecording.get()

    fun startOrStopOfflinePcmPtt(
        onPermissionNeeded: () -> Unit,
        autoStopOnSilence: Boolean = false,
    ) {
        if (isRecording.get()) {
            stopOfflinePcmCapture(dispatch = true)
            return
        }
        val permGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!permGranted) {
            onPermissionNeeded()
            return
        }
        startOfflinePcmCapture(autoStopOnSilence)
    }

    @SuppressLint("MissingPermission")
    private fun startOfflinePcmCapture(autoStopOnSilence: Boolean = false) {
        bargeInStopAll()
        val minBuf = AudioRecord.getMinBufferSize(
            VoiceAudioSpec.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                VoiceAudioSpec.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf,
            )
        }.getOrNull()

        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            onStatusMessage("Mic init failed: use text dock")
            onListeningChanged(false)
            return
        }

        audioRecord = rec
        isRecording.set(true)
        onListeningChanged(true)
        onStatusMessage(
            if (autoStopOnSilence) "Hands-Free listening… speak naturally"
            else "Recording POCO PTT (max 15s)… tap PTT to send"
        )

        val pcmBuf = BoundedPcmBuffer()
        recordThread = Thread {
            val chunk = ByteArray(2048)
            var heardSpeech = false
            var silenceMs = 0L
            runCatching {
                rec.startRecording()
                while (isRecording.get()) {
                    val read = rec.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        if (!pcmBuf.append(chunk, read)) {
                            break // Hit 15s (480 KB) hard cap
                        }
                        if (autoStopOnSilence) {
                            val rms = VoiceActivityMath.computePcm16Rms(chunk, read)
                            val chunkMs = (read / 32L).coerceAtLeast(1L)
                            if (rms >= VoiceActivityMath.SPEECH_RMS_THRESHOLD) {
                                heardSpeech = true
                                silenceMs = 0L
                            } else if (heardSpeech) {
                                silenceMs += chunkMs
                                if (silenceMs >= VoiceActivityMath.SILENCE_HANGOVER_MS) {
                                    break
                                }
                            }
                        }
                    }
                }
            }
            val captured = pcmBuf.toByteArray()
            releaseAudioRecord()
            isRecording.set(false)
            onListeningChanged(false)
            if (captured.isNotEmpty()) {
                onOfflinePcmCaptured(captured)
            }
        }.apply { start() }
    }

    fun stopOfflinePcmCapture(dispatch: Boolean = false) {
        if (!isRecording.getAndSet(false)) return
        if (!dispatch) {
            releaseAudioRecord()
            onListeningChanged(false)
        }
    }

    private fun releaseAudioRecord() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
    }

    fun playWavBytesOrFallbackTts(wavBytes: ByteArray?, fallbackText: String, ttsEnabled: Boolean) {
        if (wavBytes != null) {
            val parsed = WavParser.parse(wavBytes)
            if (parsed != null && parsed.pcmData.isNotEmpty()) {
                playPcmViaAudioTrack(parsed.sampleRateHz, parsed.pcmData)
                return
            }
        }
        speakIfEnabled(fallbackText, ttsEnabled)
    }

    private fun playPcmViaAudioTrack(sampleRateHz: Int, pcmData: ByteArray) {
        stopPlaybackOnly()
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        audioTrack = track
        isPlayingTrack.set(true)
        onSpeakingChanged(true)

        playThread = Thread {
            runCatching {
                track.play()
                var offset = 0
                while (isPlayingTrack.get() && offset < pcmData.size) {
                    val count = minOf(2048, pcmData.size - offset)
                    val rms = VoiceActivityMath.computePcm16Rms(pcmData.copyOfRange(offset, offset + count), count)
                    onSpeechAmplitude((rms / 4500.0).toFloat().coerceIn(0f, 1f))
                    val written = track.write(pcmData, offset, count)
                    if (written <= 0) break
                    offset += written
                }
            }
            stopPlaybackOnly()
        }.apply { start() }
    }

    fun startRomPushToTalk(onPermissionNeeded: () -> Unit) {
        val permGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!permGranted) {
            onPermissionNeeded()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatusMessage("ROM STT unavailable: switch to POCO PTT or text dock")
            onListeningChanged(false)
            return
        }
        runCatching {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = onListeningChanged(true)
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = onListeningChanged(false)
                    override fun onError(error: Int) {
                        onListeningChanged(false)
                        onStatusMessage("Voice fallback ($error): use text dock")
                    }
                    override fun onResults(results: Bundle?) {
                        onListeningChanged(false)
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!text.isNullOrBlank()) onTranscript(text)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!partial.isNullOrBlank()) onStatusMessage("Hearing: $partial")
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            recognizer?.startListening(intent)
        }.onFailure {
            onListeningChanged(false)
            onStatusMessage("Voice unavailable: using text dock")
        }
    }

    fun speakIfEnabled(text: String, enabled: Boolean) {
        if (!enabled || !ttsReady || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private fun stopPlaybackOnly() {
        isPlayingTrack.set(false)
        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        onSpeechAmplitude(0f)
        onSpeakingChanged(false)
    }

    fun bargeInStopAll() {
        stopOfflinePcmCapture(dispatch = false)
        runCatching { recognizer?.cancel() }
        if (ttsReady) {
            runCatching { tts?.stop() }
        }
        stopPlaybackOnly()
    }

    fun destroy() {
        bargeInStopAll()
        recognizer?.destroy()
        recognizer = null
        if (ttsReady) {
            ttsReady = false
            runCatching { tts?.shutdown() }
        }
        tts = null
    }
}
