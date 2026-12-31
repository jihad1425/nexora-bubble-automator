package com.nexora.automator

enum class BotStep {
    IDLE,
    SEND_START,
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
    var queue: ArrayDeque<TaskRow> = ArrayDeque()
    var currentRow: TaskRow? = null
    var step: BotStep = BotStep.IDLE
    var retryCount = 0
    const val MAX_RETRIES = 2

    fun start(rows: List<TaskRow>) {
        ResultStore.clear()
        queue = ArrayDeque(rows)
        isRunning = false
        nextRow()
    }

    fun stop() {
        isRunning = false
        step = BotStep.IDLE
    }

    fun nextRow() {
        retryCount = 0
        currentRow = if (queue.isNotEmpty()) queue.removeFirst() else null
        step = if (currentRow == null) BotStep.IDLE else BotStep.CLICK_TASKS
    }

    fun onDuplicate(uid: String) {
        if (!ResultStore.duplicateUids.contains(uid)) ResultStore.duplicateUids.add(uid)
        nextRow()
    }

    fun onSuccess(uid: String) {
        if (!ResultStore.submittedUids.contains(uid)) ResultStore.submittedUids.add(uid)
        nextRow()
    }

    fun onErrorOrTimeout(): Boolean {
        val row = currentRow ?: return false
        retryCount++
        return if (retryCount <= MAX_RETRIES) {
            step = BotStep.SEND_START
            true
        } else {
            ResultStore.failedEntries.add("Row ${row.rowNumber}: ${row.uid}")
            nextRow()
            false
        }
    }
}
