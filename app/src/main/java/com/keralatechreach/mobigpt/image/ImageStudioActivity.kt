package com.keralatechreach.mobigpt.image

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max

class ImageStudioActivity : AppCompatActivity() {
    private lateinit var repository: ImageModelRepository
    private lateinit var prompt: TextInputEditText
    private lateinit var negative: TextInputEditText
    private lateinit var steps: TextInputEditText
    private lateinit var seed: TextInputEditText
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var generateButton: MaterialButton
    private lateinit var manageModelsButton: MaterialButton
    private lateinit var preview: ImageView
    private lateinit var previewPlaceholder: TextView
    private lateinit var modelName: TextView
    private lateinit var modelMeta: TextView
    private lateinit var modelState: TextView
    private var selected: ImageModelRepository.Installed? = null
    private val engine = StableDiffusionEngine()
    private var contextHandle = 0L
    private var contextModelPath = ""
    private var generationJob: Job? = null
    private var lastBitmap: Bitmap? = null
    private var stageBusy = false

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            showStatus("Importing model", "Copying and validating the GGUF file…", null, false)
            try {
                selected = repository.importGguf(uri)
                persistSelection()
                updateModelCard()
                showStatus("Model imported", "Your model is ready to use offline.", 100, false)
            } catch (e: Exception) {
                showError("Model import failed", e)
            }
        }
    }

    private val modelsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        loadSelection()
        updateModelCard()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ImageModelRepository(this)
        loadSelection()
        buildScreen()
        updateModelCard()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface)) }
        val toolbar = MaterialToolbar(this).apply {
            title = "Image Studio"
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
            setTitleTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }
        page.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)

        text(content, "Create images on your device", 20f, true)
        text(content, "Offline text-to-image generation. Your prompt and image stay on this phone.", 13f, false)

        val modelCard = card(content)
        val modelRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        modelCard.addView(modelRow)
        val modelInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        text(modelInfo, "IMAGE MODEL", 11f, true)
        modelName = text(modelInfo, "No model selected", 16f, true)
        modelMeta = text(modelInfo, "Download or import a model to begin", 12f, false)
        modelState = text(modelInfo, "Not ready", 12f, false)
        modelRow.addView(modelInfo)
        manageModelsButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Manage models"
            setOnClickListener { if (!stageBusy) modelsLauncher.launch(Intent(this@ImageStudioActivity, ImageModelsActivity::class.java)) }
        }
        modelRow.addView(manageModelsButton)

        text(content, "Prompt", 15f, true)
        prompt = field("Describe the image you want to create", 4)
        content.addView(promptLayout("Image description", prompt), marginParams(bottom = 12))
        text(content, "Negative prompt", 15f, true)
        negative = field("What should not appear in the image", 2)
        content.addView(promptLayout("Optional", negative), marginParams(bottom = 14))

        val settings = card(content)
        text(settings, "GENERATION SETTINGS", 11f, true)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        steps = field("6", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("6") }
        seed = field("-1 = random", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED; setText("-1") }
        val a = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f); addView(label("Steps (4–8)")); addView(promptLayout("6", steps)) }
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f); addView(label("Seed")); addView(promptLayout("Random", seed)) }
        row.addView(a); row.addView(b); settings.addView(row)
        text(settings, "512 × 512 · LCM sampler · 4–8 steps", 12f, false)

        val statusCard = card(content)
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val spinner = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        statusRow.addView(spinner, LinearLayout.LayoutParams(dp(22), dp(22)))
        val statusTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) } }
        statusTitle = text(statusTexts, "Ready", 14f, true)
        statusDetail = text(statusTexts, "Choose a model and enter a prompt.", 12f, false)
        statusRow.addView(statusTexts)
        statusCard.addView(statusRow)
        progress = LinearProgressIndicator(this).apply { visibility = View.GONE; isIndeterminate = false; max = 100 }
        statusCard.addView(progress, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(12) })

        generateButton = MaterialButton(this).apply {
            text = "Generate image"
            setIconResource(android.R.drawable.ic_menu_camera)
            setOnClickListener { generate() }
        }
        content.addView(generateButton, marginParams(bottom = 8))
        val cancel = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Cancel generation"
            visibility = View.GONE
            setOnClickListener { generationJob?.cancel(); if (contextHandle != 0L) engine.nativeCancel(contextHandle); showStatus("Cancelling", "Stopping the native generation safely…", null, true) }
        }
        content.addView(cancel, marginParams(bottom = 14))
        generateButton.tag = cancel

        val resultCard = card(content)
        text(resultCard, "RESULT", 11f, true)
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            minimumHeight = dp(220)
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            contentDescription = "Generated image preview"
        }
        resultCard.addView(preview, LinearLayout.LayoutParams(-1, dp(300)))
        previewPlaceholder = text(resultCard, "Your generated image will appear here.", 13f, false).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(12), dp(8), dp(12)) }
        val save = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Save image to gallery"
            isEnabled = false
            setOnClickListener { lastBitmap?.let { bitmap -> if (saveToGallery(bitmap) != null) showStatus("Image saved", "Saved to Pictures/MobiGPT.", 100, false) else showError("Could not save image", IllegalStateException("Android could not write the image to the gallery. Check available storage and try again.")) } }
        }
        resultCard.addView(save)
        preview.tag = save
        text(content, "Tip: first generation can take longer while the model is loaded into memory.", 12f, false)
        updateGenerateEnabled()
    }

    private fun loadSelection() {
        val prefs = getSharedPreferences("image_studio", MODE_PRIVATE)
        val path = prefs.getString("selected_model_path", null)
        selected = repository.installed().firstOrNull { it.path == path }
            ?: repository.installed().firstOrNull()?.also { selected = it }
    }
    private fun persistSelection() { getSharedPreferences("image_studio", MODE_PRIVATE).edit().putString("selected_model_path", selected?.path).apply() }
    private fun updateModelCard() {
        modelName.text = selected?.name ?: "No model selected"
        modelMeta.text = selected?.let { "${formatBytes(it.bytes)} · Stored on this device" } ?: "Download or import a model to begin"
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        modelState.text = when {
            selected == null -> "Model required · Download or import a GGUF model"
            !StableDiffusionEngine.isAvailable -> "Engine unavailable · Native image library did not load in this build"
            memory.totalMem < 6L * 1024L * 1024L * 1024L -> "Limited device memory · 6 GB RAM recommended"
            else -> "Ready to generate offline"
        }
        updateGenerateEnabled()
    }
    private fun updateGenerateEnabled() {
        val mem = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        generateButton.isEnabled = !stageBusy && selected != null && StableDiffusionEngine.isAvailable && mem.totalMem >= 6L * 1024 * 1024 * 1024
    }
    private fun generate() {
        val model = selected ?: run { showStatus("No model selected", "Open Manage models and download or import a GGUF model.", null, false); return }
        val promptText = prompt.text?.toString()?.trim().orEmpty()
        if (promptText.isBlank()) { prompt.error = "Enter an image description"; prompt.requestFocus(); showError("Prompt is required", IllegalArgumentException("Enter a description before generating.")); return }
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        if (memory.availMem < 2200L * 1024L * 1024L) { showError("Not enough free memory", IllegalStateException("Only ${formatBytes(memory.availMem)} RAM is currently available. Close other apps or unload the chat model and retry.")); return }
        val stepsValue = steps.text?.toString()?.toIntOrNull()?.coerceIn(4, 8) ?: 6
        val seedValue = seed.text?.toString()?.toLongOrNull() ?: -1L
        val negativeText = negative.text?.toString().orEmpty()
        generationJob = lifecycleScope.launch {
            setBusy(true)
            try {
                showStatus("Loading model into memory", "Reading model weights. This may take a while on the first run.", null, true)
                val bitmap = withContext(Dispatchers.IO) {
                    if (contextHandle == 0L || contextModelPath != model.path) {
                        val old = contextHandle; contextHandle = 0L; contextModelPath = ""
                        if (old != 0L) engine.nativeRelease(old)
                        val handle = engine.nativeCreateContext(model.path, minOf(4, max(1, Runtime.getRuntime().availableProcessors() - 2)))
                        check(handle != 0L) { "Native engine returned an empty model context. Check device compatibility and model integrity." }
                        contextHandle = handle; contextModelPath = model.path
                    }
                    engine.nativeGenerate(contextHandle, promptText, negativeText, 512, 512, stepsValue, 1.5f, seedValue,
                        object : StableDiffusionEngine.ProgressListener {
                            override fun onProgress(stage: String, completed: Int, total: Int) {
                                runOnUiThread {
                                    showStatus(stage.ifBlank { "Generating image" }, if (total > 0) "Generation step $completed of $total" else "Image engine is working…", if (total > 0) completed * 100 / total else null, true)
                                }
                            }
                        })
                }
                val image = bitmap ?: error("The native image engine returned no image. Review the device log and confirm the GGUF model is supported.")
                lastBitmap = image
                preview.setImageBitmap(image)
                previewPlaceholder.visibility = View.GONE
                (preview.tag as? MaterialButton)?.isEnabled = true
                val saved = saveToGallery(image)
                if (saved != null) showStatus("Generation complete", "Image saved to Pictures/MobiGPT.", 100, false)
                else showError("Image created, but could not save it", IllegalStateException("The image is ready in the preview. Check available storage, then use Save image to retry."))
            } catch (e: kotlinx.coroutines.CancellationException) {
                showStatus("Generation cancelled", "The generation was stopped. You can edit the prompt and try again.", null, false)
            } catch (e: Exception) {
                showError("Image generation failed", e)
            } finally { setBusy(false) }
        }
    }
    private fun setBusy(value: Boolean) {
        stageBusy = value
        manageModelsButton.isEnabled = !value
        prompt.isEnabled = !value; negative.isEnabled = !value; steps.isEnabled = !value; seed.isEnabled = !value
        generateButton.isEnabled = !value && selected != null && StableDiffusionEngine.isAvailable
        (generateButton.tag as? View)?.visibility = if (value) View.VISIBLE else View.GONE
        updateGenerateEnabled()
    }
    private fun showStatus(title: String, detail: String, percent: Int?, active: Boolean) {
        statusTitle.text = title; statusDetail.text = detail
        progress.visibility = if (percent != null || active) View.VISIBLE else View.GONE
        progress.isIndeterminate = percent == null && active
        if (percent != null) progress.setProgressCompat(percent.coerceIn(0, 100), true)
    }
    private fun showError(title: String, error: Throwable) {
        val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        showStatus(title, message, null, false)
        android.util.Log.e("ImageStudio", title, error)
        com.google.android.material.snackbar.Snackbar.make(findViewById(android.R.id.content), "$title: $message", com.google.android.material.snackbar.Snackbar.LENGTH_LONG).setAction("Details") {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
        }.show()
    }
    private fun saveToGallery(bitmap: Bitmap): Uri? {
        var pendingUri: Uri? = null
        return try {
            val name = "MobiGPT_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MobiGPT"); put(MediaStore.Images.Media.IS_PENDING, 1) }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("Could not create a gallery image entry.")
                pendingUri = uri
                val stream = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("Could not open the gallery image for writing.")
                stream.use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IllegalStateException("PNG encoding failed.") }
                values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0); contentResolver.update(uri, values, null, null); pendingUri = null; uri
            } else MediaStore.Images.Media.insertImage(contentResolver, bitmap, name, "Generated offline")?.let(Uri::parse)
                ?: throw IllegalStateException("Could not save the generated image to the gallery.")
        } catch (e: Exception) { pendingUri?.let { runCatching { contentResolver.delete(it, null, null) } }; android.util.Log.e("ImageStudio", "Gallery save failed", e); null }
    }

    private fun field(hintText: String, lines: Int) = TextInputEditText(this).apply { hint = hintText; minLines = lines; gravity = Gravity.TOP; textSize = 14f }
    private fun promptLayout(hint: String, input: TextInputEditText) = TextInputLayout(this).apply { this.hint = hint; boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE; addView(input, LinearLayout.LayoutParams(-1, -2)) }
    private fun label(s: String) = TextView(this).apply { text = s; textSize = 12f; setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant)); setPadding(0, dp(8), 0, dp(4)) }
    private fun text(parent: LinearLayout, s: String, size: Float, bold: Boolean): TextView = TextView(this).apply { text = s; textSize = size; setTextColor(resolveColor(if (bold) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant)); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(3), 0, dp(3)); parent.addView(this, LinearLayout.LayoutParams(-1, -2)) }
    private fun card(parent: LinearLayout): LinearLayout {
        val wrapper = MaterialCardView(this).apply { radius = dp(16).toFloat(); cardElevation = 0f; strokeWidth = dp(1); setStrokeColor(resolveColor(com.google.android.material.R.attr.colorOutlineVariant)); setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface)) }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14)) }
        wrapper.addView(inner); parent.addView(wrapper, marginParams(bottom = 10)); return inner
    }
    private fun marginParams(bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }
    private fun resolveColor(attr: Int): Int { val a = theme.obtainStyledAttributes(intArrayOf(attr)); val c = a.getColor(0, 0xffeeeeee.toInt()); a.recycle(); return c }
    private fun formatBytes(n: Long) = String.format(Locale.US, "%.2f GB", n / 1073741824.0)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onDestroy() { generationJob?.cancel(); if (contextHandle != 0L && !stageBusy) engine.nativeRelease(contextHandle); super.onDestroy() }
}
