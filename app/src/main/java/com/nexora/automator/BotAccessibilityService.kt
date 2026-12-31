package com.nexora.automator

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var waitStartAt = 0L
    private var lastHandledRowUid: String? = null

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (TaskRunner.isRunning) {
                stepOnce()
                handler.postDelayed(this, 1400)
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, 1000)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!TaskRunner.isRunning) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, 500)
    }

    fun startLoopNow() {
        handler.removeCallbacks(loopRunnable)
        handler.post(loopRunnable)
    }

    private fun stepOnce() {
        val row = TaskRunner.currentRow ?: run {
            TaskRunner.stop()
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        if (lastHandledRowUid != row.uid) {
            lastHandledRowUid = row.uid
            waitStartAt = 0L
        }

        val root = rootInActiveWindow ?: return
        val screenText = collectAllText(root)

        // ডুপ্লিকেট চেক
        if (screenText.contains("duplicate", ignoreCase = true) ||
            screenText.contains("already", ignoreCase = true) ||
            screenText.contains("ডুপ্লিকেট", ignoreCase = true)
        ) {
            TaskRunner.onDuplicate(row.uid)
            waitStartAt = 0L
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // সফল সাবমিশন চেক
        if (screenText.contains("submitted successfully", ignoreCase = true) ||
            screenText.contains("successfully", ignoreCase = true)
        ) {
            TaskRunner.onSuccess(row.uid)
            waitStartAt = 0L
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // এরর / ইনভ্যালিড হলে /start দিয়ে রিকভার
        if (screenText.contains("error", ignoreCase = true) ||
            screenText.contains("invalid", ignoreCase = true) ||
            screenText.contains("failed", ignoreCase = true)
        ) {
            clickByText(root, "Cancel")
            if (TaskRunner.onErrorOrTimeout()) {
                sendMessage(root, "/start")
                TaskRunner.step = BotStep.CLICK_TASKS
            }
            return
        }

        when (TaskRunner.step) {
            BotStep.SEND_START -> {
                if (sendMessage(root, "/start")) TaskRunner.step = BotStep.CLICK_TASKS
            }
            BotStep.CLICK_TASKS -> {
                if (clickByText(root, "Tasks")) TaskRunner.step = BotStep.CLICK_FB_TASK
            }
            BotStep.CLICK_FB_TASK -> {
                if (clickByText(root, "Facebook Task")) TaskRunner.step = BotStep.CLICK_2FA_COOKIES
            }
            BotStep.CLICK_2FA_COOKIES -> {
                if (clickByText(root, "2FA+Cookies")) TaskRunner.step = BotStep.SEND_UID
            }
            BotStep.SEND_UID -> {
                if (sendMessage(root, row.uid)) TaskRunner.step = BotStep.SEND_2FA
            }
            BotStep.SEND_2FA -> {
                if (sendMessage(root, row.twoFa)) TaskRunner.step = BotStep.SEND_COOKIES
            }
            BotStep.SEND_COOKIES -> {
                if (sendMessage(root, row.cookies)) TaskRunner.step = BotStep.CLICK_OK_DONE
            }
            BotStep.CLICK_OK_DONE -> {
                if (clickByText(root, "OK Done")) {
                    TaskRunner.step = BotStep.WAIT_RESULT
                    waitStartAt = System.currentTimeMillis()
                }
            }
            BotStep.WAIT_RESULT -> {
                if (waitStartAt == 0L) waitStartAt = System.currentTimeMillis()
                if (System.currentTimeMillis() - waitStartAt > 15000) {
                    waitStartAt = 0L
                    if (TaskRunner.onErrorOrTimeout()) {
                        sendMessage(root, "/start")
                        TaskRunner.step = BotStep.CLICK_TASKS
                    }
                }
            }
            BotStep.IDLE -> Unit
        }
        FloatingBubbleService.instance?.syncBubbleState()
    }

    private fun clickByText(root: AccessibilityNodeInfo, query: String): Boolean {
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

    private fun sendMessage(root: AccessibilityNodeInfo, text: String): Boolean {
        if (text.isBlank()) return false
        val edit = findEditText(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return clickByText(root, "Send") || clickContentDesc(root, "Send")
    }

    private fun clickContentDesc(root: AccessibilityNodeInfo, desc: String): Boolean {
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
        handler.removeCallbacks(loopRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(loopRunnable)
        instance = null
        super.onDestroy()
    }

    companion object {
        var instance: BotAccessibilityService? = null
        fun isServiceEnabled(): Boolean = instance != null
    }
}
