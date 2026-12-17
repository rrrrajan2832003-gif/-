package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import java.nio.ByteBuffer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Movable Floating MP3 Audio Recorder window featuring a rock-solid two-stage capture pipeline:
 * 1) Real-time zero-drop raw 44.1 kHz Stereo 16-bit LE PCM recording to temporary `.pcm` file via 64 KB BufferedOutputStream
 * 2) Clean background conversion on Dispatchers.IO to 192 kbps 44.1 kHz Stereo `.mp3` on Save + temp `.pcm` cleanup
 * 3) Four equal-width action buttons in one horizontal row: Start | Pause | Save | Delete
 */
object FloatingAudioRecorder {

    enum class RecorderState {
        IDLE,
        RECORDING,
        PAUSED
    }

    const val WINDOW_ID = "floating_audio_recorder"
    const val PURPOSE_AUDIO_CAPTURE = "audio_capture"
    const val PREF_REC_SYSTEM_SOUND = "mp3_rec_system_sound_enabled"
    const val PREF_REC_MIC_SOUND = "mp3_rec_mic_sound_enabled"
    const val PREFERRED_SAMPLE_RATE = 44100
    const val FALLBACK_SAMPLE_RATE = 44100
    const val BITRATE_KBPS = 192
    const val CHANNELS = 2
    const val PCM_BUFFER_BYTES = 65536
    private const val FRAME_SAMPLES = Mp3AudioEncoder.SAMPLES_PER_FRAME
    private const val FRAME_SHORTS_STEREO = FRAME_SAMPLES * CHANNELS

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var activeSampleRate: Int = PREFERRED_SAMPLE_RATE
        private set

    @Volatile
    var state: RecorderState = RecorderState.IDLE
        private set

    @Volatile
    var isSystemSoundEnabled: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @Volatile
    var isMicEnabled: Boolean = true

    @Volatile
    private var mediaProjection: MediaProjection? = null

    @Volatile
    private var pendingProjectionResultCode: Int = Activity.RESULT_CANCELED

    @Volatile
    private var pendingProjectionData: Intent? = null

    @Volatile
    private var isCaptureThreadRunning = false

    @Volatile
    private var recordedFramesCount: Long = 0L

    @Volatile
    private var lastSavedMessage: String? = null

    @Volatile
    private var isConvertingToMp3 = false

    private var captureThread: Thread? = null
    private var tempPcmFile: File? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var uiRefreshCallback: (() -> Unit)? = null

    // Injectable callbacks provided by FloatingService
    internal var projectionPromptLauncher: ((Context, Boolean) -> Unit)? = null
    internal var foregroundUpgradeCallback: ((Context, Boolean, Boolean) -> Unit)? = null

    // Test hook for unit/Robolectric tests
    internal var testModeNoHardwareCapture: Boolean = false

    private val tickerRunnable = object : Runnable {
        override fun run() {
            uiRefreshCallback?.invoke()
            if (state == RecorderState.RECORDING) {
                mainHandler.postDelayed(this, 250L)
            }
        }
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density.coerceAtLeast(1f)).toInt()

