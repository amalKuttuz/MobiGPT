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
    private lateinit var modelPicker: View
    private lateinit var preview: ImageView
    private lateinit var shimmerPreview: ImagePreviewShimmerView
    private lateinit var promptBubble: TextView
    private lateinit var optionsPanel: LinearLayout
    private lateinit var optionsToggle: MaterialButton
    private lateinit var modelName: TextView
    private lateinit var modelMeta: TextView
    private lateinit var modelState: TextView
    private lateinit var stepsLabel: TextView
    private lateinit var generationInfo: TextView
    private lateinit var generationSpinner: ProgressBar
    private lateinit var assistantRow: LinearLayout
    private lateinit var conversationScroll: ScrollView
    private lateinit var composerScroll: ScrollView
    private lateinit var previewFrame: FrameLayout
    private lateinit var resultActions: LinearLayout
    private lateinit var emptyState: View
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
        // A real chat layout: compact inset-aware header, scrolling conversation,
        // and a composer that stays attached to the bottom above the keyboard.
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            clipToPadding = false
        }
        val toolbar = MaterialToolbar(this).apply {
            title = "Image Studio"
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
            setTitleTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            subtitle = null
            elevation = dp(1).toFloat()
            setContentInsetsRelative(dp(4), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }
        header.addView(toolbar, LinearLayout.LayoutParams(-1, dp(52)))
        // Match the main MobiGPT chat model selector: one full-width,
        // tappable model identity panel instead of a chip plus separate button.
        val modelCard = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(resolveColor(com.google.android.material.R.attr.colorOutlineVariant))
            setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            isClickable = true
            isFocusable = true
        }
        val modelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        val modelAvatar = TextView(this).apply {
            text = "✦"
            textSize = 18f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnPrimaryContainer))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(resolveColor(com.google.android.material.R.attr.colorPrimaryContainer))
            }
        }
        modelRow.addView(modelAvatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val modelText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            }
        }
        modelName = text(modelText, "Select image model", 14f, true)
        modelMeta = text(modelText, "Choose a local GGUF model", 11f, false)
        modelState = text(modelText, "MODEL REQUIRED", 10f, true)
        modelRow.addView(modelText)
        val modelChevron = TextView(this).apply {
            text = "›"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        modelRow.addView(modelChevron, LinearLayout.LayoutParams(dp(24), dp(40)))
        modelCard.addView(modelRow)
        modelPicker = modelCard
        modelCard.setOnClickListener {
            if (!stageBusy) modelsLauncher.launch(Intent(this@ImageStudioActivity, ImageModelsActivity::class.java))
        }
        val modelBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(10))
        }
        modelBar.addView(modelCard, LinearLayout.LayoutParams(-1, -2))
        header.addView(modelBar)
        page.addView(header)

        conversationScroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(0, dp(8), 0, dp(16))
            isVerticalScrollBarEnabled = false
        }
        val conversation = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }
        conversationScroll.addView(conversation, FrameLayout.LayoutParams(-1, -2))
        page.addView(conversationScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Empty state is intentionally small; it disappears once a prompt is sent.
        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(26), dp(12), dp(20))
        }
        val introIcon = TextView(this).apply {
            text = "✦"
            textSize = 32f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorPrimary))
        }
        intro.addView(introIcon, LinearLayout.LayoutParams(-1, -2))
        val introTitle = TextView(this).apply {
            text = "What would you like to create?"
            textSize = 19f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
        }
        intro.addView(introTitle)
        val introSubtitle = TextView(this).apply {
            text = "Your images are created locally on this device."
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(dp(12), dp(5), dp(12), 0)
        }
        intro.addView(introSubtitle)
        emptyState = intro
        conversation.addView(intro, marginParams(bottom = 12))

        promptBubble = TextView(this).apply {
            textSize = 14f
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(resolveColor(com.google.android.material.R.attr.colorSecondaryContainer))
            }
            visibility = View.GONE
            maxWidth = (resources.displayMetrics.widthPixels - dp(64)).coerceAtLeast(dp(180))
        }
        val userRow = LinearLayout(this).apply {
            gravity = Gravity.END
            addView(promptBubble, LinearLayout.LayoutParams(-2, -2))
        }
        conversation.addView(userRow, marginParams(bottom = 14))

        // Assistant response: status and image are one continuous chat message.
        assistantRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val assistantMark = TextView(this).apply {
            text = "✦"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorPrimary))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            }
        }
        assistantRow.addView(assistantMark, LinearLayout.LayoutParams(dp(30), dp(30)))
        val assistantContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) }
        }
        val statusTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusTitle = text(statusTitleRow, "Ready", 14f, true)
        generationSpinner = ProgressBar(this).apply {
            visibility = View.GONE
            isIndeterminate = true
        }
        statusTitle.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        statusTitleRow.addView(generationSpinner, LinearLayout.LayoutParams(dp(20), dp(20)))
        assistantContent.addView(statusTitleRow)
        statusDetail = text(assistantContent, "Choose a model and describe your image.", 12f, false)
        progress = LinearProgressIndicator(this).apply {
            visibility = View.GONE
            isIndeterminate = false
            max = 100
        }
        assistantContent.addView(progress, LinearLayout.LayoutParams(-1, dp(4)).apply {
            topMargin = dp(8)
            bottomMargin = dp(10)
        })

        previewFrame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            }
            clipToOutline = true
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Generated image preview"
        }
        val previewHeight = (resources.displayMetrics.widthPixels * 0.70f)
            .toInt().coerceIn(dp(190), dp(320))
        previewFrame.addView(preview, FrameLayout.LayoutParams(-1, previewHeight))
        shimmerPreview = ImagePreviewShimmerView(this).apply { visibility = View.GONE }
        previewFrame.addView(shimmerPreview, FrameLayout.LayoutParams(-1, previewHeight))
        assistantContent.addView(previewFrame, LinearLayout.LayoutParams(-1, -2))
        resultActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val save = MaterialButton(this).apply {
            text = "Save image"
            isEnabled = false
            minWidth = 0
            setIconResource(android.R.drawable.ic_menu_save)
            setOnClickListener {
                lastBitmap?.let { bitmap ->
                    if (saveToGallery(bitmap) != null) showStatus("Image saved", "Saved to Pictures/MobiGPT.", 100, false)
                    else showError("Could not save image", IllegalStateException("Android could not write the image to the gallery. Check available storage and try again."))
                }
            }
        }
        resultActions.addView(save)
        val resultSpacer = View(this)
        resultActions.addView(resultSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        val imageInfo = TextView(this).apply {
            text = "512 × 512"
            textSize = 11f
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        resultActions.addView(imageInfo)
        resultActions.visibility = View.GONE
        assistantContent.addView(resultActions)
        previewFrame.visibility = View.GONE
        preview.tag = save
        assistantRow.addView(assistantContent)
        assistantRow.visibility = View.GONE
        conversation.addView(assistantRow, marginParams(bottom = 12))

        // Compact fixed composer. Advanced controls expand only on request.
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(6))
            setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
            elevation = dp(8).toFloat()
        }
        composerScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        composerScroll.addView(composer, FrameLayout.LayoutParams(-1, -2))
        page.addView(composerScroll, LinearLayout.LayoutParams(-1, -2))
        val composerCard = MaterialCardView(this).apply {
            radius = dp(24).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(resolveColor(com.google.android.material.R.attr.colorOutlineVariant))
            setCardBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface))
        }
        composer.addView(composerCard)
        val composerInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(5), dp(8), dp(5))
        }
        composerCard.addView(composerInner)
        prompt = field("Describe your image…", 2).apply {
            minLines = 1
            maxLines = 5
            setPadding(dp(2), dp(7), dp(2), dp(5))
            background = null
        }
        composerInner.addView(prompt)
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        optionsToggle = MaterialButton(this).apply {
            text = "Options"
            minWidth = 0
            insetTop = 0
            insetBottom = 0
            backgroundTintList = android.content.res.ColorStateList.valueOf(resolveColor(com.google.android.material.R.attr.colorSurfaceVariant))
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface))
            setIconResource(android.R.drawable.ic_menu_manage)
            setOnClickListener {
                optionsPanel.visibility = if (optionsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                text = if (optionsPanel.visibility == View.VISIBLE) "Hide options" else "Options"
            }
        }
        actionRow.addView(optionsToggle, LinearLayout.LayoutParams(-2, dp(42)))
        generateButton = MaterialButton(this).apply {
            text = null
            contentDescription = "Generate image"
            tooltipText = "Generate image"
            minWidth = 0
            insetTop = 0
            insetBottom = 0
            iconSize = dp(22)
            cornerRadius = dp(24)
            setPadding(0, 0, 0, 0)
            setIconResource(com.keralatechreach.mobigpt.R.drawable.ic_send_24)
            iconTint = android.content.res.ColorStateList.valueOf(resolveColor(com.google.android.material.R.attr.colorOnPrimary))
            backgroundTintList = android.content.res.ColorStateList.valueOf(resolveColor(com.google.android.material.R.attr.colorPrimary))
            setOnClickListener { if (stageBusy) studioViewModel.cancel() else generate() }
        }
        actionRow.addView(generateButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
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
        steps = field("6", 1).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("6")
        }
        seed = field("-1", 1).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText("-1")
        }
        val stepsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            stepsLabel = label("Steps (4–8)")
            addView(stepsLabel)
            addView(promptLayout("6", steps))
        }
        val seedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
            addView(label("Seed (-1 = random)"))
            addView(promptLayout("Random", seed))
        }
        settings.addView(stepsBox)
        settings.addView(seedBox)
        optionsPanel.addView(settings)
        generationInfo = text(optionsPanel, "512 × 512 · CPU generation", 11f, false)

        val privacyNote = TextView(this).apply {
            text = "Runs locally on your device"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(4), 0, 0)
        }
        composer.addView(privacyNote)

        // Apply system-bar insets to the screen container, not the toolbar content.
        // This prevents the status bar from drawing over the title on edge-to-edge devices.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(page) { view, insets ->
            val imeType = androidx.core.view.WindowInsetsCompat.Type.ime()
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(imeType)
            val keyboardVisible = insets.isVisible(imeType)
            view.setPadding(0, bars.top, 0, if (keyboardVisible) max(bars.bottom, ime.bottom) else bars.bottom)
            composer.setPadding(dp(12), dp(8), dp(12), dp(6))
            val availableHeight = (view.height - if (keyboardVisible) ime.bottom else 0).coerceAtLeast(dp(240))
            val desiredHeight = if (keyboardVisible) minOf(composer.measuredHeight.coerceAtLeast(dp(120)), (availableHeight * 0.58f).toInt()) else ViewGroup.LayoutParams.WRAP_CONTENT
            val params = composerScroll.layoutParams
            if (params.height != desiredHeight) { params.height = desiredHeight; composerScroll.layoutParams = params }
            insets
        }
        val inputFocusListener = View.OnFocusChangeListener { focused, hasFocus ->
            if (hasFocus) composerScroll.post {
                val location = IntArray(2)
                focused.getLocationInWindow(location)
                val composerLocation = IntArray(2)
                composerScroll.getLocationInWindow(composerLocation)
                val bottom = location[1] - composerLocation[1] + focused.height
                if (bottom > composerScroll.height) composerScroll.smoothScrollBy(0, bottom - composerScroll.height + dp(16))
            }
        }
        listOf(prompt, negative, steps, seed).forEach { it.onFocusChangeListener = inputFocusListener }
        androidx.core.view.ViewCompat.requestApplyInsets(page)

        setContentView(page)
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
                    setBusy(state.busy, state.cancelling)
                    if (state.busy || state.bitmap != null || state.error != null) {
                        assistantRow.visibility = View.VISIBLE
                        emptyState.visibility = View.GONE
                    }
                    if (state.prompt.isNotBlank() && (state.busy || state.bitmap != null || state.error != null)) {
                        promptBubble.text = state.prompt
                        promptBubble.visibility = View.VISIBLE
                        emptyState.visibility = View.GONE
                    }
                    if (state.bitmap != null) {
                        lastRenderedBitmap = state.bitmap
                        lastBitmap = state.bitmap
                        preview.setImageBitmap(state.bitmap)
                        previewFrame.visibility = View.VISIBLE
                        resultActions.visibility = View.VISIBLE
                        (preview.tag as? MaterialButton)?.isEnabled = true
                        conversationScroll.post { conversationScroll.fullScroll(View.FOCUS_DOWN) }
                        if (studioViewModel.claimAutoSave()) {
                            val saved = saveToGallery(state.bitmap)
                            if (saved != null) {
                                (preview.tag as? MaterialButton)?.text = "Save another copy"
                                showStatus("Generation complete", "Image saved to Pictures/MobiGPT.", 100, false)
                            } else {
                                (preview.tag as? MaterialButton)?.text = "Save image"
                                showError("Image created, but could not save it", IllegalStateException("The image is ready in the preview. Check available storage, then use Save image to retry."))
                            }
                        }
                    }
                    if (state.error != null) {
                        conversationScroll.post { conversationScroll.fullScroll(View.FOCUS_DOWN) }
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
        modelName.text = selected?.name ?: "Select image model"
        modelMeta.text = selected?.let { "${formatBytes(it.bytes)} · GGUF · On-device" } ?: "Download or import a compatible GGUF"
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        modelState.text = when {
            selected == null -> "MODEL REQUIRED"
            !StableDiffusionEngine.isAvailable -> "ENGINE UNAVAILABLE"
            memory.totalMem < 6L * 1024L * 1024L * 1024L -> "LIMITED DEVICE MEMORY"
            else -> "READY · OFFLINE"
        }
        updateGenerateEnabled()
    }
    private fun updateGenerateEnabled() {
        if (stageBusy) {
            generateButton.isEnabled = !studioViewModel.state.value.cancelling
            return
        }
        val mem = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mem)
        generateButton.isEnabled = selected != null && StableDiffusionEngine.isAvailable && mem.totalMem >= 6L * 1024 * 1024 * 1024
    }
    private fun generate() {
        val model = selected ?: run { showStatus("No model selected", "Open Manage models and download or import a GGUF model.", null, false); return }
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        if (memory.availMem < 2200L * 1024L * 1024L) { showError("Not enough free memory", IllegalStateException("Only ${formatBytes(memory.availMem)} RAM is currently available. Close other apps or unload the chat model and retry.")); return }
        studioViewModel.generate(model.path)
    }
    private fun setBusy(value: Boolean, cancelling: Boolean = studioViewModel.state.value.cancelling) {
        stageBusy = value
        if (value) {
            assistantRow.visibility = View.VISIBLE
            emptyState.visibility = View.GONE
            conversationScroll.post { conversationScroll.fullScroll(View.FOCUS_DOWN) }
        }
        modelPicker.isEnabled = !value
        prompt.isEnabled = !value; negative.isEnabled = !value; steps.isEnabled = !value; seed.isEnabled = !value
        generateButton.setIconResource(if (value) com.keralatechreach.mobigpt.R.drawable.ic_stop_24 else com.keralatechreach.mobigpt.R.drawable.ic_send_24)
        generateButton.contentDescription = when { !value -> "Generate image"; cancelling -> "Stopping generation"; else -> "Stop generation" }
        generateButton.tooltipText = generateButton.contentDescription
        generateButton.alpha = if (cancelling) 0.65f else 1f
        previewFrame.visibility = if (value || lastBitmap != null) View.VISIBLE else View.GONE
        resultActions.visibility = if (lastBitmap != null) View.VISIBLE else View.GONE
        generationSpinner.visibility = if (value) View.VISIBLE else View.GONE
        shimmerPreview.visibility = if (value) View.VISIBLE else View.GONE
        if (value) shimmerPreview.startShimmer() else shimmerPreview.stopShimmer()
        updateGenerateEnabled()
    }
    private fun showStatus(title: String, detail: String, percent: Int?, active: Boolean) {
        statusTitle.text = title; statusDetail.text = detail
        progress.visibility = if (percent != null || active) View.VISIBLE else View.GONE
        progress.isIndeterminate = percent == null && active
        if (percent != null) progress.setProgressCompat(percent.coerceIn(0, 100), true)
    }
    private fun showError(title: String, error: Throwable) {
        assistantRow.visibility = View.VISIBLE
        emptyState.visibility = View.GONE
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
