package com.nexora.automator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat

class FloatingBubbleService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var iconView: ImageView? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val sizePx = (48 * resources.displayMetrics.density).toInt()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (16 * resources.displayMetrics.density).toInt()
            y = (320 * resources.displayMetrics.density).toInt()
        }

        val bubble = ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            val pad = (8 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundResource(R.drawable.bg_bubble_off)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false

        bubble.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (kotlin.math.hypot(dx, dy) > touchSlop) dragging = true
                    if (dragging) {
                        params.x = (startX - dx).toInt().coerceAtLeast(0)
                        params.y = (startY + dy).toInt().coerceAtLeast(0)
                        wm.updateViewLayout(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) onOneClickToggle()
                    true
                }
                else -> false
            }
        }

        wm.addView(bubble, params)
        iconView = bubble
        syncBubbleState()
    }

    private fun onOneClickToggle() {
        if (!TaskRunner.isRunning && !BotAccessibilityService.isServiceEnabled()) {
            Toast.makeText(this, "Accessibility চালু করুন", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }

        val active = TaskRunner.toggleOneClick()
        syncBubbleState()
        if (active) {
            BotAccessibilityService.instance?.startLoopNow()
            Toast.makeText(this, "ON", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "OFF", Toast.LENGTH_SHORT).show()
        }
    }

    fun syncBubbleState() {
        val v = iconView ?: return
        mainHandler.post {
            v.setBackgroundResource(
                if (TaskRunner.isRunning) R.drawable.bg_bubble_on else R.drawable.bg_bubble_off
            )
        }
    }

    private fun startAsForeground() {
        val channelId = "nexora_icon_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Nexora Icon", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Nexora Bubble")
            .setContentText("Ready")
            .setSmallIcon(R.drawable.ic_logo)
            .build()
        startForeground(101, notif)
    }

    override fun onDestroy() {
        iconView?.let { wm.removeView(it) }
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        var instance: FloatingBubbleService? = null
    }
}
