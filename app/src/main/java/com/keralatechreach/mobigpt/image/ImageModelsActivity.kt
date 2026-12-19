package com.keralatechreach.mobigpt.image

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class ImageModelsActivity : AppCompatActivity() {
    private lateinit var repository: ImageModelRepository
    private lateinit var list: LinearLayout
    private lateinit var catalog: LinearLayout
    private lateinit var operationCard: LinearLayout
    private lateinit var operationTitle: TextView
    private lateinit var operationDetail: TextView
    private lateinit var operationProgress: LinearProgressIndicator
    private lateinit var errorCard: LinearLayout
    private lateinit var errorText: TextView
    private var activeDownload = false

    private val importPicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importModel(uri) }

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); repository = ImageModelRepository(this); build(); renderModels() }

    private fun build() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(color(com.google.android.material.R.attr.colorSurface)) }
        page.addView(MaterialToolbar(this).apply { title = "Image Models"; setNavigationIcon(android.R.drawable.ic_media_previous); setNavigationOnClickListener { finish() }; setTitleTextColor(color(com.google.android.material.R.attr.colorOnSurface)); setBackgroundColor(color(com.google.android.material.R.attr.colorSurface)) }, LinearLayout.LayoutParams(-1, dp(56)))
        val scroll = ScrollView(this); list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(28)) }; scroll.addView(list); page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(page)
        text(list, "Your image models", 22f, true)
        text(list, "Choose a model for offline image generation, or import a custom GGUF file.", 13f, false)
        val compatibilityInfo = MaterialButton(this).apply {
            text = "How compatibility works  ⓘ"
            setOnClickListener {
                androidx.appcompat.app.AlertDialog.Builder(this@ImageModelsActivity)
                    .setTitle("Model compatibility")
                    .setMessage("A .gguf extension and valid GGUF header only confirm the container format. They do not prove that the file contains a supported image model.\n\nBUILT-IN MODEL: MobiGPT has a matching model profile. The native engine still validates it when loaded.\n\nCUSTOM MODEL: GGUF header detected; architecture is not yet confirmed. It may fail to load if it is not a supported Stable Diffusion model or uses unsupported components.\n\nCompatibility is fully confirmed only after the model loads successfully in the image engine.")
                    .setPositiveButton("Got it", null).show()
            }
        }
        list.addView(compatibilityInfo, LinearLayout.LayoutParams(-2, -2))
        operationCard = card(list); operationTitle = text(operationCard, "No active operation", 15f, true); operationDetail = text(operationCard, "Download and import status will appear here.", 12f, false)
        operationProgress = LinearProgressIndicator(this).apply { visibility = View.GONE; max = 100 }; operationCard.addView(operationProgress, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(10) }); operationCard.visibility = View.GONE
        errorCard = card(list); text(errorCard, "ERROR DETAILS", 11f, true); errorText = text(errorCard, "", 12f, false); errorCard.visibility = View.GONE
        catalog = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(catalog, LinearLayout.LayoutParams(-1, -2))
    }

    private fun renderModels() {
        catalog.removeAllViews()
        text(catalog, "INSTALLED", 18f, true)
        text(catalog, "Models saved on this device", 12f, false)
        val installed = repository.installed()
        val selectedPath = getSharedPreferences("image_studio", MODE_PRIVATE).getString("selected_model_path", null)
        if (installed.isEmpty()) text(catalog, "No models installed yet. Download a built-in model or import a GGUF file.", 13f, false)
        installed.forEach { model ->
            val profile = ImageModelCatalog.profileForPath(model.path)
            val isSelected = selectedPath == model.path
            val c = card(catalog)
            text(c, model.name, 16f, true)
            text(c, "\${formatBytes(model.bytes)} · GGUF · Stored offline", 12f, false)
            if (profile != null) {
                statusLine(c, "PROFILE MATCHED · LOAD TEST REQUIRED", 0xff2e7d32.toInt())
                text(c, "A MobiGPT generation profile matches this filename. Native engine compatibility is confirmed only after loading.", 12f, false)
            } else {
                statusLine(c, "GGUF HEADER VALID · ARCHITECTURE UNKNOWN", 0xffb26a00.toInt())
                text(c, "The file is a GGUF container, but its image-model architecture and required components have not been verified.", 12f, false)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            actions.addView(MaterialButton(this).apply {
                text = if (isSelected) "Selected" else "Use model"
                isEnabled = !isSelected && profile != null
                setOnClickListener {
                    getSharedPreferences("image_studio", MODE_PRIVATE).edit().putString("selected_model_path", model.path).apply()
                    setResult(RESULT_OK, Intent().putExtra("selected_model_path", model.path)); finish()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { text = "Details"; setOnClickListener { showInstalledDetails(model, profile != null) } })
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { text = "Delete"; setOnClickListener { confirmDelete(model) } })
            c.addView(actions)
        }
        text(catalog, "MODEL CATALOGUE", 18f, true)
        text(catalog, "Built-in models with MobiGPT generation profiles", 12f, false)
        ImageModelCatalog.models.forEach { spec ->
            val exists = installed.any { it.name == "${spec.id}.gguf" }
            val c = card(catalog)
            text(c, spec.title, 16f, true)
            statusLine(c, "MOBIGPT PROFILE AVAILABLE", 0xff2e7d32.toInt())
            text(c, "\${spec.size} · \${spec.ramGb} GB+ RAM recommended", 12f, false)
            text(c, spec.note, 12f, false)
            text(c, "GGUF · SD 1.5 family · Profile includes sampler and generation settings. Native load test is still required on the device.", 11f, false)
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            actions.addView(MaterialButton(this).apply { text = if (exists) "Installed" else "Download model"; isEnabled = !exists && !activeDownload; setOnClickListener { confirmLicence(spec) } }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { text = "Model card"; setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.licenseUrl))) } })
            c.addView(actions)
        }
        text(catalog, "CUSTOM IMPORT", 18f, true)
        val c = card(catalog)
        text(c, "Import a GGUF model", 15f, true)
        text(c, "MobiGPT checks the GGUF file header. A valid header does not guarantee that the model architecture is supported by the image engine.", 12f, false)
        c.addView(MaterialButton(this).apply { text = "Choose .gguf file"; isEnabled = !activeDownload; setOnClickListener { importPicker.launch(arrayOf("application/octet-stream", "application/gguf")) } })
    }

    private fun statusLine(parent: LinearLayout, label: String, tint: Int) {
        val chip = TextView(this).apply {
            text = label
            textSize = 10f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(tint)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor((tint and 0x00ffffff) or 0x16000000)
            }
        }
        parent.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5); bottomMargin = dp(5) })
    }

    private fun showInstalledDetails(model: ImageModelRepository.Installed, hasProfile: Boolean) {
        val message = if (hasProfile) {
            "A MobiGPT model profile was matched to this filename. The profile supplies generation settings, but successful native loading is the final compatibility check.\n\nIf loading fails, the model may use unsupported or missing components."
        } else {
            "GGUF header: valid.\nImage architecture: unknown.\nGeneration profile: none matched.\n\nThis file may be a language-model GGUF or an image model variant unsupported by the current engine. It is not marked compatible until the native image engine can load it."
        }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(model.name).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun confirmLicence(spec: ImageModelSpec) {
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Review model licence")
            .setMessage("Review the model card and applicable licence/restrictions before downloading. This model's profile has not yet been runtime-verified on your device.")
            .setNegativeButton("Cancel", null).setNeutralButton("Open model card") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.licenseUrl))) }
            .setPositiveButton("Agree & download") { _, _ -> startDownload(spec) }.show()
    }
    private fun startDownload(spec: ImageModelSpec) {
        if (activeDownload) return
        activeDownload = true; errorCard.visibility = View.GONE; operationCard.visibility = View.VISIBLE
        operationTitle.text = "Connecting to Hugging Face"; operationDetail.text = "Checking file size and available storage…"; operationProgress.isIndeterminate = true; operationProgress.visibility = View.VISIBLE
        renderModels()
        lifecycleScope.launch {
            try {
                repository.download(spec) { p -> runOnUiThread {
                    when (p.stage) {
                        "verifying" -> { operationTitle.text = "Verifying model file"; operationDetail.text = "Checking GGUF format and SHA-256 integrity…"; operationProgress.isIndeterminate = true }
                        "installing" -> { operationTitle.text = "Installing model"; operationDetail.text = "Moving the verified model into private storage…"; operationProgress.isIndeterminate = true }
                        else -> {
                            operationTitle.text = "Downloading ${spec.title}"
                            operationProgress.isIndeterminate = false
                            operationProgress.setProgressCompat(p.percent, true)
                            operationDetail.text = "${formatBytes(p.downloaded)} / ${formatBytes(p.total)} · ${p.speedText} · ${p.percent}%"
                        }
                    }
                } }
                operationTitle.text = "Verifying and installing model"; operationDetail.text = "Download finished. Checking GGUF header and SHA-256…"
                operationProgress.isIndeterminate = true
                operationTitle.text = "Model installed and verified"; operationDetail.text = "${spec.title} is ready for offline generation."
                operationProgress.isIndeterminate = false; operationProgress.setProgressCompat(100, true)
            } catch (e: Exception) { showError("Model download failed", e) }
            finally { activeDownload = false; renderModels() }
        }
    }
    private fun importModel(uri: Uri) {
        activeDownload = true; errorCard.visibility = View.GONE; operationCard.visibility = View.VISIBLE; operationTitle.text = "Importing custom model"; operationDetail.text = "Copying file and checking GGUF header…"; operationProgress.visibility = View.VISIBLE; operationProgress.isIndeterminate = true
        lifecycleScope.launch { try {
            val model = repository.importGguf(uri); operationTitle.text = "Import complete"; operationDetail.text = "${model.name} · ${formatBytes(model.bytes)}. Select it with “Use this model”."; operationProgress.visibility = View.GONE
        } catch (e: Exception) { showError("Model import failed", e) } finally { activeDownload = false; renderModels() } }
    }
    private fun showError(title: String, e: Throwable) {
        val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        android.util.Log.e("ImageModels", title, e); errorCard.visibility = View.VISIBLE; errorText.text = "$title\n$detail"
        operationTitle.text = title; operationDetail.text = "The operation did not complete. Review the error details below."; operationProgress.visibility = View.GONE
        com.google.android.material.snackbar.Snackbar.make(findViewById(android.R.id.content), "$title: $detail", com.google.android.material.snackbar.Snackbar.LENGTH_LONG).setAction("Details") { androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton("OK", null).show() }.show()
    }
    private fun confirmDelete(model: ImageModelRepository.Installed) {
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Delete model?").setMessage("Delete ${model.name} from this device?")
            .setNegativeButton("Keep", null).setPositiveButton("Delete") { _, _ ->
                if (getSharedPreferences("image_studio", MODE_PRIVATE).getString("selected_model_path", null) == model.path) getSharedPreferences("image_studio", MODE_PRIVATE).edit().remove("selected_model_path").apply()
                if (java.io.File(model.path).delete()) renderModels() else showError("Could not delete model", IllegalStateException("Android could not remove the model file."))
            }.show()
    }
    private fun card(parent: LinearLayout): LinearLayout {
        val wrapper = MaterialCardView(this).apply { radius = dp(16).toFloat(); cardElevation = 0f; strokeWidth = dp(1); setStrokeColor(color(com.google.android.material.R.attr.colorOutlineVariant)); setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurface)) }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)) }
        wrapper.addView(inner); parent.addView(wrapper, params(10)); return inner
    }
    private fun text(parent: LinearLayout, s: String, size: Float, bold: Boolean): TextView = TextView(this).apply { text = s; textSize = size; setTextColor(color(if (bold) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant)); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(3), 0, dp(3)); parent.addView(this, LinearLayout.LayoutParams(-1, -2)) }
    private fun params(bottom: Int) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }
    private fun color(attr: Int): Int { val a = theme.obtainStyledAttributes(intArrayOf(attr)); val c = a.getColor(0, 0xffeeeeee.toInt()); a.recycle(); return c }
    private fun formatBytes(n: Long) = String.format(Locale.US, "%.2f GB", n / 1073741824.0)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
