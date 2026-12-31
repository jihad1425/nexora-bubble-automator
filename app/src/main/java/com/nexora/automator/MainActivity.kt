package com.nexora.automator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statsTv: TextView
    private lateinit var submittedBox: TextView
    private lateinit var duplicateBox: TextView
    private lateinit var failedBox: TextView
    private var loadedRows: List<TaskRow> = emptyList()

    private val pickSheet = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val fileName = getFileName(uri)
        contentResolver.openInputStream(uri)?.use { stream ->
            loadedRows = SheetParser.parse(stream, fileName)
            Toast.makeText(this, "Loaded ${loadedRows.size} rows ($fileName)", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statsTv = TextView(this).apply { textSize = 16f }
        submittedBox = TextView(this).apply {
            setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.parseColor("#1B5E20"))
            setTextColor(Color.WHITE)
        }
        duplicateBox = TextView(this).apply {
            setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setTextColor(Color.WHITE)
        }
        failedBox = TextView(this).apply {
            setPadding(20, 20, 20, 20)
            setBackgroundColor(Color.parseColor("#424242"))
            setTextColor(Color.WHITE)
        }

        val pickBtn = Button(this).apply {
            text = "Excel (.xlsx) / CSV ফাইল সিলেক্ট করুন"
            setOnClickListener { pickSheet.launch("*/*") }
        }
        val overlayBtn = Button(this).apply {
            text = "Overlay & Bubble চালু করুন"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java))
                }
            }
        }
        val loadQueueBtn = Button(this).apply {
            text = "Queue লোড করে Ready করুন"
            setOnClickListener {
                TaskRunner.start(loadedRows)
                refreshUi()
            }
        }
        val copySubBtn = Button(this).apply {
            text = "Submitted UIDs কপি (1-Click)"
            setOnClickListener { copyText("Submitted", ResultStore.submittedUids.joinToString("\n")) }
        }
        val copyDupBtn = Button(this).apply {
            text = "Duplicate UIDs কপি (1-Click)"
            setOnClickListener { copyText("Duplicates", ResultStore.duplicateUids.joinToString("\n")) }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            addView(pickBtn)
            addView(overlayBtn)
            addView(loadQueueBtn)
            addView(statsTv)
            addView(TextView(this@MainActivity).apply { text = "\nSubmitted UIDs:" })
            addView(submittedBox)
            addView(copySubBtn)
            addView(TextView(this@MainActivity).apply { text = "\nDuplicate UIDs (RED):" })
            addView(duplicateBox)
            addView(copyDupBtn)
            addView(TextView(this@MainActivity).apply { text = "\nFailed / Timeout:" })
            addView(failedBox)
        }
        setContentView(ScrollView(this).apply { addView(root) })
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun getFileName(uri: Uri): String {
        var name = ""
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx) ?: ""
            }
        }
        return name
    }

    private fun refreshUi() {
        statsTv.text =
            "Queue: ${TaskRunner.queue.size} | Submitted: ${ResultStore.submittedUids.size} | Duplicate: ${ResultStore.duplicateUids.size} | Failed: ${ResultStore.failedEntries.size}"
        submittedBox.text = ResultStore.submittedUids.joinToString("\n").ifEmpty { "None" }
        duplicateBox.text = ResultStore.duplicateUids.joinToString("\n").ifEmpty { "None" }
        failedBox.text = ResultStore.failedEntries.joinToString("\n").ifEmpty { "None" }
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label কপি হয়েছে", Toast.LENGTH_SHORT).show()
    }
}
