package com.aarush.vole.engine

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

data class TranscriptionResult(val ok: Boolean, val text: String = "", val error: String? = null)

/**
 * Lightweight on-device audio recorder + Groq Whisper-Large-V3-Turbo transcriber.
 * Records short mono M4A clips into cacheDir and immediately deletes the temp file after upload.
 */
class VoiceTranscriber(
    ctx: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val appCtx = ctx.applicationContext
    private val json = Json { ignoreUnknownKeys = true }

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    @Synchronized
    fun isRecording(): Boolean = recorder != null

    @Synchronized
    fun startRecording(onMaxDurationReached: (() -> Unit)? = null): Result<File> = runCatching {
        stopAndDiscard()
        val outFile = File(appCtx.cacheDir, "vole_voice_${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appCtx)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        recorder = rec
        currentFile = outFile
        rec.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(16_000)
            setAudioEncodingBitRate(64_000)
            setAudioChannels(1)
            setMaxDuration(90_000)
            setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                    onMaxDurationReached?.invoke()
                }
            }
            setOutputFile(outFile.absolutePath)
            prepare()
            start()
        }
        outFile
    }.onFailure {
        stopAndDiscard()
    }

    @Synchronized
    fun stopRecording(): File? {
        val file = currentFile
        val rec = recorder
        recorder = null
        currentFile = null
        var stoppedCleanly = false
        if (rec != null) {
            stoppedCleanly = runCatching { rec.stop() }.isSuccess
            runCatching { rec.reset() }
            runCatching { rec.release() }
        }
        if (!stoppedCleanly || file == null || !file.exists() || file.length() == 0L) {
            runCatching { file?.delete() }
            return null
        }
        return file
    }

    @Synchronized
    fun stopAndDiscard() {
        val file = currentFile
        val rec = recorder
        recorder = null
        currentFile = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.reset() }
            runCatching { rec.release() }
        }
        runCatching { file?.delete() }
    }

    suspend fun transcribeWithGroqWhisper(audioFile: File, groqApiKey: String): TranscriptionResult =
        withContext(Dispatchers.IO) {
            try {
                val cleanKey = groqApiKey.trim()
                if (cleanKey.isBlank()) {
                    return@withContext TranscriptionResult(false, error = "Missing Groq API key for Whisper.")
                }
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("model", "whisper-large-v3-turbo")
                    .addFormDataPart("response_format", "json")
                    .addFormDataPart(
                        "file",
                        audioFile.name,
                        audioFile.asRequestBody("audio/mp4".toMediaType())
                    )
                    .build()

                val req = Request.Builder()
                    .url("https://api.groq.com/openai/v1/audio/transcriptions")
                    .header("Authorization", "Bearer $cleanKey")
                    .post(body)
                    .build()

                http.newCall(req).execute().use { resp ->
                    val raw = resp.peekBody(1024L * 1024L).string()
                    if (!resp.isSuccessful) {
                        return@withContext TranscriptionResult(false, error = "Whisper HTTP ${resp.code}: ${raw.take(180)}")
                    }
                    val text = runCatching {
                        val el = json.parseToJsonElement(raw).jsonObject["text"]
                        (el as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull.orEmpty().trim()
                    }.getOrDefault("")
                    if (text.isBlank()) {
                        TranscriptionResult(false, error = "Whisper returned empty transcript.")
                    } else {
                        TranscriptionResult(true, text = text)
                    }
                }
            } catch (err: Exception) {
                TranscriptionResult(false, error = err.message ?: "Whisper transcription failed")
            } finally {
                runCatching { audioFile.delete() }
            }
        }
}
