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

    private lateinit var summaryTv: TextView
    private lateinit var submittedTv: TextView
    private lateinit var duplicateTv: TextView

    private val pickSheet = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val name = getFileName(uri)
        contentResolver.openInputStream(uri)?.use { stream ->
            val rows = SheetParser.parse(stream, name)
            TaskRunner.load(rows)
            Toast.makeText(this, "${rows.size} UID loaded", Toast.LENGTH_SHORT).show()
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

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(28, 24, 28, 24)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            layoutParams = LinearLayout.LayoutParams(96, 96).apply { rightMargin = 24 }
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(this).apply {
            text = "Nexora Bubble"
            textSize = 20f
            setTextColor(Color.WHITE)
        })
        summaryTv = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        titleBox.addView(summaryTv)
        header.addView(logo)
        header.addView(titleBox)
        root.addView(header)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 24 }
        }
        actions.addView(styledBtn("Upload Excel (.xlsx) / CSV", "#2563EB") { pickSheet.launch("*/*") })
        actions.addView(spacer(14))
        actions.addView(styledBtn("Enable Icon", "#0F766E") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                startService(Intent(this, FloatingBubbleService::class.java))
            }
        })
        actions.addView(spacer(14))
        actions.addView(styledBtn("Accessibility", "#334155") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(actions)

        submittedTv = box("#052E16", "#4ADE80")
        root.addView(label("Submitted", "#4ADE80"))
        root.addView(submittedTv)
        root.addView(spacer(10))
        root.addView(styledBtn("Copy Submitted", "#15803D") {
            copy("Submitted", ResultStore.submittedUids.joinToString("\n"))
        })

        duplicateTv = box("#450A0A", "#F87171")
        root.addView(label("Duplicate", "#F87171"))
        root.addView(duplicateTv)
        root.addView(spacer(10))
        root.addView(styledBtn("Copy Duplicate", "#B91C1C") {
            copy("Duplicate", ResultStore.duplicateUids.joinToString("\n"))
        })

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

    private fun styledBtn(text: String, hex: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.parseColor(hex))
        setPadding(24, 24, 24, 24)
        setOnClickListener { onClick() }
    }

    private fun label(text: String, hex: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.parseColor(hex))
        setPadding(0, 24, 0, 8)
    }

    private fun box(bgHex: String, fgHex: String) = TextView(this).apply {
        textSize = 13f
        setTextColor(Color.parseColor(fgHex))
        setBackgroundColor(Color.parseColor(bgHex))
        setPadding(22, 18, 22, 18)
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
        val state = if (TaskRunner.isRunning) "ON" else "OFF"
        summaryTv.text = "$state · Left: ${TaskRunner.queue.size} · Submitted: ${ResultStore.submittedUids.size} · Duplicate: ${ResultStore.duplicateUids.size}"
        submittedTv.text = ResultStore.submittedUids.joinToString("\n").ifEmpty { "None" }
        duplicateTv.text = ResultStore.duplicateUids.joinToString("\n").ifEmpty { "None" }
    }

    private fun copy(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label copied", Toast.LENGTH_SHORT).show()
    }
}
