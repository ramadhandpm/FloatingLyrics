package com.floatlyrics.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {

    companion object {
        private const val CHANNEL = "floating_lyrics"

        /** Geser sinkronisasi (ms). Positif = lirik muncul lebih cepat. Ubah kalau terasa telat/kecepetan. */
        private const val OFFSET_MS = 0L

        /** Aplikasi musik yang dipantau. Tambah package lain di sini kalau perlu. */
        private val PLAYERS = setOf(
            "com.spotify.music",
            "com.google.android.apps.youtube.music"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private lateinit var tvNow: TextView
    private lateinit var tvNext: TextView

    private var currentKey = ""
    private var lines: List<LrcLine>? = null
    private var loading = false

    private val tick = object : Runnable {
        override fun run() {
            try {
                update()
            } catch (e: Exception) {
                show("Error: ${e.message}", "")
            }
            handler.postDelayed(this, 250)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildOverlay()
        handler.post(tick)
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        root?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating Lyrics", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Floating Lyrics aktif")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildOverlay() {
        tvNow = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 2f, Color.BLACK)
            setTypeface(typeface, Typeface.BOLD)
        }
        tvNext = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.argb(170, 255, 255, 255))
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(tvNow)
            addView(tvNext)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(90)
        }
        wm.addView(box, lp)
        root = box
        show("", "")
    }

    private fun pickController(): MediaController? {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val sessions = msm.getActiveSessions(ComponentName(this, MediaListenerService::class.java))
        val mine = sessions.filter { it.packageName in PLAYERS }
        return mine.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: mine.firstOrNull()
    }

    private fun position(c: MediaController): Long {
        val st = c.playbackState ?: return 0L
        if (st.state != PlaybackState.STATE_PLAYING) return st.position.coerceAtLeast(0L)
        val delta = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return (st.position + (delta * st.playbackSpeed).toLong()).coerceAtLeast(0L)
    }

    private fun update() {
        val c = try {
            pickController()
        } catch (e: SecurityException) {
            show("Aktifkan akses notifikasi buat app ini", "")
            return
        }
        if (c == null) {
            show("", "")
            return
        }

        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty()
        if (title.isBlank()) {
            show("", "")
            return
        }
        val durMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        val key = "$artist|$title"
        if (key != currentKey) {
            currentKey = key
            lines = null
            loading = true
            Thread {
                val result = LrcLib.fetch(title, artist, durMs / 1000)
                handler.post {
                    if (key == currentKey) {
                        lines = result
                        loading = false
                    }
                }
            }.start()
        }

        if (loading) {
            show("Nyari lirik…", "$title – $artist")
            return
        }
        val ls = lines
        if (ls == null || ls.isEmpty()) {
            show("Lirik nggak ketemu", "$title – $artist")
            return
        }

        val pos = position(c) + OFFSET_MS
        var idx = -1
        for (i in ls.indices) {
            if (ls[i].timeMs <= pos) idx = i else break
        }
        val now = if (idx >= 0) ls[idx].text.ifBlank { "♪" } else "♪"
        val next = if (idx + 1 < ls.size) ls[idx + 1].text else ""
        show(now, next)
    }

    private fun show(now: String, next: String) {
        if (tvNow.text.toString() != now) tvNow.text = now
        if (tvNext.text.toString() != next) tvNext.text = next
        tvNext.visibility = if (next.isEmpty()) View.GONE else View.VISIBLE
    }
}
