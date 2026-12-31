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
    private var activeSessionId = 0L
    private var lastActionAt = 0L
    private var lastStartSentAt = 0L
    private var stepStartedAt = 0L
    private var waitStartAt = 0L
    private var activeRowToken = ""
    private var cancelSentForToken = ""
    private val sentStepsForToken = HashSet<String>()
    private val processedResultKeys = HashSet<String>()

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!TaskRunner.isRunning) return
            stepPerFileRow()
            handler.postDelayed(this, 950L)
        }
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!TaskRunner.isRunning) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (System.currentTimeMillis() - lastActionAt > 700L) {
            handler.removeCallbacks(loopRunnable)
            handler.postDelayed(loopRunnable, 350L)
        }
    }

    fun startLoopNow() {
        handler.removeCallbacks(loopRunnable)
        stepStartedAt = System.currentTimeMillis()
        waitStartAt = 0L
        handler.postDelayed(loopRunnable, 250L)
    }

    private fun ensureFreshSession() {
        if (activeSessionId != TaskRunner.sessionId) {
            activeSessionId = TaskRunner.sessionId
            sentStepsForToken.clear()
            processedResultKeys.clear()
            activeRowToken = ""
            cancelSentForToken = ""
            waitStartAt = 0L
            lastStartSentAt = 0L
        }
    }

    private fun stepPerFileRow() {
        ensureFreshSession()

        val row = TaskRunner.currentRow ?: run {
            TaskRunner.stop()
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        val rowToken = "${TaskRunner.sessionId}:${row.rowNumber}:${row.uid}"
        if (activeRowToken != rowToken) {
            activeRowToken = rowToken
            cancelSentForToken = ""
            sentStepsForToken.clear()
            stepStartedAt = System.currentTimeMillis()
            waitStartAt = 0L
        }

        val now = System.currentTimeMillis()
        if (now - lastActionAt < 750L) return

        val root = rootInActiveWindow ?: return
        val text = collectAllText(root)
        if (text.isBlank()) return

        val recentChunk = text.takeLast(700)
        val chunkHash = recentChunk.hashCode()

        // ১. বট ডুপ্লিকেট দেখালে: এই রো-কে Duplicate ধরে 1বার Cancel/বাতিল -> Tasks
        val isDuplicate =
            recentChunk.contains("আগে থেকেই একবার সাবমিট করা হয়েছে", ignoreCase = true) ||
                recentChunk.contains("ভিন্ন একটি সঠিক UID", ignoreCase = true) ||
                recentChunk.contains("duplicate", ignoreCase = true) ||
                recentChunk.contains("already submitted", ignoreCase = true)

        if (isDuplicate) {
            val dupKey = "DUP:$rowToken:$chunkHash"
            if (processedResultKeys.add(dupKey)) {
                waitStartAt = 0L
                TaskRunner.recordDuplicate(row)
                stepStartedAt = now
                lastActionAt = now
            }

            if (cancelSentForToken != rowToken) {
                if (clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))) {
                    cancelSentForToken = rowToken
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                } else if (now - stepStartedAt > 4500L) {
                    cancelSentForToken = rowToken
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // ২. বট সফল সাবমিশন দেখালে: এই রো-কে Submitted ধরে পরের রো
        val isSuccess =
            recentChunk.contains("Facebook task submitted successfully", ignoreCase = true) ||
                recentChunk.contains("submitted successfully", ignoreCase = true)

        if (isSuccess && TaskRunner.step == BotStep.WAIT_RESULT) {
            val okKey = "OK:$rowToken:$chunkHash"
            if (processedResultKeys.add(okKey)) {
                waitStartAt = 0L
                TaskRunner.recordSubmitted(row)
                stepStartedAt = now
                lastActionAt = now
                FloatingBubbleService.instance?.syncBubbleState()
                return
            }
        }

        // ৩. স্টেপ-বাই-স্টেপ সাবমিট
        when (TaskRunner.step) {
            BotStep.RESET_START -> {
                if (cancelSentForToken != rowToken && clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))) {
                    cancelSentForToken = rowToken
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                } else if (sendStartOnce(root, now, cooldownMs = 9000L)) {
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.CLICK_TASKS -> {
                if (clickAnyText(root, listOf("Tasks"))) {
                    TaskRunner.step = BotStep.CLICK_FB_TASK
                    stepStartedAt = now
                    lastActionAt = now
                } else if (now - stepStartedAt > 7500L) {
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.CLICK_FB_TASK -> {
                if (clickAnyText(root, listOf("Facebook Task"))) {
                    TaskRunner.step = BotStep.CLICK_2FA_COOKIES
                    stepStartedAt = now
                    lastActionAt = now
                } else if (now - stepStartedAt > 8500L) {
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.CLICK_2FA_COOKIES -> {
                if (clickAnyText(root, listOf("FB 2FA+Cookies", "2FA+Cookies"))) {
                    TaskRunner.step = BotStep.SEND_UID
                    stepStartedAt = now
                    lastActionAt = now
                } else if (now - stepStartedAt > 8500L) {
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.SEND_UID -> {
                if (asksForUid(recentChunk) || now - stepStartedAt > 1200L) {
                    if (sendOnce(root, row.uid, "$rowToken:UID")) {
                        TaskRunner.step = BotStep.SEND_2FA
                        stepStartedAt = now
                        lastActionAt = now
                    }
                }
            }

            BotStep.SEND_2FA -> {
                if (asksFor2Fa(recentChunk)) {
                    if (sendOnce(root, row.twoFa, "$rowToken:2FA")) {
                        TaskRunner.step = BotStep.SEND_COOKIES
                        stepStartedAt = now
                        lastActionAt = now
                    }
                } else if (now - stepStartedAt > 14000L) {
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.SEND_COOKIES -> {
                if (asksForCookies(recentChunk)) {
                    if (sendOnce(root, row.cookies, "$rowToken:COOKIES")) {
                        TaskRunner.step = BotStep.CLICK_OK_DONE
                        stepStartedAt = now
                        lastActionAt = now
                    }
                } else if (now - stepStartedAt > 14000L) {
                    sendStartOnce(root, now, cooldownMs = 10000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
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
                if (now - waitStartAt > 11000L) {
                    waitStartAt = 0L
                    sentStepsForToken.clear()
                    TaskRunner.restartCurrentWithStart()
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.IDLE -> Unit
        }

        FloatingBubbleService.instance?.syncBubbleState()
    }

    private fun asksForUid(chunk: String): Boolean =
        chunk.contains("UID", ignoreCase = true) ||
            chunk.contains("ইউআইডি", ignoreCase = true) ||
            chunk.contains("User ID", ignoreCase = true)

    private fun asksFor2Fa(chunk: String): Boolean =
        chunk.contains("2FA", ignoreCase = true) ||
            chunk.contains("two-factor", ignoreCase = true) ||
            chunk.contains("authenticator", ignoreCase = true) ||
            chunk.contains("2fa key", ignoreCase = true)

    private fun asksForCookies(chunk: String): Boolean =
        chunk.contains("cookie", ignoreCase = true) ||
            chunk.contains("কুকিজ", ignoreCase = true) ||
            chunk.contains("datr", ignoreCase = true) ||
            chunk.contains("c_user", ignoreCase = true)

    private fun sendStartOnce(root: AccessibilityNodeInfo, now: Long, cooldownMs: Long): Boolean {
        if (now - lastStartSentAt < cooldownMs) return false
        val ok = sendRawMessage(root, "/start")
        if (ok) lastStartSentAt = now
        return ok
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

    private fun sendOnce(root: AccessibilityNodeInfo, text: String, stepKey: String): Boolean {
        if (text.isBlank() || sentStepsForToken.contains(stepKey)) return false
        val ok = sendRawMessage(root, text)
        if (ok) sentStepsForToken.add(stepKey)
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
