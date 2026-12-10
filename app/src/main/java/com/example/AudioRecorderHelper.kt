package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Background-safe Voice / Audio Recorder utility used by shortcuts, screen-off O/V/W/M gestures,
 * and shake actions.
 */
object AudioRecorderHelper {

    interface RecorderBackend {
        fun start(outputFile: File)
        fun stopAndRelease()
    }

    private class AndroidMediaRecorderBackend(private val context: Context) : RecorderBackend {
        private var recorder: MediaRecorder? = null

        override fun start(outputFile: File) {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(outputFile.absolutePath)
            r.prepare()
            r.start()
            recorder = r
        }

        override fun stopAndRelease() {
            val r = recorder
            recorder = null
            if (r != null) {
                runCatching { r.stop() }
                runCatching { r.reset() }
                runCatching { r.release() }
            }
        }
    }

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    var activeRecordingFile: File? = null
        private set

    private var activeBackend: RecorderBackend? = null
    internal var backendFactory: ((Context) -> RecorderBackend)? = null

    fun toggleRecording(
        context: Context,
        showToasts: Boolean = true,
        onStateChanged: ((recording: Boolean, savedFile: File?) -> Unit)? = null
    ) {
        if (isRecording) {
            val saved = stopRecording(context, showToasts)
            onStateChanged?.invoke(false, saved)
            return
        }

        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            MediaPermissionActivity.launchPermissionPrompt(
                context = context,
                permissions = arrayOf(Manifest.permission.RECORD_AUDIO)
            ) { granted ->
                if (granted) {
                    val started = startRecording(context, showToasts)
                    onStateChanged?.invoke(started, activeRecordingFile)
                } else {
                    if (showToasts) {
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(
                                context,
                                "Microphone permission is required for Audio Record",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    onStateChanged?.invoke(false, null)
                }
            }
            return
        }

        val started = startRecording(context, showToasts)
        onStateChanged?.invoke(started, activeRecordingFile)
    }

    fun startRecording(context: Context, showToasts: Boolean = true): Boolean {
        if (isRecording) return true
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "SmartDot_Recordings"
        ).apply { mkdirs() }
        val outFile = File(dir, "SmartDot_Audio_${System.currentTimeMillis()}.m4a")
        val backend = backendFactory?.invoke(context) ?: AndroidMediaRecorderBackend(context)
        return try {
            backend.start(outFile)
            activeBackend = backend
            activeRecordingFile = outFile
            isRecording = true
            if (showToasts) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, "Audio Recording Started", Toast.LENGTH_SHORT).show()
                }
            }
            true
        } catch (e: Exception) {
            runCatching { backend.stopAndRelease() }
            activeBackend = null
            activeRecordingFile = null
            isRecording = false
            if (showToasts) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context,
                        "Unable to start audio recording: ${e.localizedMessage ?: "mic error"}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            false
        }
    }

    fun stopRecording(context: Context, showToasts: Boolean = true): File? {
        val backend = activeBackend
        val saved = activeRecordingFile
        activeBackend = null
        activeRecordingFile = null
        isRecording = false
        runCatching { backend?.stopAndRelease() }
        if (showToasts) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    context,
                    if (saved != null) "Audio Saved: ${saved.name}" else "Audio Recording Stopped",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return saved
    }
}