    fun formatDurationSeconds(totalSeconds: Long): String {
        val secs = totalSeconds.coerceAtLeast(0L)
        val hours = secs / 3600L
        val mins = (secs % 3600L) / 60L
        val remSecs = secs % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, mins, remSecs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, remSecs)
        }
    }

    fun getElapsedMs(): Long =
        (recordedFramesCount * 1000L) / activeSampleRate.coerceAtLeast(PREFERRED_SAMPLE_RATE)

    fun hasSystemSoundSupport(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun hasActiveProjection(): Boolean = mediaProjection != null ||
        (pendingProjectionResultCode == Activity.RESULT_OK && pendingProjectionData != null)

    fun loadPrefs(context: Context) {
        val prefs = context.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val sysSupported = hasSystemSoundSupport()
        isSystemSoundEnabled = sysSupported && prefs.getBoolean(PREF_REC_SYSTEM_SOUND, sysSupported)
        isMicEnabled = prefs.getBoolean(PREF_REC_MIC_SOUND, true)
    }

    private fun saveTogglePrefs(context: Context) {
        val prefs = context.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(PREF_REC_SYSTEM_SOUND, isSystemSoundEnabled)
            .putBoolean(PREF_REC_MIC_SOUND, isMicEnabled)
            .apply()
    }

    fun onMediaProjectionGranted(context: Context, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            pendingProjectionResultCode = resultCode
            pendingProjectionData = data
            val startTriggered = beginRecordingInternal(context.applicationContext ?: context)
            if (!startTriggered) {
                mainHandler.post { uiRefreshCallback?.invoke() }
            }
        } else {
            mainHandler.post {
                Toast.makeText(
                    context,
                    "System audio capture permission denied",
                    Toast.LENGTH_SHORT
                ).show()
                uiRefreshCallback?.invoke()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    fun openWindow(
        context: Context,
        manager: FloatingWindowManager,
        accentColor: Int,
        onEnsureFgsForAudio: ((needsProjection: Boolean, needsMic: Boolean) -> Unit)? = null
    ): FloatingWindowManager.ManagedWindow? {
        loadPrefs(context)
        if (onEnsureFgsForAudio != null) {
            foregroundUpgradeCallback = { _, needsProj, needsMic ->
                onEnsureFgsForAudio(needsProj, needsMic)
            }
        }

        return manager.openOrFocusWindow(
            windowId = WINDOW_ID,
            title = "MP3 Audio Recorder",
            accentColor = accentColor,
            iconRes = android.R.drawable.ic_btn_speak_now,
            requiresTextInput = false
        ) { _ ->
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#161822"))
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 12f))
            }

            // Timer & Live Status Card
            val statusCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(context, 12f), dp(context, 12f), dp(context, 12f), dp(context, 12f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(context, 12f).toFloat()
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(dp(context, 1f), Color.argb(95, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 10f)
                }
            }

            val tvTimer = TextView(context).apply {
                tag = "fw_audio_recorder_timer"
                text = "00:00"
                textSize = 32f
                typeface = android.graphics.Typeface.MONOSPACE
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }

            val tvStatus = TextView(context).apply {
                tag = "fw_audio_recorder_status"
                text = "Ready • Stereo 44.1 kHz 192 kbps MP3"
                textSize = 12f
                setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                setTextColor(accentColor)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(context, 4f)
                }
            }

            val tvSourceBadge = TextView(context).apply {
                tag = "fw_audio_recorder_source_badge"
                textSize = 11f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setPadding(dp(context, 8f), dp(context, 4f), dp(context, 8f), dp(context, 4f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(context, 8f).toFloat()
                    setColor(Color.parseColor("#0F172A"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(context, 6f)
                }
            }

            statusCard.addView(tvTimer)
            statusCard.addView(tvStatus)
            statusCard.addView(tvSourceBadge)

            // Source Toggles Card
            val togglesCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(context, 10f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(context, 10f).toFloat()
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(1, Color.argb(65, 148, 163, 184))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 10f)
                }
            }

            val switchSystem = Switch(context).apply {
                tag = "fw_rec_toggle_system"
                text = if (hasSystemSoundSupport()) {
                    "🔊 System Sound (Lossless PCM)"
                } else {
                    "🔊 System Sound (Android 10+)"
                }
                textSize = 12.5f
                setTextColor(Color.WHITE)
                isEnabled = hasSystemSoundSupport()
                isChecked = isSystemSoundEnabled
                setPadding(dp(context, 4f), dp(context, 6f), dp(context, 4f), dp(context, 6f))
            }

            val switchMic = Switch(context).apply {
                tag = "fw_rec_toggle_mic"
                text = "🎙️ Microphone Sound"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                isChecked = isMicEnabled
                setPadding(dp(context, 4f), dp(context, 6f), dp(context, 4f), dp(context, 6f))
            }

            togglesCard.addView(switchSystem)
            togglesCard.addView(switchMic)

            // Controls Row: 4 equal-size buttons (Start | Pause | Save | Delete)
            val controlsRow = LinearLayout(context).apply {
                tag = "fw_rec_controls_row"
                orientation = LinearLayout.HORIZONTAL
                weightSum = 4f
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val btnHeightPx = dp(context, 42f)
            val btnPadH = dp(context, 4f)
            val btnPadV = dp(context, 8f)
            val btnGapPx = dp(context, 5f)

            fun makeControlButton(
                label: String,
                btnTag: String,
                bgColor: Int,
                textColor: Int,
                addEndMargin: Boolean
            ): TextView {
                return TextView(context).apply {
                    tag = btnTag
                    text = label
                    textSize = 12f
                    maxLines = 1
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    setTextColor(textColor)
                    gravity = Gravity.CENTER
                    setPadding(btnPadH, btnPadV, btnPadH, btnPadV)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(context, 10f).toFloat()
                        setColor(bgColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        btnHeightPx,
                        1f
                    ).apply {
                        if (addEndMargin) marginEnd = btnGapPx
                    }
                }
            }

            val btnStart = makeControlButton("Start", "fw_rec_btn_start", accentColor, Color.BLACK, addEndMargin = true)
            val btnPause = makeControlButton("Pause", "fw_rec_btn_pause", Color.parseColor("#334155"), Color.WHITE, addEndMargin = true)
            val btnSave = makeControlButton("Save", "fw_rec_btn_save", Color.parseColor("#10B981"), Color.BLACK, addEndMargin = true)
            val btnDelete = makeControlButton("Delete", "fw_rec_btn_delete", Color.parseColor("#EF4444"), Color.WHITE, addEndMargin = false)

            controlsRow.addView(btnStart)
            controlsRow.addView(btnPause)
            controlsRow.addView(btnSave)
            controlsRow.addView(btnDelete)

            fun styleControlBtn(btn: TextView, enabled: Boolean, activeBg: Int, activeFg: Int) {
                btn.isEnabled = enabled
                btn.alpha = if (enabled) 1f else 0.42f
                (btn.background as? GradientDrawable)?.setColor(
                    if (enabled) activeBg else Color.parseColor("#1E293B")
                )
                btn.setTextColor(if (enabled) activeFg else Color.parseColor("#64748B"))
            }

            fun updateUi() {
                val elapsedSecs = getElapsedMs() / 1000L
                tvTimer.text = formatDurationSeconds(elapsedSecs)
                switchSystem.isChecked = isSystemSoundEnabled
                switchMic.isChecked = isMicEnabled

                val sourceText = when {
                    isSystemSoundEnabled && isMicEnabled -> "🔊 System + 🎙️ Mic (44.1 kHz Stereo)"
                    isSystemSoundEnabled -> "🔊 System Sound Only (44.1 kHz Stereo)"
                    isMicEnabled -> "🎙️ Microphone Only (44.1 kHz Stereo)"
                    else -> "⚠ Select at least one audio source"
                }
                tvSourceBadge.text = sourceText

                when (state) {
                    RecorderState.IDLE -> {
                        tvStatus.text = if (isConvertingToMp3) {
                            "Encoding 192 kbps 44.1 kHz Stereo MP3..."
                        } else {
                            lastSavedMessage ?: "Ready • Studio 44.1 kHz 192 kbps MP3"
                        }
                        tvStatus.setTextColor(accentColor)
                        styleControlBtn(btnStart, !isConvertingToMp3, accentColor, Color.BLACK)
                        btnPause.text = "Pause"
                        styleControlBtn(btnPause, false, Color.parseColor("#334155"), Color.WHITE)
                        styleControlBtn(btnSave, false, Color.parseColor("#10B981"), Color.BLACK)
                        styleControlBtn(btnDelete, tempPcmFile != null && !isConvertingToMp3, Color.parseColor("#EF4444"), Color.WHITE)
                    }
                    RecorderState.RECORDING -> {
                        tvStatus.text = "● Recording 44.1 kHz Stereo PCM..."
                        tvStatus.setTextColor(Color.parseColor("#F87171"))
                        styleControlBtn(btnStart, false, accentColor, Color.BLACK)
                        btnPause.text = "Pause"
                        styleControlBtn(btnPause, true, Color.parseColor("#F59E0B"), Color.BLACK)
                        styleControlBtn(btnSave, true, Color.parseColor("#10B981"), Color.BLACK)
                        styleControlBtn(btnDelete, true, Color.parseColor("#EF4444"), Color.WHITE)
                    }
                    RecorderState.PAUSED -> {
                        tvStatus.text = "⏸ Paused • Tap Resume, Save, or Delete"
                        tvStatus.setTextColor(Color.parseColor("#FBBF24"))
                        styleControlBtn(btnStart, false, accentColor, Color.BLACK)
                        btnPause.text = "Resume"
                        styleControlBtn(btnPause, true, accentColor, Color.BLACK)
                        styleControlBtn(btnSave, true, Color.parseColor("#10B981"), Color.BLACK)
                        styleControlBtn(btnDelete, true, Color.parseColor("#EF4444"), Color.WHITE)
                    }
                }
            }

            uiRefreshCallback = { updateUi() }

            switchSystem.setOnCheckedChangeListener { _, checked ->
                if (checked && !hasSystemSoundSupport()) {
                    switchSystem.isChecked = false
                    Toast.makeText(context, "System sound requires Android 10+", Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                isSystemSoundEnabled = checked
                saveTogglePrefs(context)
                if (checked && state != RecorderState.IDLE && !hasActiveProjection()) {
                    requestSystemCaptureConsent(context)
                }
                updateUi()
            }

            switchMic.setOnCheckedChangeListener { _, checked ->
                isMicEnabled = checked
                saveTogglePrefs(context)
                if (checked && !hasMicPermission(context)) {
                    requestMicPermission(context) { granted ->
                        if (!granted) {
                            isMicEnabled = false
                            saveTogglePrefs(context)
                        }
                        mainHandler.post { updateUi() }
                    }
                }
                updateUi()
            }

            btnStart.setOnClickListener {
                startRecording(context)
                updateUi()
            }

            btnPause.setOnClickListener {
                togglePauseResume()
                updateUi()
            }

            btnSave.setOnClickListener {
                saveAndStop(context) {
                    mainHandler.post { updateUi() }
                }
                updateUi()
            }

            btnDelete.setOnClickListener {
                deleteRecording(context)
                updateUi()
            }

            container.addView(statusCard)
            container.addView(togglesCard)
            container.addView(controlsRow)

            updateUi()
            if (state == RecorderState.RECORDING) {
                mainHandler.removeCallbacks(tickerRunnable)
                mainHandler.postDelayed(tickerRunnable, 250L)
            }
            val onClose: () -> Unit = {
                uiRefreshCallback = null
                mainHandler.removeCallbacks(tickerRunnable)
            }
            container to onClose
        }
    }

    fun hasMicPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestMicPermission(context: Context, callback: (Boolean) -> Unit) {
        MediaPermissionActivity.launchPermissionPrompt(
            context = context,
            permissions = arrayOf(Manifest.permission.RECORD_AUDIO),
            onResult = callback
        )
    }

    private fun requestSystemCaptureConsent(context: Context) {
        val customLauncher = projectionPromptLauncher
        if (customLauncher != null) {
            customLauncher(context, isMicEnabled)
            return
        }
        val intent = Intent(context, ScreenRecordPermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(ScreenRecordPermissionActivity.EXTRA_PURPOSE, PURPOSE_AUDIO_CAPTURE)
            putExtra(ScreenRecordPermissionActivity.EXTRA_REQUEST_MIC, isMicEnabled)
        }
        context.startActivity(intent)
    }

    fun startRecording(context: Context): Boolean {
        if (state != RecorderState.IDLE) return true
        if (!isSystemSoundEnabled && !isMicEnabled) {
            Toast.makeText(
                context,
                "Enable System Sound or Microphone first",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        if (isSystemSoundEnabled && !hasSystemSoundSupport()) {
            isSystemSoundEnabled = false
        }

        val appCtx = context.applicationContext ?: context
        if (isMicEnabled && !testModeNoHardwareCapture && !hasMicPermission(appCtx)) {
            requestMicPermission(appCtx) { granted ->
                if (granted) {
                    mainHandler.post { startRecordingAfterMicCheck(appCtx) }
                } else {
                    mainHandler.post {
                        Toast.makeText(
                            appCtx,
                            "Microphone permission denied",
                            Toast.LENGTH_SHORT
                        ).show()
                        uiRefreshCallback?.invoke()
                    }
                }
            }
            return false
        }
        return startRecordingAfterMicCheck(appCtx)
    }

    private fun startRecordingAfterMicCheck(context: Context): Boolean {
        if (isSystemSoundEnabled && !hasActiveProjection() && !testModeNoHardwareCapture) {
            requestSystemCaptureConsent(context)
            return false
        }
        return beginRecordingInternal(context)
    }

    private fun beginRecordingInternal(context: Context): Boolean {
        if (state != RecorderState.IDLE) return true
        if (!isSystemSoundEnabled && !isMicEnabled) return false

        lastSavedMessage = null
        recordedFramesCount = 0L
        activeSampleRate = PREFERRED_SAMPLE_RATE

        if (!testModeNoHardwareCapture) {
            foregroundUpgradeCallback?.invoke(context, isSystemSoundEnabled, isMicEnabled)
        }

        val cacheDir = File(context.cacheDir, "mp3_temp").apply { mkdirs() }
        val pcmFile = File(cacheDir, "rec_${System.currentTimeMillis()}.pcm")
        tempPcmFile = pcmFile

        if (testModeNoHardwareCapture) {
            state = RecorderState.RECORDING
            mainHandler.removeCallbacks(tickerRunnable)
            mainHandler.post(tickerRunnable)
            return true
        }

        val projectionObj = if (isSystemSoundEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ensureMediaProjection(context)
        } else {
            null
        }

        if (isSystemSoundEnabled && projectionObj == null) {
            Toast.makeText(context, "Unable to initialize System Sound capture", Toast.LENGTH_SHORT).show()
            if (!isMicEnabled) {
                runCatching { pcmFile.delete() }
                tempPcmFile = null
                return false
            }
        }

        state = RecorderState.RECORDING
        isCaptureThreadRunning = true
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.post(tickerRunnable)

        captureThread = thread(start = true, name = "SmartDotPcmCapture") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            runCaptureLoop(context, projectionObj, pcmFile)
        }
        return true
    }

    private fun ensureMediaProjection(context: Context): MediaProjection? {
        mediaProjection?.let { return it }
        val data = pendingProjectionData ?: return null
        if (pendingProjectionResultCode != Activity.RESULT_OK) return null
        return runCatching {
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mgr.getMediaProjection(pendingProjectionResultCode, data)?.also { proj ->
                proj.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        mediaProjection = null
                    }
                }, mainHandler)
                mediaProjection = proj
            }
        }.onFailure { e ->
            Log.e("FloatingAudioRecorder", "Failed obtaining MediaProjection", e)
            pendingProjectionData = null
            pendingProjectionResultCode = Activity.RESULT_CANCELED
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun createSystemAudioRecord(projection: MediaProjection): AudioRecord? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                PREFERRED_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return null
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(PREFERRED_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(max(minBuf * 8, PCM_BUFFER_BYTES))
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record
            } else {
                runCatching { record.release() }
                null
            }
        }.onFailure { e ->
            Log.w("FloatingAudioRecorder", "System AudioRecord init failed at $PREFERRED_SAMPLE_RATE Hz", e)
        }.getOrNull()
    }

    private data class MicCaptureHandle(
        val record: AudioRecord,
        val channelCount: Int,
        val sampleRate: Int
    )

    @SuppressLint("MissingPermission")
    private fun createMicAudioRecord(context: Context): MicCaptureHandle? {
        if (!hasMicPermission(context)) return null
        val sources = listOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        val masks = listOf(
            AudioFormat.CHANNEL_IN_STEREO to 2,
            AudioFormat.CHANNEL_IN_MONO to 1
        )
        for ((mask, chCount) in masks) {
            val minBuf = AudioRecord.getMinBufferSize(
                PREFERRED_SAMPLE_RATE,
                mask,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) continue
            val bufBytes = max(minBuf * 8, PCM_BUFFER_BYTES)
            for (src in sources) {
                val candidate = runCatching {
                    AudioRecord(
                        src,
                        PREFERRED_SAMPLE_RATE,
                        mask,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes
                    )
                }.getOrNull()
                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return MicCaptureHandle(candidate, chCount, PREFERRED_SAMPLE_RATE)
                }
                runCatching { candidate?.release() }
            }
        }
        Log.w("FloatingAudioRecorder", "Mic AudioRecord init failed at $PREFERRED_SAMPLE_RATE Hz")
        return null
    }

    /**
     * Stage 1: Streams pure 44100 Hz Stereo 16-bit LE raw PCM directly to [outPcmFile] via
     * 64 KB BufferedOutputStream — zero real-time MP3 encoding CPU contention.
     */
    private fun runCaptureLoop(context: Context, projection: MediaProjection?, outPcmFile: File) {
        var sysRecord: AudioRecord? = null
        var micHandle: MicCaptureHandle? = null
        var pcmStream: BufferedOutputStream? = null

        try {
            if (isSystemSoundEnabled && projection != null) {
                sysRecord = createSystemAudioRecord(projection)
                sysRecord?.startRecording()
            }
            if (isMicEnabled) {
                micHandle = createMicAudioRecord(context)
                micHandle?.record?.startRecording()
            }
            activeSampleRate = PREFERRED_SAMPLE_RATE
            mainHandler.post { uiRefreshCallback?.invoke() }

            if (sysRecord == null && micHandle == null) {
                Log.e("FloatingAudioRecorder", "Neither system nor mic AudioRecord could start")
                mainHandler.post {
                    state = RecorderState.IDLE
                    isCaptureThreadRunning = false
                    Toast.makeText(context, "Unable to open audio capture", Toast.LENGTH_SHORT).show()
                    uiRefreshCallback?.invoke()
                }
                return
            }

            pcmStream = BufferedOutputStream(FileOutputStream(outPcmFile), PCM_BUFFER_BYTES)

            val sysBuf = ShortArray(FRAME_SHORTS_STEREO)
            val micBuf = ShortArray(FRAME_SHORTS_STEREO)
            var outByteBuf = ByteArray(FRAME_SHORTS_STEREO * 2)

            while (isCaptureThreadRunning) {
                val wantSystem = isSystemSoundEnabled
                val wantMic = isMicEnabled

                if (wantMic && micHandle == null && hasMicPermission(context)) {
                    micHandle = createMicAudioRecord(context)
                    micHandle?.record?.startRecording()
                } else if (!wantMic && micHandle != null) {
                    runCatching { micHandle?.record?.stop() }
                    runCatching { micHandle?.record?.release() }
                    micHandle = null
                }

                if (wantSystem && sysRecord == null && projection != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    sysRecord = createSystemAudioRecord(projection)
                    sysRecord?.startRecording()
                } else if (!wantSystem && sysRecord != null) {
                    runCatching { sysRecord?.stop() }
                    runCatching { sysRecord?.release() }
                    sysRecord = null
                }

                val sysRead = if (sysRecord != null) {
                    sysRecord.read(sysBuf, 0, FRAME_SHORTS_STEREO, AudioRecord.READ_BLOCKING).coerceAtLeast(0)
                } else {
                    0
                }
                val activeMic = micHandle
                val micTargetShorts = if (activeMic != null) {
                    if (sysRecord != null && sysRead > 0) {
                        (sysRead / CHANNELS) * activeMic.channelCount
                    } else {
                        FRAME_SAMPLES * activeMic.channelCount
                    }
                } else {
                    0
                }
                val micRead = if (activeMic != null && micTargetShorts > 0) {
                    val readMode = if (sysRecord != null) AudioRecord.READ_NON_BLOCKING else AudioRecord.READ_BLOCKING
                    activeMic.record.read(micBuf, 0, micTargetShorts.coerceAtMost(micBuf.size), readMode).coerceAtLeast(0)
                } else {
                    0
                }

                if (state == RecorderState.PAUSED) {
                    if (sysRead == 0 && micRead == 0) {
                        Thread.sleep(20L)
                    }
                    continue
                }

                val validSys = if (wantSystem && sysRead > 0) sysBuf else null
                val validMic = if (wantMic && micRead > 0) micBuf else null
                val pcmStereo = AudioGainMixer.mixStereoPcm(
                    systemPcm = validSys,
                    systemShortCount = if (validSys != null) sysRead else 0,
                    systemChannels = CHANNELS,
                    micPcm = validMic,
                    micShortCount = if (validMic != null) micRead else 0,
                    micChannels = activeMic?.channelCount ?: 1,
                    systemGain = 1.0f,
                    micGain = 1.0f
                )

                if (pcmStereo.isNotEmpty()) {
                    val neededBytes = pcmStereo.size * 2
                    if (outByteBuf.size < neededBytes) {
                        outByteBuf = ByteArray(neededBytes)
                    }
                    for (i in pcmStereo.indices) {
                        val s = pcmStereo[i].toInt()
                        val base = i * 2
                        outByteBuf[base] = (s and 0xFF).toByte()
                        outByteBuf[base + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    pcmStream.write(outByteBuf, 0, neededBytes)
                    recordedFramesCount += pcmStereo.size / CHANNELS
                } else {
                    Thread.sleep(10L)
                }
            }
            pcmStream.flush()
        } catch (e: Exception) {
            Log.e("FloatingAudioRecorder", "Error during raw PCM capture loop", e)
        } finally {
            runCatching { sysRecord?.stop() }
            runCatching { sysRecord?.release() }
            runCatching { micHandle?.record?.stop() }
            runCatching { micHandle?.record?.release() }
            runCatching { pcmStream?.flush() }
            runCatching { pcmStream?.close() }
        }
    }

    /**
     * Stage 2: Converts a clean 44.1 kHz Stereo 16-bit LE `.pcm` file into a 192 kbps 44.1 kHz Stereo `.mp3`
     * by feeding interleaved stereo ShortArray frames and flushing via finish(). Applies smooth soft-knee
     * limiting whenever [gain] > 1.0f.
     */
    /**
     * Converts raw 44.1 kHz Stereo 16-bit LE PCM to clean hardware AAC inside an `.m4a` MP4 container
     * via [MediaCodec] + [MediaMuxer], completely eliminating choppy/robotic encoding artifacts.
     */
    internal fun convertPcmFileToAacM4a(
        pcmFile: File,
        m4aFile: File,
        sampleRate: Int = PREFERRED_SAMPLE_RATE,
        bitrateKbps: Int = BITRATE_KBPS,
        channels: Int = CHANNELS,
        gain: Float = 1.0f
    ): Boolean {
        if (!pcmFile.exists() || pcmFile.length() <= 0L) return false
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        return try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM_BUFFER_BYTES)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                it.start()
            }
            muxer = MediaMuxer(m4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()
            val bytesPerSampleFrame = channels * 2
            val chunkBytes = 4096 * bytesPerSampleFrame
            val rawReadBuf = ByteArray(chunkBytes)
            val applySoftKnee = gain > 1.0f
            var inputDone = false
            var outputDone = false
            var trackIndex = -1
            var totalSamplesFed = 0L

            BufferedInputStream(FileInputStream(pcmFile), PCM_BUFFER_BYTES).use { input ->
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf: ByteBuffer? = codec.getInputBuffer(inIdx)
                            inBuf?.clear()
                            val maxRead = minOf(rawReadBuf.size, inBuf?.capacity() ?: rawReadBuf.size)
                            val read = input.read(rawReadBuf, 0, maxRead)
                            if (read <= 0) {
                                val eosPts = (totalSamplesFed * 1_000_000L) / sampleRate
                                codec.queueInputBuffer(inIdx, 0, 0, eosPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                if (gain != 1.0f) {
                                    val shorts = read / 2
                                    for (i in 0 until shorts) {
                                        val lo = rawReadBuf[i * 2].toInt() and 0xFF
                                        val hi = rawReadBuf[i * 2 + 1].toInt()
                                        val rawSample = ((hi shl 8) or lo).toShort()
                                        val normalized = (rawSample.toFloat() / 32768.0f) * gain
                                        val limited = AudioGainMixer.softClipNormalized(normalized, applySoftKnee = applySoftKnee)
                                        val clamped = (limited * 32767.0f).roundToInt().coerceIn(-32768, 32767)
                                        rawReadBuf[i * 2] = (clamped and 0xFF).toByte()
                                        rawReadBuf[i * 2 + 1] = ((clamped ushr 8) and 0xFF).toByte()
                                    }
                                }
                                inBuf?.put(rawReadBuf, 0, read)
                                val ptsUs = (totalSamplesFed * 1_000_000L) / sampleRate
                                totalSamplesFed += (read / bytesPerSampleFrame).toLong()
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0) {
                                if (!muxerStarted) {
                                    trackIndex = muxer.addTrack(codec.outputFormat)
                                    muxer.start()
                                    muxerStarted = true
                                }
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            m4aFile.exists() && m4aFile.length() > 0L
        } catch (e: Exception) {
            Log.w("FloatingAudioRecorder", "Hardware AAC encoding unavailable or failed", e)
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    /**
     * Stage 2: Converts a clean 44.1 kHz Stereo 16-bit LE `.pcm` file into a 192 kbps 44.1 kHz Stereo `.mp3`
     * by feeding interleaved stereo ShortArray frames and flushing via finish(). Applies smooth soft-knee
     * limiting whenever [gain] > 1.0f.
     */
    internal fun convertPcmFileToMp3(
        pcmFile: File,
        mp3File: File,
        sampleRate: Int = PREFERRED_SAMPLE_RATE,
        bitrateKbps: Int = BITRATE_KBPS,
        channels: Int = CHANNELS,
        gain: Float = 1.0f
    ): Boolean {
        if (!pcmFile.exists() || pcmFile.length() <= 0L) return false
        return runCatching {
            val chunkShorts = FRAME_SAMPLES * channels
            val byteBuf = ByteArray(chunkShorts * 2)
            val shortBuf = ShortArray(chunkShorts)
            BufferedInputStream(FileInputStream(pcmFile), PCM_BUFFER_BYTES).use { input ->
                BufferedOutputStream(FileOutputStream(mp3File), PCM_BUFFER_BYTES).use { out ->
                    val encoder = Mp3AudioEncoder(
                        outputStream = out,
                        sampleRate = sampleRate,
                        bitrateKbps = bitrateKbps,
                        channels = channels
                    )
                    val applySoftKnee = gain > 1.0f
                    while (true) {
                        var totalRead = 0
                        while (totalRead < byteBuf.size) {
                            val r = input.read(byteBuf, totalRead, byteBuf.size - totalRead)
                            if (r <= 0) break
                            totalRead += r
                        }
                        if (totalRead <= 0) break
                        val pairs = totalRead / 2
                        for (i in 0 until pairs) {
                            val lo = byteBuf[i * 2].toInt() and 0xFF
                            val hi = byteBuf[i * 2 + 1].toInt()
                            val rawSample = ((hi shl 8) or lo).toShort()
                            shortBuf[i] = if (gain != 1.0f) {
                                val normalized = (rawSample.toFloat() / 32768.0f) * gain
                                val limited = AudioGainMixer.softClipNormalized(normalized, applySoftKnee = applySoftKnee)
                                (limited * 32767.0f).roundToInt().coerceIn(-32768, 32767).toShort()
                            } else {
                                rawSample
                            }
                        }
                        if (pairs > 0) {
                            encoder.writePcm(shortBuf, pairs)
                        }
                        if (totalRead < byteBuf.size) break
                    }
                    encoder.finish()
                    out.flush()
                }
            }
            mp3File.exists() && mp3File.length() > 0L
        }.onFailure { e ->
            Log.e("FloatingAudioRecorder", "Error converting PCM to MP3", e)
        }.getOrDefault(false)
    }

    fun togglePauseResume() {
        when (state) {
            RecorderState.RECORDING -> {
                state = RecorderState.PAUSED
                mainHandler.removeCallbacks(tickerRunnable)
                mainHandler.post { uiRefreshCallback?.invoke() }
            }
            RecorderState.PAUSED -> {
                state = RecorderState.RECORDING
                mainHandler.removeCallbacks(tickerRunnable)
                mainHandler.post(tickerRunnable)
            }
            RecorderState.IDLE -> Unit
        }
    }

    private fun stopAndReleaseMediaProjectionImmediate() {
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        pendingProjectionData = null
        pendingProjectionResultCode = Activity.RESULT_CANCELED
    }

    @JvmStatic
    fun releaseProjectionIfIdle(context: Context? = null) {
        if (state == RecorderState.IDLE && !isCaptureThreadRunning) {
            stopAndReleaseMediaProjectionImmediate()
            if (context != null) {
                foregroundUpgradeCallback?.invoke(context, false, false)
            }
        }
    }

    fun deleteRecording(context: Context) {
        isCaptureThreadRunning = false
        state = RecorderState.IDLE
        mainHandler.removeCallbacks(tickerRunnable)
        stopAndReleaseMediaProjectionImmediate()
        foregroundUpgradeCallback?.invoke(context, false, false)
        val threadToJoin = captureThread
        captureThread = null
        val sourcePcm = tempPcmFile
        tempPcmFile = null
        recordedFramesCount = 0L
        lastSavedMessage = "Recording deleted"
        ioScope.launch {
            runCatching { threadToJoin?.join(1500L) }
            if (sourcePcm != null) {
                runCatching { sourcePcm.delete() }
            }
        }
        Toast.makeText(context, "Recording deleted", Toast.LENGTH_SHORT).show()
        mainHandler.post { uiRefreshCallback?.invoke() }
    }

    fun saveAndStop(context: Context, onSaved: ((Uri?) -> Unit)? = null) {
        if (state == RecorderState.IDLE && tempPcmFile == null) {
            stopAndReleaseMediaProjectionImmediate()
            foregroundUpgradeCallback?.invoke(context, false, false)
            onSaved?.invoke(null)
            return
        }
        val appCtx = context.applicationContext ?: context
        state = RecorderState.IDLE
        isCaptureThreadRunning = false
        stopAndReleaseMediaProjectionImmediate()
        foregroundUpgradeCallback?.invoke(appCtx, false, false)
        isConvertingToMp3 = true
        mainHandler.removeCallbacks(tickerRunnable)

        val threadToJoin = captureThread
        captureThread = null
        val sourcePcm = tempPcmFile
        tempPcmFile = null
        val convertGain = if (isSystemSoundEnabled && !isMicEnabled) AudioGainMixer.SYSTEM_GAIN_BOOST else 1.0f

        ioScope.launch {
            runCatching { threadToJoin?.join(2500L) }
            val cacheDir = File(appCtx.cacheDir, "mp3_temp").apply { mkdirs() }
            val tempM4a = File(cacheDir, "conv_${System.currentTimeMillis()}.m4a")
            val tempMp3 = File(cacheDir, "conv_${System.currentTimeMillis()}.mp3")
            val savedUri = try {
                if (sourcePcm != null && sourcePcm.exists() && sourcePcm.length() > 0L) {
                    val encodedM4a = convertPcmFileToAacM4a(
                        pcmFile = sourcePcm,
                        m4aFile = tempM4a,
                        sampleRate = PREFERRED_SAMPLE_RATE,
                        bitrateKbps = BITRATE_KBPS,
                        channels = CHANNELS,
                        gain = convertGain
                    )
                    if (encodedM4a) {
                        persistAudioToMusicSmartShortcuts(
                            context = appCtx,
                            tempFile = tempM4a,
                            displayName = buildOutputFileName(extension = ".m4a"),
                            mimeType = "audio/mp4"
                        )
                    } else if (convertPcmFileToMp3(
                            pcmFile = sourcePcm,
                            mp3File = tempMp3,
                            sampleRate = PREFERRED_SAMPLE_RATE,
                            bitrateKbps = BITRATE_KBPS,
                            channels = CHANNELS,
                            gain = convertGain
                        )
                    ) {
                        persistMp3ToMusicSmartShortcuts(appCtx, tempMp3)
                    } else {
                        null
                    }
                } else if (testModeNoHardwareCapture) {
                    val silentStereo = ShortArray(FRAME_SHORTS_STEREO)
                    val bytes = Mp3AudioEncoder.encodeSamplesToByteArray(
                        samples = silentStereo,
                        sampleRate = PREFERRED_SAMPLE_RATE,
                        bitrateKbps = BITRATE_KBPS,
                        channels = CHANNELS
                    )
                    tempMp3.writeBytes(bytes)
                    persistMp3ToMusicSmartShortcuts(appCtx, tempMp3)
                } else {
                    null
                }
            } finally {
                if (sourcePcm != null) {
                    runCatching { sourcePcm.delete() }
                }
                runCatching { tempM4a.delete() }
                runCatching { tempMp3.delete() }
            }

            isConvertingToMp3 = false
            FloatingGalleryMusicHelper.cachedAudioTracks = null
            FloatingGalleryMusicHelper.cachedAllFiles = null

            val fileNameMsg = if (savedUri != null) {
                "Saved Audio in Music/SmartShortcuts"
            } else {
                "Unable to save audio recording"
            }
            lastSavedMessage = fileNameMsg
            mainHandler.post {
                Toast.makeText(appCtx, fileNameMsg, Toast.LENGTH_LONG).show()
                uiRefreshCallback?.invoke()
                onSaved?.invoke(savedUri)
            }
        }
    }

    internal fun buildOutputFileName(
        timestampMs: Long = System.currentTimeMillis(),
        extension: String = ".mp3"
    ): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))
        return "SmartDot_Audio_$stamp$extension"
    }

    internal fun persistMp3ToMusicSmartShortcuts(context: Context, tempFile: File): Uri? =
        persistAudioToMusicSmartShortcuts(
            context = context,
            tempFile = tempFile,
            displayName = buildOutputFileName(),
            mimeType = "audio/mpeg"
        )

    internal fun persistAudioToMusicSmartShortcuts(
        context: Context,
        tempFile: File,
        displayName: String = buildOutputFileName(extension = ".m4a"),
        mimeType: String = "audio/mp4"
    ): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/SmartShortcuts"
                )
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val inserted = runCatching {
                resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: return saveToAppFallbackDir(context, tempFile, displayName)

            val copied = runCatching {
                resolver.openOutputStream(inserted)?.use { out ->
                    FileInputStream(tempFile).use { input ->
                        input.copyTo(out)
                    }
                } != null
            }.getOrDefault(false)

            return if (copied) {
                runCatching {
                    val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                    resolver.update(inserted, done, null, null)
                }
                inserted
            } else {
                runCatching { resolver.delete(inserted, null, null) }
                saveToAppFallbackDir(context, tempFile, displayName)
            }
        } else {
            @Suppress("DEPRECATION")
            val musicRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            val targetDir = File(musicRoot, "SmartShortcuts")
            if (targetDir.exists() || targetDir.mkdirs()) {
                val dest = File(targetDir, displayName)
                val ok = runCatching {
                    FileInputStream(tempFile).use { input ->
                        FileOutputStream(dest).use { out ->
                            input.copyTo(out)
                        }
                    }
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(dest.absolutePath),
                        arrayOf("audio/mpeg"),
                        null
                    )
                    true
                }.getOrDefault(false)
                if (ok) return Uri.fromFile(dest)
            }
            return saveToAppFallbackDir(context, tempFile, displayName)
        }
    }

    private fun saveToAppFallbackDir(context: Context, tempFile: File, displayName: String): Uri? {
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "SmartShortcuts"
        ).apply { mkdirs() }
        val dest = File(dir, displayName)
        return runCatching {
            FileInputStream(tempFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out)
                }
            }
            Uri.fromFile(dest)
        }.getOrNull()
    }

    fun release(context: Context) {
        isCaptureThreadRunning = false
        mainHandler.removeCallbacks(tickerRunnable)
        uiRefreshCallback = null
        if (state != RecorderState.IDLE) {
            saveAndStop(context)
        }
        runCatching { captureThread?.join(1000L) }
        captureThread = null
        tempPcmFile?.let { runCatching { it.delete() } }
        tempPcmFile = null
        stopAndReleaseMediaProjectionImmediate()
        projectionPromptLauncher = null
        foregroundUpgradeCallback = null
        state = RecorderState.IDLE
        isConvertingToMp3 = false
        recordedFramesCount = 0L
    }
}
