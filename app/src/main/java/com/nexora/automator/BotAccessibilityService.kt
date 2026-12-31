package com.nexora.automator

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var busy = false
    private var lastActionAt = 0L

    private val timeoutRunnable = Runnable {
        if (!TaskRunner.isRunning) return@Runnable
        if (TaskRunner.onErrorOrTimeout() && TaskRunner.step == BotStep.SEND_START) {
            sendMessage("/start")
            TaskRunner.step = BotStep.CLICK_TASKS
        }
        scheduleNext(1500)
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!TaskRunner.isRunning) return
        val pkg = event?.packageName?.toString() ?: return
        if (!pkg.contains("telegram", ignoreCase = true) && !pkg.contains("telegraph", ignoreCase = true)) return
        scheduleNext(1000)
    }

    private fun scheduleNext(delayMs: Long) {
        if (busy) return
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed({ executeStep() }, delayMs)
    }

    private fun executeStep() {
        if (!TaskRunner.isRunning) return
        val now = System.currentTimeMillis()
        if (now - lastActionAt < 900) return
        busy = true
        lastActionAt = now

        try {
            val row = TaskRunner.currentRow ?: run {
                TaskRunner.stop()
                return
            }

            val text = collectAllText(rootInActiveWindow)
            if (text.contains("duplicate", ignoreCase = true) || text.contains("ডুপ্লিকেট", ignoreCase = true)) {
                handler.removeCallbacks(timeoutRunnable)
                TaskRunner.onDuplicate(row.uid)
                return
            }
            if (text.contains("submitted successfully", ignoreCase = true)) {
                handler.removeCallbacks(timeoutRunnable)
                TaskRunner.onSuccess(row.uid)
                return
            }
            if (text.contains("error", ignoreCase = true) || text.contains("invalid", ignoreCase = true)) {
                clickByText("Cancel")
                if (TaskRunner.onErrorOrTimeout()) {
                    sendMessage("/start")
                    TaskRunner.step = BotStep.CLICK_TASKS
                }
                return
            }

            when (TaskRunner.step) {
                BotStep.SEND_START -> if (sendMessage("/start")) TaskRunner.step = BotStep.CLICK_TASKS
                BotStep.CLICK_TASKS -> if (clickByText("Tasks")) TaskRunner.step = BotStep.CLICK_FB_TASK
                BotStep.CLICK_FB_TASK -> if (clickByText("Facebook Task")) TaskRunner.step = BotStep.CLICK_2FA_COOKIES
                BotStep.CLICK_2FA_COOKIES -> if (clickByText("2FA+Cookies")) TaskRunner.step = BotStep.SEND_UID
                BotStep.SEND_UID -> if (sendMessage(row.uid)) TaskRunner.step = BotStep.SEND_2FA
                BotStep.SEND_2FA -> if (sendMessage(row.twoFa)) TaskRunner.step = BotStep.SEND_COOKIES
                BotStep.SEND_COOKIES -> if (sendMessage(row.cookies)) TaskRunner.step = BotStep.CLICK_OK_DONE
                BotStep.CLICK_OK_DONE -> {
                    if (clickByText("OK Done")) TaskRunner.step = BotStep.WAIT_RESULT
                }
                BotStep.WAIT_RESULT -> {
                    handler.removeCallbacks(timeoutRunnable)
                    handler.postDelayed(timeoutRunnable, 12000)
                }
                else -> Unit
            }
        } finally {
            busy = false
        }
    }

    private fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(query) ?: return false
        for (node in nodes) {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) {
                    cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return true
                }
                cur = cur.parent
            }
        }
        return false
    }

    private fun sendMessage(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val edit = findEditText(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return clickByText("Send") || clickContentDesc("Send")
    }

    private fun clickContentDesc(desc: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun dfs(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.contentDescription?.toString()?.contains(desc, ignoreCase = true) == true && node.isClickable) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return true
            }
            for (i in 0 until node.childCount) {
                if (dfs(node.getChild(i))) return true
            }
            return false
        }
        return dfs(root)
    }

    private fun findEditText(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.className?.toString()?.contains("EditText") == true && node.isEditable) return node
        for (i in 0 until node.childCount) {
            val found = findEditText(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun collectAllText(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        node.text?.let { sb.append(it).append(" ") }
        for (i in 0 until node.childCount) sb.append(collectAllText(node.getChild(i)))
        return sb.toString()
    }

    override fun onInterrupt() {
        handler.removeCallbacks(timeoutRunnable)
    }

    companion object {
        var instance: BotAccessibilityService? = null
    }
}
