package com.example.data.speech

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

data class RecordingResult(
    val wavBytes: ByteArray,
    val durationMs: Long,
    val peakAmplitude: Float,
    val hasAudibleVoice: Boolean,
    val isAllZeroSilence: Boolean = false,
    val audioSourceName: String = "VOICE_RECOGNITION"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as RecordingResult
        return wavBytes.contentEquals(other.wavBytes) &&
            durationMs == other.durationMs &&
            hasAudibleVoice == other.hasAudibleVoice &&
            isAllZeroSilence == other.isAllZeroSilence
    }

    override fun hashCode(): Int {
        var result = wavBytes.contentHashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + hasAudibleVoice.hashCode()
        result = 31 * result + isAllZeroSilence.hashCode()
        return result
    }
}

class AudioRecorderHelper(private val context: Context) {
    companion object {
        private const val TAG = "AudioRecorderHelper"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Lower speech threshold tuned for unboosted VOICE_RECOGNITION raw PCM on real phones
        const val MIN_PEAK_AMPLITUDE_FOR_VOICE = 0.012f
        const val MIN_SPEECH_MS_FOR_VOICE = 100L
        // Rejects near-silent DC offset / faint electrical hum while keeping quiet human speech (~400+)
        const val MIN_MAX_ABS_SAMPLE = 180

        fun evaluateAudioCapture(
            rawPcmSizeBytes: Int,
            durationMs: Long,
            peakRms: Float,
            activeSpeechMs: Long,
            maxAbsSample: Int
        ): Pair<Boolean, Boolean> {
            val isAllZero = rawPcmSizeBytes > 0 && maxAbsSample == 0
            val hasVoice = !isAllZero &&
                rawPcmSizeBytes > 3200 &&
                durationMs >= 300L &&
                maxAbsSample >= MIN_MAX_ABS_SAMPLE &&
                peakRms >= MIN_PEAK_AMPLITUDE_FOR_VOICE &&
                activeSpeechMs >= MIN_SPEECH_MS_FOR_VOICE
            return hasVoice to isAllZero
        }

        /**
         * Validates that bytes represent a non-empty RIFF/WAVE PCM payload before uploading to Gemini.
         */
        fun isValidWavBytes(wavBytes: ByteArray): Boolean {
            if (wavBytes.size <= 44) return false
            val isRiff = wavBytes[0] == 'R'.code.toByte() &&
                wavBytes[1] == 'I'.code.toByte() &&
                wavBytes[2] == 'F'.code.toByte() &&
                wavBytes[3] == 'F'.code.toByte()
            val isWave = wavBytes[8] == 'W'.code.toByte() &&
                wavBytes[9] == 'A'.code.toByte() &&
                wavBytes[10] == 'V'.code.toByte() &&
                wavBytes[11] == 'E'.code.toByte()
            val isFmt = wavBytes[12] == 'f'.code.toByte() &&
                wavBytes[13] == 'm'.code.toByte() &&
                wavBytes[14] == 't'.code.toByte() &&
                wavBytes[15] == ' '.code.toByte()
            val hasData = wavBytes[36] == 'd'.code.toByte() &&
                wavBytes[37] == 'a'.code.toByte() &&
                wavBytes[38] == 't'.code.toByte() &&
                wavBytes[39] == 'a'.code.toByte()
            return isRiff && isWave && isFmt && hasData && (wavBytes.size - 44) >= 2
        }
    }

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var recordingThread: Thread? = null
    @Volatile
    private var isRecording = false

    private val pcmOutputStream = ByteArrayOutputStream()
    private var recordingStartTime = 0L
    @Volatile
    private var peakRms = 0f
    @Volatile
    private var activeSpeechMs = 0L
    @Volatile
    private var maxAbsSample = 0
    @Volatile
    private var currentSourceName = "VOICE_RECOGNITION"

    var onRmsChanged: ((Float) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    val isMicrophonePermissionGranted: Boolean
        get() = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    val isSystemMicMuted: Boolean
        get() = try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMicrophoneMute == true
        } catch (_: Exception) {
            false
        }

