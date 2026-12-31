package com.nexora.automator

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastActionAt = 0L
    private var waitStartAt = 0L
    private var stuckCount = 0
    private var lastSentKey = ""

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!TaskRunner.isRunning) return
            stepFriendly()
            handler.postDelayed(this, 2400L)
        }
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!TaskRunner.isRunning) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (System.currentTimeMillis() - lastActionAt > 1800L) {
            handler.removeCallbacks(loopRunnable)
            handler.postDelayed(loopRunnable, 900L)
        }
    }

    fun startLoopNow() {
        handler.removeCallbacks(loopRunnable)
        waitStartAt = 0L
        stuckCount = 0
        handler.postDelayed(loopRunnable, 600L)
    }

    private fun stepFriendly() {
        val row = TaskRunner.currentRow ?: run {
            TaskRunner.stop()
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastActionAt < 2000L) return

        val root = rootInActiveWindow ?: return
        val text = collectAllText(root)
        if (text.isBlank()) return

        // ডুপ্লিকেট ধরা পড়লে 2FA/Cookies না পাঠিয়ে লাল লিস্টে নিয়ে /start দিয়ে নতুন করে শুরু
        val isDuplicate =
            text.contains("আগে থেকেই একবার সাবমিট করা হয়েছে", ignoreCase = true) ||
                text.contains("ভিন্ন একটি সঠিক UID", ignoreCase = true) ||
                text.contains("duplicate", ignoreCase = true) ||
                text.contains("already submitted", ignoreCase = true)

        if (isDuplicate) {
            waitStartAt = 0L
            stuckCount = 0
            lastSentKey = ""
            TaskRunner.recordDuplicate(row.uid)
            clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
            sendRawMessage(root, "/start")
            lastActionAt = now
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // সফল সাবমিশন
        if (text.contains("submitted successfully", ignoreCase = true) ||
            text.contains("successfully", ignoreCase = true)
        ) {
            waitStartAt = 0L
            stuckCount = 0
            lastSentKey = ""
            TaskRunner.recordSubmitted(row.uid)
            lastActionAt = now
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // আলাদা/অচেনা বাটন বা সমস্যা হলে /start দিয়ে রিকভার
        if (hasUnexpectedPrompt(text)) {
            stuckCount = 0
            lastSentKey = ""
            clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
            if (sendRawMessage(root, "/start")) {
                TaskRunner.step = BotStep.CLICK_TASKS
                lastActionAt = now
            }
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        when (TaskRunner.step) {
            BotStep.RESET_START -> {
                clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
                if (sendRawMessage(root, "/start")) {
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stuckCount = 0
                    lastActionAt = now
                }
            }
            BotStep.CLICK_TASKS -> {
                if (clickAnyText(root, listOf("Tasks"))) {
                    TaskRunner.step = BotStep.CLICK_FB_TASK
                    stuckCount = 0
                    lastActionAt = now
                } else {
                    recoverWithStart(root, now)
                }
            }
            BotStep.CLICK_FB_TASK -> {
                if (clickAnyText(root, listOf("Facebook Task"))) {
                    TaskRunner.step = BotStep.CLICK_2FA_COOKIES
                    stuckCount = 0
                    lastActionAt = now
                } else {
                    recoverWithStart(root, now)
                }
            }
            BotStep.CLICK_2FA_COOKIES -> {
                if (clickAnyText(root, listOf("FB 2FA+Cookies", "2FA+Cookies"))) {
                    TaskRunner.step = BotStep.SEND_UID
                    stuckCount = 0
                    lastActionAt = now
                } else {
                    recoverWithStart(root, now)
                }
            }
            BotStep.SEND_UID -> {
                if (sendOnce(root, row.uid, "${row.uid}:uid")) {
                    TaskRunner.step = BotStep.SEND_2FA
                    lastActionAt = now
                }
            }
            BotStep.SEND_2FA -> {
                if (sendOnce(root, row.twoFa, "${row.uid}:2fa")) {
                    TaskRunner.step = BotStep.SEND_COOKIES
                    lastActionAt = now
                }
            }
            BotStep.SEND_COOKIES -> {
                if (sendOnce(root, row.cookies, "${row.uid}:cookies")) {
                    TaskRunner.step = BotStep.CLICK_OK_DONE
                    lastActionAt = now
                }
            }
            BotStep.CLICK_OK_DONE -> {
                if (clickAnyText(root, listOf("OK Done (2FA+Cookies)", "OK Done"))) {
                    TaskRunner.step = BotStep.WAIT_RESULT
                    waitStartAt = now
                    lastActionAt = now
                }
            }
            BotStep.WAIT_RESULT -> {
                if (waitStartAt == 0L) waitStartAt = now
                if (now - waitStartAt > 18000L) {
                    waitStartAt = 0L
                    lastSentKey = ""
                    TaskRunner.restartCurrentWithStart()
                    lastActionAt = now
                }
            }
            BotStep.IDLE -> Unit
        }

        FloatingBubbleService.instance?.syncBubbleState()
    }

    private fun hasUnexpectedPrompt(text: String): Boolean {
        return text.contains("UID শুধু সংখ্যা", ignoreCase = true) ||
            text.contains("invalid", ignoreCase = true) ||
            text.contains("error", ignoreCase = true)
    }

    private fun recoverWithStart(root: AccessibilityNodeInfo, now: Long) {
        stuckCount++
        lastActionAt = now
        if (stuckCount >= 2) {
            stuckCount = 0
            lastSentKey = ""
            clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
            sendRawMessage(root, "/start")
            TaskRunner.step = BotStep.CLICK_TASKS
        }
    }

    private fun clickAnyText(root: AccessibilityNodeInfo, queries: List<String>): Boolean {
        for (q in queries) {
            val nodes = root.findAccessibilityNodeInfosByText(q) ?: continue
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
        }
        return false
    }

    private fun sendOnce(root: AccessibilityNodeInfo, text: String, key: String): Boolean {
        if (text.isBlank() || key == lastSentKey) return false
        val ok = sendRawMessage(root, text)
        if (ok) lastSentKey = key
        return ok
    }

    private fun sendRawMessage(root: AccessibilityNodeInfo, text: String): Boolean {
        if (text.isBlank()) return false
        val edit = findEditText(root) ?: return false

        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("nexora_value", text))

        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) edit.performAction(AccessibilityNodeInfo.ACTION_PASTE)

        return clickAnyText(root, listOf("Send")) || clickContentDesc(root, "Send")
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
