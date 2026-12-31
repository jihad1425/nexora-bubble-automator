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
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingBubbleService : Service() {

    private lateinit var wm: WindowManager
    private var pillView: View? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20
            y = 480
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(Color.parseColor("#E60F172A"))
                setStroke(2, Color.parseColor("#334155"))
            }
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(16, 16).apply {
                rightMargin = 10
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EF4444"))
            }
        }

        val statusTv = TextView(this).apply {
            text = "OFF"
            textSize = 12f
            setTextColor(Color.WHITE)
        }

        val stepTv = TextView(this).apply {
            text = " · IDLE"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        }

        container.addView(dot)
        container.addView(statusTv)
        container.addView(stepTv)

        var dX = 0f
        var dY = 0f
        var moved = false

        container.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = params.x + event.rawX
                    dY = params.y - event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    moved = true
                    params.x = (dX - event.rawX).toInt().coerceAtLeast(0)
                    params.y = (event.rawY + dY).toInt().coerceAtLeast(0)
                    wm.updateViewLayout(v, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggle(dot, statusTv, stepTv)
                    true
                }
                else -> false
            }
        }

        wm.addView(container, params)
        pillView = container
    }

    private fun toggle(dot: View, statusTv: TextView, stepTv: TextView) {
        if (TaskRunner.isRunning) {
            TaskRunner.stop()
            (dot.background as GradientDrawable).setColor(Color.parseColor("#EF4444"))
            statusTv.text = "OFF"
            stepTv.text = " · STOP"
        } else {
            if (TaskRunner.currentRow == null && TaskRunner.queue.isEmpty()) {
                stepTv.text = " · NO SHEET"
                return
            }
            TaskRunner.isRunning = true
            if (TaskRunner.step == BotStep.IDLE) TaskRunner.step = BotStep.CLICK_TASKS
            (dot.background as GradientDrawable).setColor(Color.parseColor("#22C55E"))
            statusTv.text = "ON"
            stepTv.text = " · ${TaskRunner.step.name}"
        }
    }

    private fun startAsForeground() {
        val channelId = "nexora_pill_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Nexora Mini Tool", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Nexora Mini Tool")
            .setContentText("Floating control active")
            .setSmallIcon(R.drawable.ic_logo)
            .build()
        startForeground(101, notif)
    }

    override fun onDestroy() {
        pillView?.let { wm.removeView(it) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
