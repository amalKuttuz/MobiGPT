package com.keralatechreach.mobigpt.image

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Model management UI. Inference is intentionally not advertised until a compatible
 * native MNN/QNN runtime is bundled and validated.
 */
class ImageStudioActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val executor = Executors.newSingleThreadExecutor()
    private val importZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importBundle(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Image Studio"
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        scroll.addView(content)
        setContentView(scroll)

        text("Image Studio", 26f, true)
        text("Offline model management", 14f, false)
        val ram = (getSystemService(ACTIVITY_SERVICE) as ActivityManager).memoryInfo.totalMem / (1024.0 * 1024 * 1024)
        text("Device RAM: %.1f GB · ABI: %s".format(ram, android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"), 13f, false)
        text("Models are downloaded once. Image generation runs offline after a compatible engine is installed.", 14f, false)
        button("Import custom model bundle (.zip)") { importZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
        text("Recommended downloadable models", 19f, true)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE }
        content.addView(progress)
        status = text("Ready. Downloads require an internet connection.", 13f, false)
        ImageModelCatalog.models.forEach { model ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundResource(android.R.drawable.dialog_holo_light_frame)
            }
            val name = TextView(this).apply { text = model.title; textSize = 16f; setTextColor(0xff202124.toInt()) }
            card.addView(name)
            val details = TextView(this).apply {
                text = "${model.accelerator} · ${model.resolution}px · ${model.size}\n${model.note}"
                textSize = 12f
                setTextColor(0xff666666.toInt())
                setPadding(0, dp(4), 0, dp(4))
            }
            card.addView(details)
            val action = Button(this).apply { text = "Download model"; setOnClickListener { downloadModel(model) } }
            card.addView(action)
            content.addView(card)
            val spacer = View(this); spacer.layoutParams = LinearLayout.LayoutParams(1, dp(10)); content.addView(spacer)
        }
        text("Generation engine not installed", 18f, true)
        text("The model catalogue and importer are available, but generating images is not enabled yet. MobiGPT still needs the native MNN CPU pipeline and device-specific Qualcomm QNN integration. Imported models are stored locally and are not sent to a server.", 14f, false)
        button("Open model source and licence") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ImageModelCatalog.SOURCE)))
        }
    }

    private fun downloadModel(model: ImageModelSpec) {
        setBusy(true, "Preparing ${model.title}…")
        executor.execute {
            try {
                val root = File(filesDir, "image-models")
                val target = File(root, model.folder)
                if (target.exists()) target.deleteRecursively()
                target.mkdirs()
                val api = URL("https://huggingface.co/api/models/${ImageModelCatalog.REPO}/tree/main/${model.folder}?recursive=true&expand=true")
                val entries = JSONArray(readUrl(api))
                val files = (0 until entries.length()).map { entries.getJSONObject(it) }
                    .filter { it.optString("type") == "file" }
                if (files.isEmpty()) throw IllegalStateException("No files found for this model bundle.")
                var completed = 0
                for (entry in files) {
                    val relative = entry.getString("path").removePrefix("${model.folder}/")
                    if (relative.isBlank() || relative.startsWith("/") || relative.split("/").any { it == ".." }) {
                        throw SecurityException("Unsafe model path returned by repository")
                    }
                    val destination = File(target, relative)
                    if (!destination.canonicalPath.startsWith(target.canonicalPath + File.separator)) {
                        throw SecurityException("Invalid model path")
                    }
                    destination.parentFile?.mkdirs()
                    val fileUrl = URL("https://huggingface.co/${ImageModelCatalog.REPO}/resolve/main/${entry.getString("path")}")
                    downloadFile(fileUrl, destination)
                    val lfs = entry.optJSONObject("lfs")
                    val expected = lfs?.optString("oid")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                    if (expected != null && sha256(destination) != expected) {
                        destination.delete()
                        throw IllegalStateException("Checksum verification failed for $relative")
                    }
                    completed++
                    updateStatus("Downloaded $completed / ${files.size} files for ${model.title}")
                }
                if (!File(target, "bundle.json").exists()) throw IllegalStateException("Bundle manifest is missing; model was not installed.")
                runOnUiThread { setBusy(false, "Installed ${model.title} in app-private storage.") }
            } catch (e: Exception) {
                runOnUiThread { setBusy(false, "Download failed: ${e.message ?: "unknown error"}") }
            }
        }
    }

    private fun importBundle(uri: Uri) {
        setBusy(true, "Importing custom bundle…")
        executor.execute {
            try {
                val root = File(filesDir, "image-models/custom-${System.currentTimeMillis()}")
                root.mkdirs()
                contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(BufferedInputStream(input)).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val name = entry.name
                            if (name.startsWith("/") || name.startsWith("\\") || name.split('/', '\\').any { it == ".." }) {
                                throw SecurityException("ZIP contains an unsafe path")
                            }
                            val output = File(root, name)
                            if (!output.canonicalPath.startsWith(root.canonicalPath + File.separator)) {
                                throw SecurityException("ZIP path escapes model directory")
                            }
                            if (entry.isDirectory) output.mkdirs() else {
                                output.parentFile?.mkdirs()
                                FileOutputStream(output).use { out -> zip.copyTo(out) }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                } ?: throw IllegalStateException("Unable to read selected ZIP")
                val manifest = File(root, "bundle.json")
                if (!manifest.exists()) {
                    root.deleteRecursively()
                    throw IllegalStateException("bundle.json is required. Import a Q-Dream-compatible bundle ZIP.")
                }
                val json = JSONObject(manifest.readText())
                if (!json.has("files")) {
                    root.deleteRecursively()
                    throw IllegalStateException("Bundle manifest has no file inventory.")
                }
                runOnUiThread { setBusy(false, "Custom bundle imported. Runtime compatibility will be checked when the image engine is added.") }
            } catch (e: Exception) {
                runOnUiThread { setBusy(false, "Import failed: ${e.message ?: "unknown error"}") }
            }
        }
    }

    private fun readUrl(url: URL): String {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 30000
            setRequestProperty("User-Agent", "MobiGPT-Android")
        }
        return try { connection.inputStream.bufferedReader().use { it.readText() } } finally { connection.disconnect() }
    }

    private fun downloadFile(url: URL, destination: File) {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 120000
            setRequestProperty("User-Agent", "MobiGPT-Android")
        }
        try {
            connection.inputStream.use { input -> FileOutputStream(destination).use { output -> input.copyTo(output) } }
        } finally { connection.disconnect() }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun setBusy(busy: Boolean, message: String) {
        runOnUiThread {
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            status.text = message
        }
    }
    private fun updateStatus(message: String) { runOnUiThread { status.text = message } }

    private fun text(value: String, size: Float, bold: Boolean): TextView {
        val view = TextView(this).apply {
            text = value; textSize = size; setTextColor(0xff202124.toInt())
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }
        content.addView(view)
        return view
    }
    private fun button(label: String, action: () -> Unit) {
        content.addView(Button(this).apply { text = label; setOnClickListener { action() } })
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }
}
