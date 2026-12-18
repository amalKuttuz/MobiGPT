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
import android.widget.FrameLayout
import android.graphics.drawable.GradientDrawable
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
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
    private val studioViewModel: ImageStudioViewModel by viewModels()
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
    private lateinit var shimmerPreview: ImagePreviewShimmerView
    private lateinit var promptBubble: TextView
    private lateinit var optionsPanel: LinearLayout
    private lateinit var optionsToggle: MaterialButton
    private lateinit var cancelButton: MaterialButton
    private lateinit var modelName: TextView
    private lateinit var modelMeta: TextView
    private lateinit var modelState: TextView
    private lateinit var stepsLabel: TextView
    private lateinit var generationInfo: TextView
    private var selected: ImageModelRepository.Installed? = null
    private var lastRenderedBitmap: Bitmap? = null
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
        bindState()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }
        val toolbar = MaterialToolbar(this).apply {
            title = "Image Studio"
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
            setTitleTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            subtitle = "Create images offline"
        }
        page.addView(toolbar, LinearLayout.LayoutParams(-1, dp(60)))

        val scroll = ScrollView(this).apply { clipToPadding = false; isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(18))
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)

        text(content, "What should we create?", 21f, true)
        text(content, "Describe an image and MobiGPT will create it on your phone.", 13f, false)

        val modelCard = card(content)
        val modelRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        modelCard.addView(modelRow)
        val modelInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        text(modelInfo, "IMAGE MODEL", 10f, true)
        modelName = text(modelInfo, "No model selected", 15f, true)
        modelMeta = text(modelInfo, "Download or import a model to begin", 12f, false)
        modelState = text(modelInfo, "Not ready", 11f, false)
        modelRow.addView(modelInfo)
        manageModelsButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Models"
            setOnClickListener { if (!stageBusy) modelsLauncher.launch(Intent(this@ImageStudioActivity, ImageModelsActivity::class.java)) }
        }
        modelRow.addView(manageModelsButton)

        // Conversation-style history: the submitted prompt is shown as a user bubble,
        // followed by the assistant's generation status and image result.
        val conversation = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(conversation, marginParams(top = 10))
        promptBubble = TextView(this).apply {
            textSize = 14f
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            }
            visibility = View.GONE
            maxWidth = resources.displayMetrics.widthPixels - dp(72)
        }
        val userRow = LinearLayout(this).apply { gravity = Gravity.END; addView(promptBubble, LinearLayout.LayoutParams(-2, -2)) }
        conversation.addView(userRow, marginParams(bottom = 10))

        val statusCard = card(conversation)
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val spinner = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        statusRow.addView(spinner, LinearLayout.LayoutParams(dp(22), dp(22)))
        val statusTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) } }
        statusTitle = text(statusTexts, "Ready", 14f, true)
        statusDetail = text(statusTexts, "Choose a model and enter a prompt.", 12f, false)
        statusRow.addView(statusTexts)
        statusCard.addView(statusRow)
        progress = LinearProgressIndicator(this).apply { visibility = View.GONE; isIndeterminate = false; max = 100 }
        statusCard.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(10) })

        val resultCard = card(conversation)
        text(resultCard, "MOBIGPT IMAGE", 10f, true)
        val previewFrame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            }
            clipToOutline = true
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            minimumHeight = dp(240)
            contentDescription = "Generated image preview"
        }
        previewFrame.addView(preview, FrameLayout.LayoutParams(-1, dp(300)))
        shimmerPreview = ImagePreviewShimmerView(this).apply { visibility = View.GONE }
        previewFrame.addView(shimmerPreview, FrameLayout.LayoutParams(-1, dp(300)))
        resultCard.addView(previewFrame, LinearLayout.LayoutParams(-1, dp(300)))
        previewPlaceholder = text(resultCard, "Your generated image will appear here.", 13f, false).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(8))
        }
        val save = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Save image"
            isEnabled = false
            setOnClickListener { lastBitmap?.let { bitmap -> if (saveToGallery(bitmap) != null) showStatus("Image saved", "Saved to Pictures/MobiGPT.", 100, false) else showError("Could not save image", IllegalStateException("Android could not write the image to the gallery. Check available storage and try again.")) } }
        }
        resultCard.addView(save)
        preview.tag = save

        // ChatGPT-style sticky composer at the bottom; advanced controls stay available
        // behind the options toggle instead of taking up the conversation area.
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            elevation = dp(8).toFloat()
        }
        page.addView(composer, LinearLayout.LayoutParams(-1, -2))
        val composerCard = MaterialCardView(this).apply {
            radius = dp(22).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(resolveColor(com.google.android.material.R.attr.colorOutlineVariant))
            setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }
        composer.addView(composerCard)
        val composerInner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)) }
        composerCard.addView(composerInner)
        prompt = field("Message Image Studio… describe your image", 2).apply {
            minLines = 1
            maxLines = 5
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        composerInner.addView(promptLayout("Describe your image", prompt))
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        optionsToggle = MaterialButton(this).apply {
            text = "＋ Options"
            setOnClickListener {
                optionsPanel.visibility = if (optionsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                text = if (optionsPanel.visibility == View.VISIBLE) "− Options" else "＋ Options"
            }
        }
        actionRow.addView(optionsToggle, LinearLayout.LayoutParams(0, -2, 1f))
        generateButton = MaterialButton(this).apply {
            text = "Generate"
            setIconResource(android.R.drawable.ic_menu_send)
            setOnClickListener { generate() }
        }
        actionRow.addView(generateButton)
        composerInner.addView(actionRow)

        optionsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, dp(4))
        }
        composerInner.addView(optionsPanel)
        text(optionsPanel, "NEGATIVE PROMPT", 10f, true)
        negative = field("Things to avoid in the image", 2)
        optionsPanel.addView(promptLayout("Optional", negative), marginParams(bottom = 8))
        val settings = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        steps = field("6", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("6") }
        seed = field("-1", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED; setText("-1") }
        val stepsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            stepsLabel = label("Steps (4–8)")
            addView(stepsLabel)
            addView(promptLayout("6", steps))
        }
        val seedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }; addView(label("Seed (-1 = random)")); addView(promptLayout("Random", seed)) }
        settings.addView(stepsBox); settings.addView(seedBox)
        optionsPanel.addView(settings)
        generationInfo = text(optionsPanel, "512 × 512 · LCM sampler · CPU generation", 11f, false)

        cancelButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Cancel generation"
            visibility = View.GONE
            setOnClickListener { studioViewModel.cancel() }
        }
        composer.addView(cancelButton, marginParams(top = 4))
        text(composer, "Runs locally · Your prompt and image stay on this device.", 10f, false)
        updateGenerateEnabled()
    }

    private fun bindState() {
        prompt.addTextChangedListener(watcher { studioViewModel.updatePrompt(it) })
        negative.addTextChangedListener(watcher { studioViewModel.updateNegativePrompt(it) })
        steps.addTextChangedListener(watcher { studioViewModel.updateSteps(it) })
        seed.addTextChangedListener(watcher { studioViewModel.updateSeed(it) })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                studioViewModel.state.collect { state ->
                    if (prompt.text?.toString() != state.prompt) prompt.setText(state.prompt)
                    if (negative.text?.toString() != state.negativePrompt) negative.setText(state.negativePrompt)
                    if (steps.text?.toString() != state.steps) steps.setText(state.steps)
                    if (seed.text?.toString() != state.seed) seed.setText(state.seed)
                    showStatus(state.statusTitle, state.statusDetail, state.progressPercent, state.busy)
                    setBusy(state.busy)
                    if (state.prompt.isNotBlank() && (state.busy || state.bitmap != null)) {
                        promptBubble.text = state.prompt
                        promptBubble.visibility = View.VISIBLE
                    }
                    if (state.bitmap != null) {
                        lastRenderedBitmap = state.bitmap
                        lastBitmap = state.bitmap
                        preview.setImageBitmap(state.bitmap)
                        previewPlaceholder.visibility = View.GONE
                        (preview.tag as? MaterialButton)?.isEnabled = true
                        if (studioViewModel.claimAutoSave()) {
                            val saved = saveToGallery(state.bitmap)
                            if (saved != null) showStatus("Generation complete", "Image saved to Pictures/MobiGPT.", 100, false)
                            else showError("Image created, but could not save it", IllegalStateException("The image is ready in the preview. Check available storage, then use Save image to retry."))
                        }
                    }
                    if (state.error != null) {
                        val error = state.error
                        studioViewModel.clearError()
                        showError("Image generation failed", IllegalStateException(error))
                    }
                }
            }
        }
    }

    private fun watcher(onChanged: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { onChanged(s?.toString().orEmpty()) }
        override fun afterTextChanged(s: Editable?) = Unit
    }

    private fun loadSelection() {
        val prefs = getSharedPreferences("image_studio", MODE_PRIVATE)
        val path = prefs.getString("selected_model_path", null)
        selected = repository.installed().firstOrNull { it.path == path }
            ?: repository.installed().firstOrNull()?.also { selected = it }
    }
    private fun persistSelection() { getSharedPreferences("image_studio", MODE_PRIVATE).edit().putString("selected_model_path", selected?.path).apply() }
    private fun updateModelCard() {
        selected?.let { studioViewModel.updateModelProfile(it.path) }
        val profile = selected?.let { ImageModelCatalog.profileForPath(it.path) }
        if (profile != null) {
            stepsLabel.text = "Steps (${profile.minSteps}–${profile.maxSteps})"
            steps.hint = profile.defaultSteps.toString()
            generationInfo.text = "512 × 512 · ${profile.sampler}" +
                (profile.scheduler?.let { " / $it" } ?: "") +
                " · CFG ${profile.guidanceScale} · CLIP skip ${if (profile.clipSkip > 0) profile.clipSkip else "model default"} · CPU"
        } else {
            stepsLabel.text = "Steps (4–8)"
            steps.hint = "6"
            generationInfo.text = "512 × 512 · LCM sampler · CPU generation"
        }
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
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        if (memory.availMem < 2200L * 1024L * 1024L) { showError("Not enough free memory", IllegalStateException("Only ${formatBytes(memory.availMem)} RAM is currently available. Close other apps or unload the chat model and retry.")); return }
        studioViewModel.generate(model.path)
    }
    private fun setBusy(value: Boolean) {
        stageBusy = value
        manageModelsButton.isEnabled = !value
        prompt.isEnabled = !value; negative.isEnabled = !value; steps.isEnabled = !value; seed.isEnabled = !value
        generateButton.isEnabled = !value && selected != null && StableDiffusionEngine.isAvailable
        cancelButton.visibility = if (value) View.VISIBLE else View.GONE
        shimmerPreview.visibility = if (value) View.VISIBLE else View.GONE
        if (value) shimmerPreview.startShimmer() else shimmerPreview.stopShimmer()
        if (value) previewPlaceholder.visibility = View.GONE else if (lastBitmap == null) previewPlaceholder.visibility = View.VISIBLE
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
    private fun marginParams(bottom: Int = 0, top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottom); topMargin = dp(top) }
    private fun resolveColor(attr: Int): Int { val a = theme.obtainStyledAttributes(intArrayOf(attr)); val c = a.getColor(0, 0xffeeeeee.toInt()); a.recycle(); return c }
    private fun formatBytes(n: Long) = String.format(Locale.US, "%.2f GB", n / 1073741824.0)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    override fun onDestroy() { super.onDestroy() }
}
