package com.imbroly.reclip.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.imbroly.reclip.util.LangManager
import com.imbroly.reclip.util.OverlayHelper
import com.imbroly.reclip.util.PrefsManager
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class ReplayService : Service() {

    companion object {
        const val ACTION_START = "com.imbroly.reclip.REPLAY_START"
        const val ACTION_REFRESH_UI = "com.imbroly.reclip.REPLAY_REFRESH_UI"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val CHANNEL_ID = "reclip_replay_channel"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private data class EncodedChunk(
        val data: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int
    )

    private lateinit var wm: WindowManager
    private lateinit var prefs: PrefsManager
    private lateinit var pillView: LinearLayout
    private lateinit var clipBtn: TextView
    private lateinit var arrowBtn: TextView
    private lateinit var pillParams: WindowManager.LayoutParams

    private var dropdownView: LinearLayout? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoCloseMenuRunnable = Runnable { closeDropdown() }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoCodec: MediaCodec? = null
    private var videoFormat: MediaFormat? = null
    private var audioCodec: MediaCodec? = null
    private var audioFormat: MediaFormat? = null

    private val ringLock = Any()
    private val videoRing = ArrayDeque<EncodedChunk>()
    private val audioRing = ArrayDeque<EncodedChunk>()
    private val encoderExecutor = Executors.newFixedThreadPool(3)
    @Volatile
    private var recordingActive = false

    private val durations = listOf(10, 15, 20, 30, 45, 60, 120)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = PrefsManager(this)
        startForegroundNotification()
        createPillBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REFRESH_UI -> {
                applyBubbleOpacity()
                trimRingBuffers()
            }
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (code == Activity.RESULT_OK && data != null && !recordingActive) {
                    startCapture(code, data)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        closeDropdown()
        if (::pillView.isInitialized) {
            pillView.post {
                val (cx, cy) = OverlayHelper.clampToScreen(
                    this, pillParams.x, pillParams.y,
                    pillView.width.coerceAtLeast(100),
                    pillView.height.coerceAtLeast(60)
                )
                pillParams.x = cx
                pillParams.y = cy
                try { wm.updateViewLayout(pillView, pillParams) } catch (_: Throwable) {}
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        recordingActive = false
        closeDropdown()
        try { virtualDisplay?.release() } catch (_: Throwable) {}
        try { videoCodec?.stop(); videoCodec?.release() } catch (_: Throwable) {}
        try { audioCodec?.stop(); audioCodec?.release() } catch (_: Throwable) {}
        try { mediaProjection?.stop() } catch (_: Throwable) {}
        encoderExecutor.shutdownNow()
        try { if (::pillView.isInitialized) wm.removeView(pillView) } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "ReClip Instant Replay", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ReClip Active")
            .setContentText("Instant Replay buffering (${prefs.clipDurationSec}s)")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        startForeground(201, notif)
    }

    private fun createPillBubble() {
        val density = resources.displayMetrics.density
        pillView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26 * density
                setColor(Color.parseColor("#E6101820"))
                setStroke((2 * density).toInt(), Color.parseColor("#00E676"))
            }
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        }

        clipBtn = TextView(this).apply {
            text = "▶"
            setTextColor(Color.parseColor("#00E676"))
            textSize = 16f
            gravity = Gravity.CENTER
            val sz = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams((1 * density).toInt(), (24 * density).toInt()).apply {
                marginStart = (2 * density).toInt()
                marginEnd = (2 * density).toInt()
            }
        }

        arrowBtn = TextView(this).apply {
            text = "▾"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams((28 * density).toInt(), (40 * density).toInt())
        }

        pillView.addView(clipBtn)
        pillView.addView(divider)
        pillView.addView(arrowBtn)

        pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (20 * density).toInt()
            y = (180 * density).toInt()
        }

        attachPillTouch(clipBtn) { saveReplayClip() }
        attachPillTouch(arrowBtn) { toggleDropdown() }

        applyBubbleOpacity()
        wm.addView(pillView, pillParams)
    }

    private fun attachPillTouch(target: View, onTap: () -> Unit) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = pillParams.x
                    startY = pillParams.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!prefs.replayBubbleLocked && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        closeDropdown()
                        val (cx, cy) = OverlayHelper.clampToScreen(
                            this, startX + dx, startY + dy,
                            pillView.width, pillView.height
                        )
                        pillParams.x = cx
                        pillParams.y = cy
                        try { wm.updateViewLayout(pillView, pillParams) } catch (_: Throwable) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) onTap()
                    true
                }
                else -> false
            }
        }
    }

    private fun applyBubbleOpacity() {
        if (::pillView.isInitialized) {
            pillView.alpha = prefs.bubbleOpacityPercent / 100f
        }
    }

    private fun toggleDropdown() {
        if (dropdownView != null) {
            closeDropdown()
            return
        }
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (8 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(Color.parseColor("#F2141D26"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#00E676"))
            }
        }

        val currentDur = prefs.clipDurationSec
        for (sec in durations) {
            val label = if (sec >= 60) "${sec / 60} min" else "${sec}s"
            val item = TextView(this).apply {
                text = label
                textSize = 13.5f
                setTypeface(null, if (sec == currentDur) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(if (sec == currentDur) Color.parseColor("#04120A") else Color.WHITE)
                gravity = Gravity.CENTER
                val hp = (18 * density).toInt()
                val vp = (7 * density).toInt()
                setPadding(hp, vp, hp, vp)
                if (sec == currentDur) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10 * density
                        setColor(Color.parseColor("#00E676"))
                    }
                }
                setOnClickListener {
                    prefs.clipDurationSec = sec
                    // Trim buffer immediately without stopping recording
                    trimRingBuffers()
                    closeDropdown()
                    OverlayHelper.showFloatingBanner(this@ReplayService, "⏱️ ReClip: $label")
                }
            }
            card.addView(item)
        }

        // Lock position toggle
        val lockItem = TextView(this).apply {
            val locked = prefs.replayBubbleLocked
            text = if (locked) "🔓 Unlock" else "🔒 Lock"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (4 * density).toInt())
            setOnClickListener {
                prefs.replayBubbleLocked = !locked
                closeDropdown()
            }
        }
        card.addView(lockItem)

        card.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val menuW = card.measuredWidth
        val menuH = card.measuredHeight
        val dm = resources.displayMetrics
        val gap = (6 * density).toInt()

        // Absolute anchor next to pill + automatic inward/upward flip near edges
        var mx = pillParams.x
        if (mx + menuW > dm.widthPixels - gap) {
            mx = (dm.widthPixels - menuW - gap).coerceAtLeast(gap)
        }
        var my = pillParams.y + pillView.height + gap
        if (my + menuH > dm.heightPixels - gap) {
            my = (pillParams.y - menuH - gap).coerceAtLeast(gap)
        }

        val menuParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = mx
            y = my
        }

        dropdownView = card
        wm.addView(card, menuParams)
        mainHandler.removeCallbacks(autoCloseMenuRunnable)
        mainHandler.postDelayed(autoCloseMenuRunnable, 5000L)
    }

    private fun closeDropdown() {
        mainHandler.removeCallbacks(autoCloseMenuRunnable)
        dropdownView?.let {
            try { wm.removeView(it) } catch (_: Throwable) {}
        }
        dropdownView = null
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(resultCode, data) ?: return
            mediaProjection = proj
            recordingActive = true

            val dm = resources.displayMetrics
            val targetH = prefs.videoResolution
            val aspect = dm.widthPixels.toFloat() / dm.heightPixels.toFloat().coerceAtLeast(1f)
            val encW = ((targetH * aspect).toInt() / 16) * 16
            val encH = (targetH / 16) * 16
            val fps = prefs.videoFps
            val bitrate = prefs.videoBitrateMbps * 1_000_000

            val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW.coerceAtLeast(320), encH.coerceAtLeast(320)).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            videoCodec = codec

            virtualDisplay = proj.createVirtualDisplay(
                "ReClipDisplay",
                encW.coerceAtLeast(320),
                encH.coerceAtLeast(320),
                dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null
            )

            // Video encoding loop
            encoderExecutor.execute { drainVideoLoop(codec) }

            // Optional internal + mic audio loop with real PCM 16-bit gain & anti-clipping
            if (prefs.recordInternalAudio || prefs.recordMicAudio) {
                encoderExecutor.execute { runAudioCaptureLoop(proj) }
            }
        } catch (_: Throwable) {
            recordingActive = false
        }
    }

    private fun drainVideoLoop(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (recordingActive) {
            try {
                val outIdx = codec.dequeueOutputBuffer(info, 25_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    videoFormat = codec.outputFormat
                } else if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val bytes = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.get(bytes)
                        synchronized(ringLock) {
                            videoRing.addLast(EncodedChunk(bytes, info.presentationTimeUs, info.flags))
                            trimVideoLocked()
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                }
            } catch (_: OutOfMemoryError) {
                synchronized(ringLock) { videoRing.clear() }
            } catch (_: Throwable) {
                if (!recordingActive) break
            }
        }
    }

    private fun runAudioCaptureLoop(proj: MediaProjection) {
        val sampleRate = 44100
        val bufSize = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        var gameRec: AudioRecord? = null
        var micRec: AudioRecord? = null

        // Safe fallback if a game blocks AudioPlaybackCapture or Android < 10
        if (prefs.recordInternalAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
                gameRec = AudioRecord.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufSize)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
                gameRec.startRecording()
            } catch (_: Throwable) {
                gameRec = null
            }
        }

        if (prefs.recordMicAudio) {
            try {
                micRec = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
                if (micRec.state == AudioRecord.STATE_INITIALIZED) micRec.startRecording()
                else { micRec.release(); micRec = null }
            } catch (_: Throwable) {
                micRec = null
            }
        }

        if (gameRec == null && micRec == null) return

        try {
            val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            }
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            audioCodec = aCodec

            val gameShorts = ShortArray(1024)
            val micShorts = ShortArray(1024)
            val mixBytes = ByteArray(2048)
            val info = MediaCodec.BufferInfo()

            while (recordingActive) {
                val gGain = prefs.gameVolumePercent / 100f
                val mGain = prefs.micVolumePercent / 100f
                val gRead = try { gameRec?.read(gameShorts, 0, gameShorts.size) ?: 0 } catch (_: Throwable) { 0 }
                val mRead = try { micRec?.read(micShorts, 0, micShorts.size) ?: 0 } catch (_: Throwable) { 0 }
                val count = maxOf(gRead, mRead).coerceAtMost(1024)
                if (count <= 0) continue

                for (i in 0 until count) {
                    val gs = if (i < gRead) gameShorts[i] * gGain else 0f
                    val ms = if (i < mRead) micShorts[i] * mGain else 0f
                    // Real PCM 16-bit mix with anti-clipping clamp
                    val mixed = (gs + ms).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    mixBytes[i * 2] = (mixed.toInt() and 0xFF).toByte()
                    mixBytes[i * 2 + 1] = ((mixed.toInt() shr 8) and 0xFF).toByte()
                }

                val inIdx = aCodec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = aCodec.getInputBuffer(inIdx)
                    inBuf?.clear()
                    inBuf?.put(mixBytes, 0, count * 2)
                    aCodec.queueInputBuffer(inIdx, 0, count * 2, System.nanoTime() / 1000L, 0)
                }

                var outIdx = aCodec.dequeueOutputBuffer(info, 0)
                while (outIdx >= 0 || outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        audioFormat = aCodec.outputFormat
                    } else if (outIdx >= 0) {
                        val outBuf = aCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val bytes = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(bytes)
                            synchronized(ringLock) {
                                audioRing.addLast(EncodedChunk(bytes, info.presentationTimeUs, info.flags))
                                trimAudioLocked()
                            }
                        }
                        aCodec.releaseOutputBuffer(outIdx, false)
                    }
                    outIdx = aCodec.dequeueOutputBuffer(info, 0)
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { gameRec?.stop(); gameRec?.release() } catch (_: Throwable) {}
            try { micRec?.stop(); micRec?.release() } catch (_: Throwable) {}
        }
    }

    private fun trimRingBuffers() {
        synchronized(ringLock) {
            trimVideoLocked()
            trimAudioLocked()
        }
    }

    private fun trimVideoLocked() {
        val windowUs = prefs.clipDurationSec * 1_000_000L
        val latest = videoRing.peekLast()?.presentationTimeUs ?: return
        while (videoRing.size > 2 && (latest - videoRing.peekFirst()!!.presentationTimeUs) > windowUs) {
            videoRing.removeFirst()
        }
    }

    private fun trimAudioLocked() {
        val windowUs = prefs.clipDurationSec * 1_000_000L
        val latest = audioRing.peekLast()?.presentationTimeUs ?: return
        while (audioRing.size > 2 && (latest - audioRing.peekFirst()!!.presentationTimeUs) > windowUs) {
            audioRing.removeFirst()
        }
    }

    private fun saveReplayClip() {
        // Immediate tactile & visual feedback on bubble (even before mux finishes)
        OverlayHelper.vibrateShort(this, 50L)
        flashBubbleConfirmed()

        encoderExecutor.execute {
            val lang = prefs.appLang
            val vSnapshot: List<EncodedChunk>
            val aSnapshot: List<EncodedChunk>
            val vFmt = videoFormat
            val aFmt = audioFormat

            synchronized(ringLock) {
                vSnapshot = ArrayList(videoRing)
                aSnapshot = ArrayList(audioRing)
            }

            if (vFmt == null || vSnapshot.isEmpty()) {
                OverlayHelper.showFloatingBanner(this, LangManager.t(lang, "clip_error"), isError = true)
                return@execute
            }

            // Start from first keyframe so video never opens on a green/corrupted frame
            val firstKeyIdx = vSnapshot.indexOfFirst { (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 }
            val validVideo = if (firstKeyIdx >= 0) vSnapshot.subList(firstKeyIdx, vSnapshot.size) else vSnapshot
            if (validVideo.isEmpty()) {
                OverlayHelper.showFloatingBanner(this, LangManager.t(lang, "clip_error"), isError = true)
                return@execute
            }

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "ReClip_${ts}.mp4"
            val tempFile = File(cacheDir, fileName)

            try {
                val muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val vTrack = muxer.addTrack(vFmt)
                val aTrack = if (aFmt != null && aSnapshot.isNotEmpty()) muxer.addTrack(aFmt) else -1
                muxer.start()

                val basePts = validVideo.first().presentationTimeUs
                val info = MediaCodec.BufferInfo()
                for (chunk in validVideo) {
                    info.offset = 0
                    info.size = chunk.data.size
                    info.presentationTimeUs = (chunk.presentationTimeUs - basePts).coerceAtLeast(0L)
                    info.flags = chunk.flags
                    muxer.writeSampleData(vTrack, ByteBuffer.wrap(chunk.data), info)
                }

                if (aTrack >= 0) {
                    val validAudio = aSnapshot.filter { it.presentationTimeUs >= basePts }
                    for (chunk in validAudio) {
                        info.offset = 0
                        info.size = chunk.data.size
                        info.presentationTimeUs = (chunk.presentationTimeUs - basePts).coerceAtLeast(0L)
                        info.flags = chunk.flags
                        muxer.writeSampleData(aTrack, ByteBuffer.wrap(chunk.data), info)
                    }
                }

                muxer.stop()
                muxer.release()

                exportToGallery(tempFile, fileName)
                tempFile.delete()
                OverlayHelper.showFloatingBanner(this, LangManager.t(lang, "clip_saved"), isError = false)
            } catch (_: Throwable) {
                tempFile.delete()
                OverlayHelper.showFloatingBanner(this, LangManager.t(lang, "clip_error"), isError = true)
            }
        }
    }

    private fun exportToGallery(src: File, displayName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ReClip")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
            contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ReClip")
            dir.mkdirs()
            src.copyTo(File(dir, displayName), overwrite = true)
        }
    }

    private fun flashBubbleConfirmed() {
        mainHandler.post {
            if (!::clipBtn.isInitialized) return@post
            clipBtn.text = "✓"
            clipBtn.setTextColor(Color.WHITE)
            pillView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26 * resources.displayMetrics.density
                setColor(Color.parseColor("#FF00E676"))
                setStroke((2 * resources.displayMetrics.density).toInt(), Color.WHITE)
            }
            mainHandler.postDelayed({
                if (!::clipBtn.isInitialized) return@postDelayed
                clipBtn.text = "▶"
                clipBtn.setTextColor(Color.parseColor("#00E676"))
                pillView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 26 * resources.displayMetrics.density
                    setColor(Color.parseColor("#E6101820"))
                    setStroke((2 * resources.displayMetrics.density).toInt(), Color.parseColor("#00E676"))
                }
            }, 650L)
        }
    }
}
