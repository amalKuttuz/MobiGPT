package com.keralatechreach.mobigpt.image

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.Locale

class ImageStudioActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var repository: ImageModelRepository
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private var busy = false

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Image Studio"
        repository = ImageModelRepository(this)
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
        }
        scroll.addView(root)
        setContentView(scroll)
        render()
    }

    private fun render() {
        root.removeAllViews()
        addText("Image Studio", 26f, true)
        addText("Offline image model manager", 14f, false)
        val info = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        addText(String.format(Locale.US, "RAM %.1f GB  ·  %s", info.totalMem / 1073741824.0,
            android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"), 13f, false)

        addText("Generate an image", 19f, true)
        val prompt = EditText(this).apply {
            hint = "Describe your image"
            minLines = 3
            isEnabled = false
        }
        root.addView(prompt, matchWrap())
        root.addView(Button(this).apply {
            text = "Generate"
            isEnabled = false
        }, matchWrap())
        addText(
            "Generation is not enabled yet. The Q-Dream bundles use an LCM sampler and a custom MNN pipeline; " +
                "MobiGPT's existing llama.cpp engine cannot run them. The CPU LCM pipeline and Qualcomm QNN " +
                "runtime still need to be integrated and tested.",
            13f, false
        )

        addText("Installed models", 19f, true)
        val installed = repository.installed()
        if (installed.isEmpty()) addText("No image models installed.", 13f, false)
        installed.forEach { addText("${it.name}  ·  ${formatBytes(it.bytes)}", 13f, false) }

        addText("Download models", 19f, true)
        addText("Downloads need internet and about 1–1.5 GB of free space per model.", 13f, false)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = if (busy) View.VISIBLE else View.GONE
        }
        root.addView(progress, matchWrap())
        status = addText(if (busy) "Working…" else "Ready.", 13f, false)

        ImageModelCatalog.models.forEach { model ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(android.R.drawable.dialog_holo_light_frame)
            }
            card.addView(TextView(this).apply {
                text = model.title; textSize = 16f; setTextColor(0xff202124.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = "${model.accelerator} · ${model.resolution}px · ${model.size}\n${model.note}"
                textSize = 12f; setTextColor(0xff666666.toInt()); setPadding(0, dp(4), 0, dp(4))
            })
            card.addView(Button(this).apply {
                text = if (model.requiresQnn) "Download NPU bundle (runtime pending)" else "Download CPU model"
                isEnabled = !busy
                setOnClickListener { confirmLicence(model) }
            })
            root.addView(card, matchWrap())
            root.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        }

        root.addView(Button(this).apply {
            text = "Import custom model bundle (.zip)"
            isEnabled = !busy
            setOnClickListener {
                importPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }
        }, matchWrap())
        root.addView(Button(this).apply {
            text = "Model source and licence"
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ImageModelCatalog.SOURCE))) }
        }, matchWrap())
    }

    private fun confirmLicence(model: ImageModelSpec) {
        val prefs = getSharedPreferences("image_model_licence", MODE_PRIVATE)
        if (prefs.getBoolean("qdream_licence_accepted_v1", false)) { download(model); return }
        AlertDialog.Builder(this)
            .setTitle("Model licence")
            .setMessage("Before downloading, agree to include the model licence and NOTICE files, credit Q-P1NG, and enforce the OpenRAIL use restrictions. Read the complete terms before using the model.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Read licence") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ImageModelCatalog.LICENSE_URL)))
            }
            .setPositiveButton("I agree") { _, _ ->
                prefs.edit().putBoolean("qdream_licence_accepted_v1", true).apply()
                download(model)
            }.show()
    }

    private fun download(model: ImageModelSpec) {
        setBusy(true, "Preparing ${model.title}…")
        lifecycleScope.launch {
            try {
                repository.download(model) { message -> runOnUiThread { if (::status.isInitialized) status.text = message } }
                setBusy(false, "Verified and installed ${model.title}.")
            } catch (e: Exception) {
                setBusy(false, "Download failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun importModel(uri: Uri) {
        setBusy(true, "Importing and verifying bundle…")
        lifecycleScope.launch {
            try {
                val name = repository.importZip(uri)
                setBusy(false, "Imported and verified $name.")
            } catch (e: Exception) {
                setBusy(false, "Import failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun setBusy(value: Boolean, message: String) {
        busy = value
        if (!isFinishing) runOnUiThread {
            render()
            status.text = message
        }
    }

    private fun addText(value: String, size: Float, bold: Boolean): TextView {
        val view = TextView(this).apply {
            text = value; textSize = size; setTextColor(0xff202124.toInt())
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(view, matchWrap())
        return view
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )
    private fun formatBytes(bytes: Long) = String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}