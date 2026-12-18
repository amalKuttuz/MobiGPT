package com.keralatechreach.mobigpt.image

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import android.os.SystemClock

data class ModelDownloadProgress(val downloaded: Long, val total: Long, val percent: Int, val bytesPerSecond: Long, val stage: String = "downloading") { val speedText: String get() = String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSecond / 1048576.0) }

class ImageModelRepository(private val context: Context) {
    private val root = File(context.filesDir, "image-models").apply { mkdirs() }
    data class Installed(val name: String, val path: String, val bytes: Long)
    private data class RemoteFile(val size: Long, val sha256: String?)

    fun installed(): List<Installed> = root.listFiles()
        ?.filter { it.isFile && it.extension.equals("gguf", true) && isGguf(it) }
        ?.map { Installed(it.name, it.absolutePath, it.length()) }
        ?.sortedBy { it.name.lowercase() } ?: emptyList()

    suspend fun download(spec: ImageModelSpec, progress: (ModelDownloadProgress) -> Unit) = withContext(Dispatchers.IO) {
        val target = File(root, "${spec.id}.gguf")
        if (target.isFile && isGguf(target)) return@withContext
        val remote = readRemoteFile(spec.repo, spec.fileName)
        require(remote.size > 0) { "Hugging Face did not report a valid model file size." }
        spec.expectedSizeBytes?.let { expected ->
            require(remote.size == expected) { "The model file size changed. Download stopped to protect model integrity." }
        }
        spec.expectedSha256?.let { expected ->
            require(remote.sha256?.equals(expected, ignoreCase = true) == true) { "The model repository SHA-256 does not match the verified catalogue value." }
        }
        require(root.usableSpace > remote.size + 256L * 1024L * 1024L) { "Insufficient free storage for this model." }
        val temp = File(root, ".${spec.id}.partial").apply { delete() }
        try {
            val encoded = spec.fileName.split('/').joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            val url = URL("https://huggingface.co/${spec.repo}/resolve/main/$encoded")
            downloadFile(url, temp, remote.size, progress)
            progress(ModelDownloadProgress(remote.size, remote.size, 100, 0L, "verifying"))
            require(isGguf(temp)) { "Downloaded file is not a valid GGUF model." }
            remote.sha256?.let { require(hash(temp).equals(it, true)) { "Model SHA-256 verification failed." } }
            progress(ModelDownloadProgress(remote.size, remote.size, 100, 0L, "installing"))
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Could not install the model." }
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }

    suspend fun importGguf(uri: Uri): Installed = withContext(Dispatchers.IO) {
        val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?: "custom-model.gguf"
        require(displayName.endsWith(".gguf", true)) { "Choose a .gguf model file." }
        val temp = File(root, ".custom-${System.currentTimeMillis()}.partial")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot open selected model file." }
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 10L * 1024L * 1024L * 1024L) { "Model file exceeds the 10 GB import limit." }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(isGguf(temp)) { "The selected file does not contain a GGUF header." }
            val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
            val target = File(root, "custom-${System.currentTimeMillis()}-$safeName")
            check(temp.renameTo(target)) { "Could not save imported model." }
            Installed(target.name, target.absolutePath, target.length())
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }

    private fun readRemoteFile(repo: String, fileName: String): RemoteFile {
        val url = URL("https://huggingface.co/api/models/$repo/tree/main?recursive=true&expand=true")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "MobiGPT-Android")
            require(connection.responseCode in 200..299) { "Model catalogue request failed (HTTP ${connection.responseCode})." }
            JsonReader(connection.inputStream.reader()).use { reader ->
                reader.beginArray()
                while (reader.hasNext()) {
                    var path: String? = null
                    var size = 0L
                    var sha: String? = null
                    reader.beginObject()
                    while (reader.hasNext()) when (reader.nextName()) {
                        "path" -> path = reader.nextString()
                        "size" -> size = if (reader.peek() == JsonToken.NUMBER) reader.nextLong() else {
                            reader.skipValue(); 0L
                        }
                        "lfs" -> if (reader.peek() == JsonToken.NULL) reader.nextNull() else {
                            reader.beginObject()
                            while (reader.hasNext()) when (reader.nextName()) {
                                "oid", "sha256" -> sha = reader.nextString()
                                else -> reader.skipValue()
                            }
                            reader.endObject()
                        }
                        else -> reader.skipValue()
                    }
                    reader.endObject()
                    if (path == fileName) {
                        val clean = sha?.removePrefix("sha256:")?.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
                        return RemoteFile(size, clean)
                    }
                }
                reader.endArray()
            }
            error("Model file not found in Hugging Face repository: $fileName")
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadFile(url: URL, destination: File, expectedSize: Long, progress: (ModelDownloadProgress) -> Unit) {
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 30000
            c.readTimeout = 180000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "MobiGPT-Android")
            require(c.responseCode in 200..299) { "Model download failed (HTTP ${c.responseCode})." }
            BufferedInputStream(c.inputStream).use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(512 * 1024)
                    var downloaded = 0L
                    var lastBytes = 0L
                    var lastTime = SystemClock.elapsedRealtime()
                    var speed = 0L
                    val expected = c.contentLengthLong.takeIf { it > 0 } ?: expectedSize
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        output.write(buffer, 0, count)
                        val now = SystemClock.elapsedRealtime()
                        if (downloaded - lastBytes >= 1024L * 1024L || now - lastTime >= 500L) {
                            speed = (downloaded - lastBytes) * 1000L / (now - lastTime).coerceAtLeast(1L)
                            val pct = if (expected > 0) (downloaded * 100L / expected).toInt().coerceIn(0, 99) else 0
                            progress(ModelDownloadProgress(downloaded, expected, pct, speed))
                            lastBytes = downloaded
                            lastTime = now
                        }
                    }
                    output.fd.sync()
                    require(expected <= 0 || downloaded == expected) { "Model download is incomplete." }
                    progress(ModelDownloadProgress(downloaded, expected, 100, speed))
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun isGguf(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        val magic = ByteArray(4)
        file.inputStream().use { it.read(magic) }
        return magic.contentEquals(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun formatBytes(bytes: Long): String =
        String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0)
}
