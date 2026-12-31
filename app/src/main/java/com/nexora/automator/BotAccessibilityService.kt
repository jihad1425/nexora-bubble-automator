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
    private var lastScreenHashForRow = 0
    private val sentStepsForToken = HashSet<String>()
    private val duplicateTokens = HashSet<String>()

    companion object {
        private const val OK_DONE_TEXT = "OK Done (2FA+Cookies)"
        var instance: BotAccessibilityService? = null
        fun isServiceEnabled(): Boolean = instance != null
    }

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!TaskRunner.isRunning) return
            stepStrict()
            handler.postDelayed(this, 900L)
        }
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!TaskRunner.isRunning) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (System.currentTimeMillis() - lastActionAt > 650L) {
            handler.removeCallbacks(loopRunnable)
            handler.postDelayed(loopRunnable, 300L)
        }
    }

    fun startLoopNow() {
        handler.removeCallbacks(loopRunnable)
        stepStartedAt = System.currentTimeMillis()
        waitStartAt = 0L
        handler.postDelayed(loopRunnable, 200L)
    }

    private fun ensureFreshSession() {
        if (activeSessionId != TaskRunner.sessionId) {
            activeSessionId = TaskRunner.sessionId
            sentStepsForToken.clear()
            duplicateTokens.clear()
            activeRowToken = ""
            cancelSentForToken = ""
            lastScreenHashForRow = 0
            waitStartAt = 0L
            lastStartSentAt = 0L
        }
    }

    private fun stepStrict() {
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
            lastScreenHashForRow = 0
            sentStepsForToken.clear()
            stepStartedAt = System.currentTimeMillis()
            waitStartAt = 0L
        }

        val now = System.currentTimeMillis()
        if (now - lastActionAt < 750L) return

        val root = rootInActiveWindow ?: return
        val text = collectAllText(root)
        if (text.isBlank()) return

        val recentChunk = text.takeLast(550)
        val recentHash = recentChunk.hashCode()
        val uidAlreadySent = sentStepsForToken.contains("$rowToken:UID")

        // ১. ডুপ্লিকেট ধরা পড়লে: OK Done পাঠাবে না, Duplicate লগ করে Cancel -> Tasks
        val isFreshDuplicate =
            uidAlreadySent &&
                recentHash != lastScreenHashForRow &&
                (
                    recentChunk.contains("আগে থেকেই একবার সাবমিট করা হয়েছে", ignoreCase = true) ||
                        recentChunk.contains("ভিন্ন একটি সঠিক UID", ignoreCase = true) ||
                        recentChunk.contains("duplicate", ignoreCase = true) ||
                        recentChunk.contains("already submitted", ignoreCase = true)
                    )

        if (isFreshDuplicate) {
            lastScreenHashForRow = recentHash
            duplicateTokens.add(rowToken)
            waitStartAt = 0L
            TaskRunner.recordDuplicate(row)
            if (cancelSentForToken != rowToken) {
                cancelSentForToken = rowToken
                clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
            }
            TaskRunner.step = BotStep.CLICK_TASKS
            stepStartedAt = now
            lastActionAt = now
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // ২. সফল সাবমিশন
        val isSuccess =
            recentChunk.contains("Facebook task submitted successfully", ignoreCase = true) ||
                recentChunk.contains("submitted successfully", ignoreCase = true)

        if (isSuccess && TaskRunner.step == BotStep.WAIT_RESULT) {
            lastScreenHashForRow = recentHash
            waitStartAt = 0L
            TaskRunner.recordSubmitted(row)
            stepStartedAt = now
            lastActionAt = now
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // ৩. স্টেপ-বাই-স্টেপ ফ্লো
        when (TaskRunner.step) {
            BotStep.RESET_START -> {
                if (clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))) {
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                } else if (sendStartOnce(root, now, cooldownMs = 10000L)) {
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
                } else if (now - stepStartedAt > 7000L) {
                    sendStartOnce(root, now, cooldownMs = 12000L)
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.CLICK_FB_TASK -> {
                if (clickAnyText(root, listOf("Facebook Task"))) {
                    TaskRunner.step = BotStep.CLICK_2FA_COOKIES
                    stepStartedAt = now
                    lastActionAt = now
                } else if (now - stepStartedAt > 8000L) {
                    sendStartOnce(root, now, cooldownMs = 12000L)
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
                } else if (now - stepStartedAt > 8000L) {
                    sendStartOnce(root, now, cooldownMs = 12000L)
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.SEND_UID -> {
                if (sendOnce(root, row.uid, "$rowToken:UID")) {
                    lastScreenHashForRow = recentHash
                    TaskRunner.step = BotStep.SEND_2FA
                    stepStartedAt = now
                    lastActionAt = now
                }
            }

            BotStep.SEND_2FA -> {
                if (asksFor2Fa(recentChunk) || now - stepStartedAt > 3500L) {
                    if (sendOnce(root, row.twoFa, "$rowToken:2FA")) {
                        TaskRunner.step = BotStep.SEND_COOKIES
                        stepStartedAt = now
                        lastActionAt = now
                    }
                }
            }

            BotStep.SEND_COOKIES -> {
                if (asksForCookies(recentChunk) || now - stepStartedAt > 3500L) {
                    if (sendOnce(root, row.cookies, "$rowToken:COOKIES")) {
                        TaskRunner.step = BotStep.CLICK_OK_DONE
                        stepStartedAt = now
                        lastActionAt = now
                    }
                }
            }

            BotStep.CLICK_OK_DONE -> {
                // ডুপ্লিকেট হলে এখানে আর OK Done (2FA+Cookies) পেস্ট করবে না
                if (duplicateTokens.contains(rowToken)) {
                    TaskRunner.step = BotStep.CLICK_TASKS
                    stepStartedAt = now
                    lastActionAt = now
                    return
                }
                if (sendOnce(root, OK_DONE_TEXT, "$rowToken:OK_DONE")) {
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

    private fun asksFor2Fa(chunk: String): Boolean =
        chunk.contains("2FA", ignoreCase = true) ||
            chunk.contains("two-factor", ignoreCase = true) ||
            chunk.contains("authenticator", ignoreCase = true)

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
}
