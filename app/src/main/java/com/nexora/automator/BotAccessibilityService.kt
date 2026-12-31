package com.nexora.automator

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class BotAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var waitStartAt = 0L
    private var lastHandledUid: String? = null
    private var lastDuplicateSignature: String? = null
    private var lastToastAt = 0L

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

    private fun notifyOnce(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastToastAt > 4000) {
            lastToastAt = now
            handler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun stepOnce() {
        val row = TaskRunner.currentRow ?: run {
            TaskRunner.stop()
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        if (lastHandledUid != row.uid) {
            lastHandledUid = row.uid
            waitStartAt = 0L
        }

        val root = rootInActiveWindow
        if (root == null) {
            notifyOnce("Screen node not readable")
            return
        }

        val screenText = collectAllText(root)
        if (screenText.isBlank()) return

        // ১. ডুপ্লিকেট UID মেসেজ ধরলে সাথে সাথে Cancel -> Tasks -> Facebook Task -> 2FA+Cookies
        val isDuplicateMsg =
            screenText.contains("আগে থেকেই একবার সাবমিট করা হয়েছে", ignoreCase = true) ||
                screenText.contains("ভিন্ন একটি সঠিক UID", ignoreCase = true) ||
                screenText.contains("duplicate", ignoreCase = true) ||
                screenText.contains("already submitted", ignoreCase = true) ||
                screenText.contains("ডুপ্লিকেট", ignoreCase = true)

        if (isDuplicateMsg) {
            val sig = "${row.uid}:${screenText.takeLast(80).hashCode()}"
            if (lastDuplicateSignature != sig) {
                lastDuplicateSignature = sig
                TaskRunner.onDuplicate(row.uid)
                waitStartAt = 0L
                TaskRunner.step = BotStep.IDLE // Cancel সম্পন্ন না হওয়া পর্যন্ত 2FA/Cookies পাঠাবে না
            }

            if (clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))) {
                TaskRunner.step = BotStep.CLICK_TASKS
                FloatingBubbleService.instance?.syncBubbleState()
                return
            }
            // Cancel বাটন না পেলে /start দিয়ে রিকভার
            if (sendMessage(root, "/start")) {
                TaskRunner.step = BotStep.CLICK_TASKS
            }
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // ২. সফল সাবমিশন
        if (screenText.contains("submitted successfully", ignoreCase = true) ||
            screenText.contains("successfully", ignoreCase = true)
        ) {
            TaskRunner.onSuccess(row.uid)
            waitStartAt = 0L
            lastDuplicateSignature = null
            TaskRunner.step = BotStep.CLICK_TASKS
            FloatingBubbleService.instance?.syncBubbleState()
            return
        }

        // ৩. সাধারণ এরর হলে Cancel -> রিস্টার্ট (একই রো রিট্রাই)
        if (screenText.contains("UID শুধু সংখ্যা", ignoreCase = true) && TaskRunner.step == BotStep.SEND_UID) {
            clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
            TaskRunner.step = BotStep.CLICK_TASKS
            return
        }

        // ৪. স্বাভাবিক স্টেপ-বাই-স্টেপ ফ্লো
        when (TaskRunner.step) {
            BotStep.SEND_START -> {
                if (sendMessage(root, "/start")) TaskRunner.step = BotStep.CLICK_TASKS
            }
            BotStep.CLICK_TASKS -> {
                if (clickAnyText(root, listOf("Tasks"))) TaskRunner.step = BotStep.CLICK_FB_TASK
            }
            BotStep.CLICK_FB_TASK -> {
                if (clickAnyText(root, listOf("Facebook Task"))) TaskRunner.step = BotStep.CLICK_2FA_COOKIES
            }
            BotStep.CLICK_2FA_COOKIES -> {
                if (clickAnyText(root, listOf("FB 2FA+Cookies", "2FA+Cookies"))) {
                    TaskRunner.step = BotStep.SEND_UID
                }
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
                if (clickAnyText(root, listOf("OK Done (2FA+Cookies)", "OK Done"))) {
                    TaskRunner.step = BotStep.WAIT_RESULT
                    waitStartAt = System.currentTimeMillis()
                }
            }
            BotStep.WAIT_RESULT -> {
                if (waitStartAt == 0L) waitStartAt = System.currentTimeMillis()
                if (System.currentTimeMillis() - waitStartAt > 15000) {
                    waitStartAt = 0L
                    if (TaskRunner.onErrorOrTimeout()) {
                        clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))
                        TaskRunner.step = BotStep.CLICK_TASKS
                    }
                }
            }
            BotStep.IDLE -> {
                if (clickAnyText(root, listOf("Cancel / বাতিল", "Cancel", "বাতিল"))) {
                    TaskRunner.step = BotStep.CLICK_TASKS
                }
            }
        }
        FloatingBubbleService.instance?.syncBubbleState()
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

    private fun sendMessage(root: AccessibilityNodeInfo, text: String): Boolean {
        if (text.isBlank()) return false
        val edit = findEditText(root) ?: return false

        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("bot_input", text))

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
