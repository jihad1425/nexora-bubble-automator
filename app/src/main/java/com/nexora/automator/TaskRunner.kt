package com.nexora.automator

enum class BotStep {
    IDLE,
    RESET_START,
    CLICK_TASKS,
    CLICK_FB_TASK,
    CLICK_2FA_COOKIES,
    SEND_UID,
    SEND_2FA,
    SEND_COOKIES,
    CLICK_OK_DONE,
    WAIT_RESULT
}

object TaskRunner {
    @Volatile var isRunning = false
    @Volatile var sessionId = 0L

    var allRows: List<TaskRow> = emptyList()
    var queue: ArrayDeque<TaskRow> = ArrayDeque()
    var currentRow: TaskRow? = null
    var step: BotStep = BotStep.IDLE
    var retryCount = 0
    var auditDone = false
    const val MAX_RETRIES = 2

    var onStateChanged: (() -> Unit)? = null

    fun load(rows: List<TaskRow>) {
        sessionId = System.currentTimeMillis()
        ResultStore.clear()
        allRows = rows
        queue = ArrayDeque(rows)
        isRunning = false
        retryCount = 0
        auditDone = false
        currentRow = if (queue.isNotEmpty()) queue.removeFirst() else null
        step = if (currentRow == null) BotStep.IDLE else BotStep.CLICK_TASKS
        notifyUi()
    }

    fun toggleOneClick(): Boolean {
        return if (isRunning) {
            stop()
            false
        } else {
            if (currentRow == null && queue.isNotEmpty()) {
                currentRow = queue.removeFirst()
                step = BotStep.CLICK_TASKS
            }
            if (currentRow == null) {
                false
            } else {
                isRunning = true
                if (step == BotStep.IDLE) step = BotStep.CLICK_TASKS
                notifyUi()
                true
            }
        }
    }

    fun stop() {
        isRunning = false
        step = BotStep.IDLE
        notifyUi()
    }

    // এই ফাইলের প্রতিটা রো-ই চলবে; বট ডুপ্লিকেট বললে শুধু এই রান-এর Duplicate লিস্টে যাবে
    fun recordDuplicate(row: TaskRow) {
        ResultStore.duplicateUids.add("${row.uid} (#${row.rowNumber})")
        advanceNext(restartWithStart = true)
    }

    fun recordSubmitted(row: TaskRow) {
        ResultStore.submittedUids.add("${row.uid} (#${row.rowNumber})")
        advanceNext(restartWithStart = false)
    }

    fun restartCurrentWithStart() {
        retryCount++
        if (retryCount > MAX_RETRIES) {
            currentRow?.let { recordDuplicate(it) }
            return
        }
        step = BotStep.RESET_START
        notifyUi()
    }

    private fun advanceNext(restartWithStart: Boolean) {
        retryCount = 0
        currentRow = if (queue.isNotEmpty()) queue.removeFirst() else null

        if (currentRow == null) {
            if (!auditDone) {
                auditDone = true
                val processedCount = ResultStore.submittedUids.size + ResultStore.duplicateUids.size
                if (processedCount < allRows.size) {
                    val remaining = allRows.drop(processedCount)
                    if (remaining.isNotEmpty()) {
                        queue = ArrayDeque(remaining)
                        currentRow = queue.removeFirst()
                        step = BotStep.RESET_START
                        notifyUi()
                        return
                    }
                }
            }
            stop()
            return
        }

        step = if (restartWithStart) BotStep.RESET_START else BotStep.CLICK_TASKS
        notifyUi()
    }

    fun notifyUi() {
        onStateChanged?.invoke()
    }
}
