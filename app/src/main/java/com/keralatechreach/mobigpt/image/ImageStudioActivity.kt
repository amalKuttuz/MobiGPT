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
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max

class ImageStudioActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private lateinit var repository: ImageModelRepository
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var promptInput: EditText
    private lateinit var negativeInput: EditText
    private lateinit var stepsInput: EditText
    private lateinit var seedInput: EditText
    private lateinit var imagePreview: ImageView
    private lateinit var generateButton: Button
    private lateinit var cancelButton: Button
    private val engine = StableDiffusionEngine()
    private var selected: ImageModelRepository.Installed? = null
    private var contextHandle = 0L
    private var contextModelPath = ""
    private var busy = false
    private var generationJob: Job? = null
    private var contextReleaseJob: Job? = null
    private var steps = 6
    private var seed = -1L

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
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        scroll.addView(root)
        setContentView(scroll)
        render()
    }

    private fun render() {
        root.removeAllViews()
        addText("Image Studio", 26f, true)
        addText("Offline text-to-image · runs locally on your phone", 14f, false)

        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val totalRam = memory.totalMem / 1073741824.0
        addText(String.format(Locale.US, "RAM %.1f GB · %s", totalRam,
            android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"), 13f, false)

        if (!StableDiffusionEngine.isAvailable) {
            addText("Image engine is not packaged for this device ABI. The native engine is built for arm64-v8a and x86_64; chat remains available on other ABIs.", 13f, false)
        } else if (totalRam < 6.0) {
            addText("This model family needs a 64-bit device with at least 6 GB RAM. Generation is disabled on this device to avoid predictable out-of-memory failures.", 13f, false)
        }

        addText("Prompt", 17f, true)
        promptInput = EditText(this).apply {
            hint = "Describe the image you want to create"
            minLines = 3
            setText(promptInputText)
            isEnabled = !busy
        }
        promptInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                promptInputText = s?.toString().orEmpty()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(promptInput, matchWrap())
        addText("Negative prompt (optional)", 14f, false)
        negativeInput = EditText(this).apply {
            hint = "Things to avoid in the image"
            minLines = 2
            setText(negativePromptText)
            isEnabled = !busy
        }
        negativeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                negativePromptText = s?.toString().orEmpty()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(negativeInput, matchWrap())

        addText("Steps (4–8)", 14f, false)
        stepsInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(steps.toString())
            isEnabled = !busy
            addTextChangedListener(simpleWatcher { steps = it.toIntOrNull()?.coerceIn(4, 8) ?: 6 })
        }
        root.addView(stepsInput, matchWrap())
        addText("Seed (-1 for random)", 14f, false)
        seedInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(seed.toString())
            isEnabled = !busy
            addTextChangedListener(simpleWatcher { seed = it.toLongOrNull() ?: -1L })
        }
        root.addView(seedInput, matchWrap())

        addText("Selected model", 17f, true)
        addText(selected?.name ?: "Select or download a model below.", 13f, false)
        generateButton = Button(this).apply {
            text = if (busy) "Generating…" else "Generate image"
            isEnabled = !busy && selected != null && StableDiffusionEngine.isAvailable && totalRam >= 6.0
            setOnClickListener { generate() }
        }
        root.addView(generateButton, matchWrap())
        cancelButton = Button(this).apply {
            text = "Cancel generation"
            visibility = if (busy) View.VISIBLE else View.GONE
            setOnClickListener { if (contextHandle != 0L) engine.nativeCancel(contextHandle) }
        }
        root.addView(cancelButton, matchWrap())

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = if (busy) View.VISIBLE else View.GONE
        }
        root.addView(progress, matchWrap())
        status = addText(if (busy) "Preparing local inference…" else "Ready. No cloud service is used for generation.", 13f, false)

        imagePreview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(lastBitmap)
        }
        root.addView(imagePreview, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(280)
        ))

        addText("Download models", 19f, true)
        addText("Choose a quantized DreamShaper 8 LCM GGUF model. Downloads happen once; generation is offline afterwards.", 13f, false)
        ImageModelCatalog.models.forEach { model ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(android.R.drawable.dialog_holo_light_frame)
            }
            card.addView(TextView(this).apply {
                text = model.title
                textSize = 16f
                setTextColor(0xff202124.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = "${model.size} · ${model.ramGb} GB+ RAM recommended\n${model.note}"
                textSize = 12f
                setTextColor(0xff666666.toInt())
                setPadding(0, dp(4), 0, dp(4))
            })
            card.addView(Button(this).apply {
                text = if (repository.installed().any { it.name == "${model.id}.gguf" }) "Installed" else "Download model"
                isEnabled = !busy && text != "Installed"
                setOnClickListener { confirmLicence(model) }
            })
            card.addView(Button(this).apply {
                text = "Use this model"
                isEnabled = !busy && repository.installed().any { it.name == "${model.id}.gguf" }
                setOnClickListener {
                    selected = repository.installed().firstOrNull { it.name == "${model.id}.gguf" }
                    resetEngineContext()
                    render()
                }
            })
            root.addView(card, matchWrap())
            root.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        }

        addText("Installed / custom models", 19f, true)
        val installed = repository.installed()
        if (installed.isEmpty()) addText("No GGUF models installed.", 13f, false)
        installed.forEach { model ->
            root.addView(Button(this).apply {
                text = "Use ${model.name} · ${formatBytes(model.bytes)}"
                isEnabled = !busy
                setOnClickListener {
                    selected = model
                    resetEngineContext()
                    render()
                }
            }, matchWrap())
        }
        root.addView(Button(this).apply {
            text = "Import custom GGUF model"
            isEnabled = !busy
            setOnClickListener { importPicker.launch(arrayOf("application/octet-stream", "application/gguf")) }
        }, matchWrap())
        root.addView(Button(this).apply {
            text = "Save generated image to gallery"
            isEnabled = lastBitmap != null
            setOnClickListener { lastBitmap?.let { saveToGallery(it) } }
        }, matchWrap())
    }

    private var promptInputText = ""
    private var negativePromptText = ""
    private var lastBitmap: Bitmap? = null

    private fun confirmLicence(model: ImageModelSpec) {
        val prefs = getSharedPreferences("image_model_licence", MODE_PRIVATE)
        if (prefs.getBoolean("accepted_openrail_v1", false)) { download(model); return }
        AlertDialog.Builder(this)
            .setTitle("Model licence")
            .setMessage("This model is distributed under CreativeML OpenRAIL-M. Review the model card and licence. You must follow its use restrictions and retain the required attribution when redistributing the model.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Open model card") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(model.licenseUrl)))
            }
            .setPositiveButton("I agree") { _, _ ->
                prefs.edit().putBoolean("accepted_openrail_v1", true).apply()
                download(model)
            }.show()
    }

    private fun download(model: ImageModelSpec) {
        setBusy(true, "Connecting to Hugging Face…")
        lifecycleScope.launch {
            try {
                repository.download(model) { message -> runOnUiThread { if (::status.isInitialized) status.text = message } }
                setBusy(false, "Model downloaded and GGUF header verified.")
            } catch (e: Exception) {
                setBusy(false, "Download failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun importModel(uri: Uri) {
        setBusy(true, "Importing custom GGUF model…")
        lifecycleScope.launch {
            try {
                selected = repository.importGguf(uri)
                resetEngineContext()
                setBusy(false, "Custom GGUF model imported.")
            } catch (e: Exception) {
                setBusy(false, "Import failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun generate() {
        val model = selected ?: return
        promptInputText = promptInput.text?.toString().orEmpty().trim()
        negativePromptText = negativeInput.text?.toString().orEmpty().trim()
        steps = stepsInput.text?.toString()?.toIntOrNull()?.coerceIn(4, 8) ?: 6
        seed = seedInput.text?.toString()?.toLongOrNull() ?: -1L
        if (promptInputText.isBlank()) {
            status.text = "Enter a prompt first."
            return
        }
        val available = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(available)
        if (available.availMem < 2200L * 1024L * 1024L) {
            status.text = "Not enough free RAM. Close other apps or unload the chat model, then try again."
            return
        }
        setBusy(true, "Loading model and generating offline…")
        generationJob = lifecycleScope.launch {
            try {
                contextReleaseJob?.join()
                val bitmap = withContext(Dispatchers.IO) {
                    if (contextHandle == 0L || contextModelPath != model.path) {
                        val oldHandle = contextHandle
                        contextHandle = 0L
                        contextModelPath = ""
                        if (oldHandle != 0L) engine.nativeRelease(oldHandle)
                        contextHandle = engine.nativeCreateContext(model.path, minOf(4, max(1, Runtime.getRuntime().availableProcessors() - 2)))
                        contextModelPath = model.path
                    }
                    try {
                        engine.nativeGenerate(contextHandle, promptInputText, negativePromptText,
                            512, 512, steps, 1.5f, seed, object : StableDiffusionEngine.ProgressListener {
                                override fun onProgress(stage: String, completed: Int, total: Int) {
                                    runOnUiThread {
                                        if (::status.isInitialized) status.text = stage
                                        if (::progress.isInitialized && total > 0) progress.progress = (completed * 100 / total).coerceIn(0, 100)
                                    }
                                }
                            })
                    } finally {
                        // Do not free a native context while JNI generation is still using it.
                        if (isDestroyed || isFinishing) {
                            val oldHandle = contextHandle
                            contextHandle = 0L
                            contextModelPath = ""
                            if (oldHandle != 0L) engine.nativeRelease(oldHandle)
                        }
                    }
                }
                val generatedBitmap = bitmap ?: throw IllegalStateException("The image engine returned no image. Check the model file and generation logs.")
                lastBitmap = generatedBitmap
                imagePreview.setImageBitmap(generatedBitmap)
                val saved = saveToGallery(generatedBitmap)
                setBusy(false, if (saved != null) "Generated offline and saved to Pictures/MobiGPT." else "Generated offline. Gallery save failed.")
            } catch (e: Exception) {
                setBusy(false, "Generation failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    private fun resetEngineContext() {
        if (contextHandle != 0L) {
            val old = contextHandle
            contextHandle = 0L
            contextModelPath = ""
            contextReleaseJob = lifecycleScope.launch(Dispatchers.IO) { engine.nativeRelease(old) }
        }
    }

    private fun saveToGallery(bitmap: Bitmap): Uri? {
        return try {
            val displayName = "MobiGPT_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MobiGPT")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                contentResolver.openOutputStream(uri)?.use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                } ?: return null
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                uri
            } else {
                val inserted = MediaStore.Images.Media.insertImage(
                    contentResolver, bitmap, displayName, "Generated offline by MobiGPT"
                )
                inserted?.let(Uri::parse)
            }
        } catch (_: Exception) { null }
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

    private fun simpleWatcher(onChange: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            onChange(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: Editable?) {}
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )
    private fun formatBytes(bytes: Long) = String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        generationJob?.cancel()
        if (contextHandle != 0L && StableDiffusionEngine.isAvailable) {
            if (busy) {
                // Native generation owns this pointer until it returns; cancel now and
                // let the generation block's finally clause release it safely.
                engine.nativeCancel(contextHandle)
            } else {
                val old = contextHandle
                contextHandle = 0L
                contextModelPath = ""
                engine.nativeRelease(old)
            }
        }
        super.onDestroy()
    }
}
