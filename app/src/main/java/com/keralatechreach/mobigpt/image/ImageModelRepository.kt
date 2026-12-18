package com.keralatechreach.mobigpt.image

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipInputStream

class ImageModelRepository(private val context: Context) {
    private val root = File(context.filesDir, "image-models").apply { mkdirs() }
    data class Installed(val name: String, val bytes: Long)
    private data class RemoteFile(val path: String, val size: Long, val sha256: String?)

    fun installed(): List<Installed> = root.listFiles()
        ?.filter { it.isDirectory && File(it, "bundle.json").isFile }
        ?.map { Installed(it.name, it.walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() }) }
        ?: emptyList()

    suspend fun download(spec: ImageModelSpec, progress: (String) -> Unit) = withContext(Dispatchers.IO) {
        val dest = File(root, spec.folder)
        if (File(dest, "bundle.json").isFile) { verifyBundle(dest); return@withContext }
        val temp = File(root, ".${spec.folder}.partial").apply { deleteRecursively(); mkdirs() }
        try {
            val files = readTree(spec.folder)
            require(files.isNotEmpty()) { "Empty model bundle returned by Hugging Face." }
            val expectedBytes = files.sumOf { it.size }
            require(temp.usableSpace > expectedBytes + 300L * 1024L * 1024L) { "Insufficient free storage." }
            files.forEachIndexed { index, item ->
                require(safePath(item.path)) { "Unsafe path in model repository." }
                val out = File(temp, item.path)
                require(out.canonicalPath.startsWith(temp.canonicalPath + File.separator))
                out.parentFile?.mkdirs()
                val encoded = item.path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                val url = URL("https://huggingface.co/${ImageModelCatalog.REPO}/resolve/main/${spec.folder}/$encoded")
                downloadFile(url, out, item.size)
                item.sha256?.let { require(hash(out).equals(it, true)) { "SHA-256 mismatch: ${item.path}" } }
                progress("Downloaded ${index + 1}/${files.size}: ${item.path.substringAfterLast('/')}")
            }
            verifyBundle(temp)
            val backup = File(root, ".${spec.folder}.previous")
            backup.deleteRecursively()
            if (dest.exists()) check(dest.renameTo(backup)) { "Could not replace existing model." }
            if (!temp.renameTo(dest)) {
                if (backup.exists()) backup.renameTo(dest)
                error("Could not install model bundle.")
            }
            backup.deleteRecursively()
        } catch (e: Throwable) { temp.deleteRecursively(); throw e }
    }

    suspend fun importZip(uri: Uri): String = withContext(Dispatchers.IO) {
        val temp = File(root, ".import-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var expanded = 0L
            var count = 0
            context.contentResolver.openInputStream(uri).use { source ->
                requireNotNull(source) { "Cannot open selected ZIP." }
                ZipInputStream(BufferedInputStream(source)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        count++
                        require(count <= 10000) { "Archive contains too many entries." }
                        val name = entry.name.replace('\\', '/').trimEnd('/')
                        require(safePath(name)) { "ZIP contains an unsafe path." }
                        val out = File(temp, name)
                        require(out.canonicalPath.startsWith(temp.canonicalPath + File.separator))
                        if (entry.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { target ->
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    val n = zip.read(buffer); if (n < 0) break
                                    expanded += n
                                    require(expanded <= 6L * 1024L * 1024L * 1024L) { "ZIP expands beyond the 6 GB safety limit." }
                                    target.write(buffer, 0, n)
                                }
                                target.fd.sync()
                            }
                        }
                        zip.closeEntry(); entry = zip.nextEntry
                    }
                }
            }
            val manifest = temp.walkTopDown().firstOrNull { it.isFile && it.name == "bundle.json" }
                ?: error("bundle.json is missing.")
            val bundle = manifest.parentFile ?: error("Invalid bundle.")
            verifyBundle(bundle)
            val name = "custom-${System.currentTimeMillis()}"
            check(bundle.renameTo(File(root, name))) { "Could not install imported model." }
            temp.deleteRecursively()
            name
        } catch (e: Throwable) { temp.deleteRecursively(); throw e }
    }

    private fun readTree(folder: String): List<RemoteFile> {
        val url = URL("https://huggingface.co/api/models/${ImageModelCatalog.REPO}/tree/main/$folder?recursive=true&expand=true")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20000; c.readTimeout = 30000
            c.setRequestProperty("User-Agent", "MobiGPT-Android")
            require(c.responseCode in 200..299) { "Hugging Face request failed (HTTP ${c.responseCode})." }
            val result = mutableListOf<RemoteFile>()
            JsonReader(c.inputStream.reader()).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var path: String? = null; var size = 0L; var sha: String? = null
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) {
                        "path" -> path = r.nextString()
                        "size" -> size = if (r.peek() == JsonToken.NUMBER) r.nextLong() else { r.skipValue(); 0L }
                        "lfs" -> if (r.peek() == JsonToken.NULL) r.nextNull() else {
                            r.beginObject()
                            while (r.hasNext()) when (r.nextName()) {
                                "oid", "sha256" -> sha = r.nextString()
                                else -> r.skipValue()
                            }
                            r.endObject()
                        }
                        "oid", "sha256" -> sha = r.nextString()
                        else -> r.skipValue()
                    }
                    r.endObject()
                    if (!path.isNullOrBlank() && !path!!.endsWith("/")) {
                        val relative = path!!.removePrefix("$folder/")
                        val cleanHash = sha?.removePrefix("sha256:")?.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
                        result.add(RemoteFile(relative, size, cleanHash))
                    }
                }
                r.endArray()
            }
            return result
        } finally { c.disconnect() }
    }

    private fun verifyBundle(dir: File) {
        val manifestFile = File(dir, "bundle.json")
        require(manifestFile.isFile) { "bundle.json is missing." }
        val manifest = JSONObject(manifestFile.readText())
        val inventory = manifest.opt("files")
        val expected = linkedMapOf<String, String?>()
        when (inventory) {
            is JSONArray -> for (i in 0 until inventory.length()) {
                when (val item = inventory.get(i)) {
                    is JSONObject -> {
                        val path = item.optString("path", item.optString("file", item.optString("name")))
                        if (path.isNotBlank()) expected[path.removePrefix(dir.name + "/")] = extractHash(item)
                    }
                    is String -> if (item.isNotBlank()) expected[item.removePrefix(dir.name + "/")] = null
                }
            }
            is JSONObject -> {
                val keys = inventory.keys()
                while (keys.hasNext()) {
                    val path = keys.next()
                    val value = inventory.opt(path)
                    expected[path.removePrefix(dir.name + "/")] = when (value) {
                        is JSONObject -> extractHash(value)
                        is String -> value.removePrefix("sha256:").takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
                        else -> null
                    }
                }
            }
        }
        require(expected.isNotEmpty()) { "bundle.json has no recognised file inventory." }
        expected.forEach { (path, sha) ->
            require(safePath(path)) { "Unsafe path in bundle manifest." }
            val file = File(dir, path)
            require(file.isFile && file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { "Bundle file missing: $path" }
            if (sha != null) require(hash(file).equals(sha, true)) { "Bundle checksum mismatch: $path" }
        }
        val hasLicense = File(dir, "LICENSE.md").isFile ||
            File(dir, "licenses/Q-Dream-Model-License.md").isFile ||
            File(dir, "licenses/CreativeML-OpenRAIL-M.txt").isFile
        val hasNotice = File(dir, "NOTICE.md").isFile || File(dir, "licenses/NOTICE.md").isFile
        require(hasLicense && hasNotice) { "Model licence and NOTICE files are required." }
        require(dir.walkTopDown().any { it.isFile && (it.extension.equals("mnn", true) || it.name == "unet_npu.bin") }) {
            "No supported MNN/QNN model weights found."
        }
    }

    private fun extractHash(obj: JSONObject): String? =
        obj.optString("sha256", obj.optString("sha", obj.optString("hash")))
            .removePrefix("sha256:").takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }

    private fun safePath(path: String): Boolean = path.isNotBlank() &&
        !path.startsWith("/") && !path.startsWith("\\") &&
        path.split('/').none { it.isBlank() || it == "." || it == ".." }

    private fun downloadFile(url: URL, file: File, expected: Long) {
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 30000; c.readTimeout = 120000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "MobiGPT-Android")
            require(c.responseCode in 200..299) { "Download failed for ${file.name} (HTTP ${c.responseCode})." }
            BufferedInputStream(c.inputStream).use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(256 * 1024); var total = 0L
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        total += n; output.write(buffer, 0, n)
                    }
                    output.fd.sync()
                    require(expected <= 0 || total == expected) { "Incomplete file: ${file.name}" }
                }
            }
        } finally { c.disconnect() }
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}