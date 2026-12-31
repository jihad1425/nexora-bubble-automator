package com.nexora.automator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingBubbleService : Service() {

    private lateinit var wm: WindowManager
    private var bubbleView: TextView? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            150, 150, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 400
        }

        val bubble = TextView(this).apply {
            text = "OFF"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#D32F2F"))
            }
        }

        var dX = 0f
        var dY = 0f
        var moved = false

        bubble.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = params.x - event.rawX
                    dY = params.y - event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    moved = true
                    params.x = (event.rawX + dX).toInt()
                    params.y = (event.rawY + dY).toInt()
                    wm.updateViewLayout(v, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleState(bubble)
                    true
                }
                else -> false
            }
        }

        wm.addView(bubble, params)
        bubbleView = bubble
    }

    private fun startAsForeground() {
        val channelId = "nexora_bubble_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Nexora Bubble", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Nexora Bubble")
            .setContentText("Floating bubble ready")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
        startForeground(101, notif)
    }

    private fun toggleState(bubble: TextView) {
        if (TaskRunner.isRunning) {
            TaskRunner.stop()
            bubble.text = "OFF"
            (bubble.background as GradientDrawable).setColor(Color.parseColor("#D32F2F"))
        } else {
            if (TaskRunner.currentRow == null && TaskRunner.queue.isEmpty()) return
            TaskRunner.isRunning = true
            if (TaskRunner.step == BotStep.IDLE) TaskRunner.step = BotStep.CLICK_TASKS
            bubble.text = "ON"
            (bubble.background as GradientDrawable).setColor(Color.parseColor("#2E7D32"))
        }
    }

    override fun onDestroy() {
        bubbleView?.let { wm.removeView(it) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
