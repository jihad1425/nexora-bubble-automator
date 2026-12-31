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

    var onStateChanged: (() -> Unit)? = null

    fun load(rows: List<TaskRow>) {
        ResultStore.clear()
        queue = ArrayDeque(rows)
        isRunning = false
        nextRow()
        notifyUi()
    }

    fun toggleOneClick(): Boolean {
        return if (isRunning) {
            stop()
            false
        } else {
            if (currentRow == null && queue.isNotEmpty()) {
                nextRow()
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

    fun nextRow() {
        retryCount = 0
        currentRow = if (queue.isNotEmpty()) queue.removeFirst() else null
        step = if (currentRow == null) BotStep.IDLE else BotStep.CLICK_TASKS
        notifyUi()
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
            notifyUi()
            true
        } else {
            ResultStore.failedEntries.add("Row ${row.rowNumber}: ${row.uid}")
            nextRow()
            false
        }
    }

    private fun notifyUi() {
        onStateChanged?.invoke()
    }
}
