package com.nexora.automator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusTv: TextView
    private lateinit var statsTv: TextView
    private lateinit var submittedTv: TextView
    private lateinit var duplicateTv: TextView
    private lateinit var failedTv: TextView
    private var loadedRows: List<TaskRow> = emptyList()

    private val pickSheet = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val name = getFileName(uri)
        contentResolver.openInputStream(uri)?.use { stream ->
            loadedRows = SheetParser.parse(stream, name)
            TaskRunner.load(loadedRows)
            Toast.makeText(this, "Loaded ${loadedRows.size} rows", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0B1120")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1120"))
            setPadding(36, 56, 36, 48)
        }

        // Header Card
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(28, 28, 28, 28)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            layoutParams = LinearLayout.LayoutParams(96, 96).apply { rightMargin = 24 }
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(this).apply {
            text = "Nexora Automator"
            textSize = 20f
            setTextColor(Color.WHITE)
        }
        statusTv = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        titleBox.addView(titleTv)
        titleBox.addView(statusTv)
        header.addView(logo)
        header.addView(titleBox)
        root.addView(header)

        // Actions Card
        val actionsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 24 }
        }

        val pickBtn = styledButton("Upload Excel (.xlsx) / CSV", "#2563EB") {
            pickSheet.launch("*/*")
        }
        val iconBtn = styledButton("Enable Floating Icon", "#0F766E") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } else {
                startService(Intent(this, FloatingBubbleService::class.java))
                Toast.makeText(this, "Icon active on screen", Toast.LENGTH_SHORT).show()
            }
        }
        val accBtn = styledButton("Accessibility Settings", "#334155") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        actionsCard.addView(pickBtn)
        actionsCard.addView(spacer(14))
        actionsCard.addView(iconBtn)
        actionsCard.addView(spacer(14))
        actionsCard.addView(accBtn)
        root.addView(actionsCard)

        // Stats Card
        statsTv = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setBackgroundResource(R.drawable.bg_card)
            setPadding(24, 22, 24, 22)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 24 }
        }
        root.addView(statsTv)

        // Submitted Box
        submittedTv = logBox("#052E16", "#22C55E")
        root.addView(sectionLabel("Submitted UIDs", "#4ADE80"))
        root.addView(submittedTv)
        root.addView(spacer(10))
        root.addView(styledButton("Copy Submitted", "#15803D") {
            copy("Submitted", ResultStore.submittedUids.joinToString("\n"))
        })

        // Duplicate Box (RED)
        duplicateTv = logBox("#450A0A", "#EF4444")
        root.addView(sectionLabel("Duplicate UIDs", "#F87171"))
        root.addView(duplicateTv)
        root.addView(spacer(10))
        root.addView(styledButton("Copy Duplicates", "#B91C1C") {
            copy("Duplicates", ResultStore.duplicateUids.joinToString("\n"))
        })

        // Failed Box
        failedTv = logBox("#1E293B", "#64748B")
        root.addView(sectionLabel("Failed / Retry Limit", "#94A3B8"))
        root.addView(failedTv)

        TaskRunner.onStateChanged = { runOnUiThread { refreshUi() } }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1120"))
            addView(root)
        })
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun styledButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(hexColor))
            setPadding(24, 26, 24, 26)
            setOnClickListener { onClick() }
        }
    }

    private fun sectionLabel(title: String, hexColor: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(Color.parseColor(hexColor))
            setPadding(0, 24, 0, 8)
        }
    }

    private fun logBox(bgHex: String, textHex: String): TextView {
        return TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor(textHex))
            setBackgroundColor(Color.parseColor(bgHex))
            setPadding(22, 18, 22, 18)
        }
    }

    private fun spacer(dp: Int) = android.view.View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (dp * resources.displayMetrics.density).toInt()
        )
    }

    private fun getFileName(uri: Uri): String {
        var name = ""
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: ""
            }
        }
        return name
    }

    private fun refreshUi() {
        val accState = if (BotAccessibilityService.isServiceEnabled()) "ACC: ON" else "ACC: OFF"
        val runState = if (TaskRunner.isRunning) "AUTO: ON" else "AUTO: OFF"
        statusTv.text = "$runState · $accState · Step: ${TaskRunner.step.name}"
        statsTv.text =
            "Queue: ${TaskRunner.queue.size}  |  Submitted: ${ResultStore.submittedUids.size}  |  Dup: ${ResultStore.duplicateUids.size}  |  Fail: ${ResultStore.failedEntries.size}"
        submittedTv.text = ResultStore.submittedUids.joinToString("\n").ifEmpty { "None" }
        duplicateTv.text = ResultStore.duplicateUids.joinToString("\n").ifEmpty { "None" }
        failedTv.text = ResultStore.failedEntries.joinToString("\n").ifEmpty { "None" }
    }

    private fun copy(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
    }
}