    @SuppressLint("MissingPermission")
    fun startRecording(): Boolean {
        stopRecording()

        if (!isMicrophonePermissionGranted) {
            onError?.invoke("Microphone permission not granted.")
            return false
        }

        if (isSystemMicMuted) {
            Log.w(TAG, "System microphone mute is active")
            onError?.invoke("Device microphone is muted. Unmute your microphone and retry.")
            return false
        }

        val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBufferSize == AudioRecord.ERROR || minBufferSize == AudioRecord.ERROR_BAD_VALUE) {
            onError?.invoke("Audio recording hardware not supported at 16kHz PCM.")
            return false
        }

        val bufferSize = (minBufferSize * 2).coerceAtLeast(8192)
        val candidates = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
            MediaRecorder.AudioSource.MIC to "MIC"
        )

        var initializedRecorder: AudioRecord? = null
        var chosenSourceName = "VOICE_RECOGNITION"
        var lastInitError: String? = null

        for ((source, name) in candidates) {
            try {
                val recorder = AudioRecord(source, SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSize)
                if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                    recorder.startRecording()
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        initializedRecorder = recorder
                        chosenSourceName = name
                        break
                    } else {
                        lastInitError = "$name failed to enter RECORDSTATE_RECORDING"
                        recorder.release()
                    }
                } else {
                    lastInitError = "$name returned STATE_UNINITIALIZED"
                    recorder.release()
                }
            } catch (e: Exception) {
                lastInitError = "$name exception: ${e.localizedMessage ?: "unknown"}"
                Log.w(TAG, "AudioRecord source $name failed: $lastInitError")
            }
        }

        if (initializedRecorder == null) {
            val msg = "Failed to initialize microphone hardware (${lastInitError ?: "no source available"})."
            Log.e(TAG, msg)
            onError?.invoke(msg)
            return false
        }

        audioRecord = initializedRecorder
        currentSourceName = chosenSourceName

        // Attach hardware noise reduction & echo cancellation when supported
        val sessionId = initializedRecorder.audioSessionId
        if (sessionId > 0) {
            try {
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Optional audio FX unavailable: ${e.message}")
            }
        }

        synchronized(pcmOutputStream) {
            pcmOutputStream.reset()
        }
        peakRms = 0f
        activeSpeechMs = 0L
        maxAbsSample = 0
        recordingStartTime = System.currentTimeMillis()
        isRecording = true

        recordingThread = Thread {
            val readBuffer = ShortArray(1024)
            val byteBuffer = ByteBuffer.allocate(readBuffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            var consecutiveErrors = 0
            val frameDurationMs = (readBuffer.size * 1000L) / SAMPLE_RATE

            while (isRecording) {
                val readSamples = try {
                    initializedRecorder.read(readBuffer, 0, readBuffer.size)
                } catch (_: Exception) {
                    -1
                }
                if (readSamples > 0) {
                    consecutiveErrors = 0
                    var sum = 0.0
                    var localMax = maxAbsSample
                    byteBuffer.clear()
                    for (i in 0 until readSamples) {
                        val s = readBuffer[i]
                        val a = abs(s.toInt())
                        if (a > localMax) localMax = a
                        val sample = s.toDouble()
                        sum += sample * sample
                        byteBuffer.putShort(s)
                    }
                    maxAbsSample = localMax

                    val rms = sqrt(sum / readSamples)
                    // Normalize 0.0 to 1.0 (raw VOICE_RECOGNITION speech often sits around 100..6000)
                    val normalized = (rms / 6000.0).toFloat().coerceIn(0.0f, 1.0f)
                    if (normalized > peakRms) {
                        peakRms = normalized
                    }
                    if (normalized >= MIN_PEAK_AMPLITUDE_FOR_VOICE) {
                        activeSpeechMs += (readSamples * 1000L) / SAMPLE_RATE
                    }

                    onRmsChanged?.invoke(normalized)

                    synchronized(pcmOutputStream) {
                        pcmOutputStream.write(byteBuffer.array(), 0, readSamples * 2)
                    }
                } else if (readSamples < 0) {
                    consecutiveErrors++
                    Log.w(TAG, "AudioRecord read error code=$readSamples (count=$consecutiveErrors)")
                    if (consecutiveErrors >= 5 || !isRecording) {
                        if (isRecording) {
                            onError?.invoke("Audio capture interrupted (error $readSamples).")
                        }
                        isRecording = false
                        break
                    }
                    try {
                        Thread.sleep(frameDurationMs.coerceAtLeast(15L))
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }.apply {
            name = "AudioRecorderThread"
            priority = Thread.MAX_PRIORITY
            start()
        }

        Log.d(TAG, "Audio recording started: source=$chosenSourceName, rate=$SAMPLE_RATE Hz, buffer=$bufferSize")
        return true
    }

    fun stopRecording(): RecordingResult? {
        val wasRecording = isRecording
        isRecording = false
        val thread = recordingThread
        recordingThread = null
        if (thread != null) {
            try {
                thread.interrupt()
                thread.join(700)
            } catch (_: Exception) {}
        }

        if (!wasRecording && audioRecord == null) return null

        val duration = System.currentTimeMillis() - recordingStartTime

        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping AudioRecord", e)
        }
        cleanup()

        onRmsChanged?.invoke(0f)

        val rawPcm = synchronized(pcmOutputStream) {
            val copy = pcmOutputStream.toByteArray()
            pcmOutputStream.reset()
            copy
        }

        if (rawPcm.isEmpty() || duration < 250) {
            Log.w(TAG, "Recording too short or empty (${rawPcm.size} bytes, ${duration}ms)")
            return null
        }

        val wavBytes = createWavFile(rawPcm, SAMPLE_RATE, 1, 16)
        val (hasVoice, isAllZero) = evaluateAudioCapture(
            rawPcmSizeBytes = rawPcm.size,
            durationMs = duration,
            peakRms = peakRms,
            activeSpeechMs = activeSpeechMs,
            maxAbsSample = maxAbsSample
        )

        Log.d(
            TAG,
            "Recording finished: source=$currentSourceName, ${rawPcm.size}B PCM, ${wavBytes.size}B WAV, " +
                "duration=${duration}ms, peakRms=$peakRms, speechMs=$activeSpeechMs, maxAbs=$maxAbsSample, " +
                "hasVoice=$hasVoice, allZero=$isAllZero"
        )
        return RecordingResult(
            wavBytes = wavBytes,
            durationMs = duration,
            peakAmplitude = peakRms,
            hasAudibleVoice = hasVoice,
            isAllZeroSilence = isAllZero,
            audioSourceName = currentSourceName
        )
    }

    fun cancelRecording() {
        isRecording = false
        val thread = recordingThread
        recordingThread = null
        if (thread != null) {
            try {
                thread.interrupt()
                thread.join(500)
            } catch (_: Exception) {}
        }
        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
        cleanup()
        synchronized(pcmOutputStream) {
            pcmOutputStream.reset()
        }
        peakRms = 0f
        activeSpeechMs = 0L
        maxAbsSample = 0
        onRmsChanged?.invoke(0f)
    }

    private fun cleanup() {
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {}
        noiseSuppressor = null
        try {
            echoCanceler?.release()
        } catch (_: Exception) {}
        echoCanceler = null
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing AudioRecord", e)
        }
        audioRecord = null
    }

    private fun createWavFile(pcmData: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val totalAudioLen = pcmData.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val header = ByteArray(44)

        // RIFF chunk descriptor
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()

        // 'fmt ' sub-chunk
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // PCM
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * bitsPerSample / 8).toByte()
        header[33] = 0
        header[34] = bitsPerSample.toByte()
        header[35] = 0

        // 'data' sub-chunk
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        val wavOutput = ByteArray(44 + totalAudioLen)
        System.arraycopy(header, 0, wavOutput, 0, 44)
        System.arraycopy(pcmData, 0, wavOutput, 44, totalAudioLen)
        return wavOutput
    }
}
