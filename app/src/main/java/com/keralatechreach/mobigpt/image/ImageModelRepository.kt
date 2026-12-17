package com.keralatechreach.mobigpt.image

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class ImageModelSpec(val title:String,val folder:String,val accelerator:String,val ramGb:Int,val resolution:Int,val size:String,val note:String)

object ImageModelCatalog {
    const val REPO = "Q-P1NG/qdream-models"
    const val SOURCE = "https://huggingface.co/Q-P1NG/qdream-models"
    val models = listOf(
        ImageModelSpec("DreamShaper 8 LCM · CPU","dreamshaper8-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","Recommended starting model"),
        ImageModelSpec("Realistic Vision 6 LCM · CPU","realisticvision6-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","Photorealistic style"),
        ImageModelSpec("CyberRealistic LCM · CPU","cyberrealistic-final-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","Photorealistic style"),
        ImageModelSpec("DreamShaper LCM · NPU v73","dreamshaper8-lcm-npu-v73","Hexagon v73",8,512,"~1.01 GB","Snapdragon 8 Gen 2 / supported 7 Gen 4"),
        ImageModelSpec("DreamShaper LCM · NPU v75","dreamshaper8-lcm-npu-v75","Hexagon v75",8,512,"~1.01 GB","Snapdragon 8 Gen 3"),
        ImageModelSpec("DreamShaper LCM · NPU v79","dreamshaper8-lcm-npu-v79","Hexagon v79",8,512,"~1.01 GB","Snapdragon 8 Elite"),
        ImageModelSpec("DreamShaper LCM · NPU v81","dreamshaper8-lcm-npu-v81","Hexagon v81",8,512,"~1.01 GB","Snapdragon 8 Elite Gen 5")
    )
}

class ImageModelRepository(private val context:Context) {
    private val root = File(context.filesDir,"image-models").apply { mkdirs() }
    data class Installed(val name:String,val bytes:Long)
    private data class RemoteFile(val path:String,val size:Long,val sha:String?)

    fun installed():List<Installed> = root.listFiles()?.filter { it.isDirectory && File(it,"bundle.json").isFile }
        ?.map { Installed(it.name,it.walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() }) } ?: emptyList()

    suspend fun download(spec:ImageModelSpec, progress:(String)->Unit):Unit = withContext(Dispatchers.IO) {
        val dest=File(root,spec.folder)
        if (File(dest,"bundle.json").isFile) return@withContext
        val temp=File(root,"."+spec.folder+".partial").apply { deleteRecursively(); mkdirs() }
        try {
            val files=readTree(URL("https://huggingface.co/api/models/"+ImageModelCatalog.REPO+"/tree/main/"+spec.folder+"?recursive=true&expand=true"))
            require(files.isNotEmpty()) { "No files found for this model." }
            require(temp.usableSpace > files.sumOf { it.size } + 256L*1024L*1024L) { "Insufficient free storage." }
            for (item in files) {
                require(!item.path.startsWith("/") && !item.path.split("/").contains("..")) { "Unsafe model file path." }
                val out=File(temp,item.path)
                require(out.canonicalPath.startsWith(temp.canonicalPath+File.separator))
                out.parentFile?.mkdirs()
                val encoded=item.path.split("/").joinToString("/") { java.net.URLEncoder.encode(it,"UTF-8").replace("+","%20") }
                fetch(URL("https://huggingface.co/"+ImageModelCatalog.REPO+"/resolve/main/"+spec.folder+"/"+encoded),out,item.size)
                if (!item.sha.isNullOrBlank()) require(hash(out).equals(item.sha,true)) { "SHA-256 mismatch: "+item.path }
                progress("Downloaded "+item.path.substringAfterLast("/"))
            }
            require(File(temp,"bundle.json").isFile) { "Missing bundle.json." }
            require(File(temp,"LICENSE.md").isFile && File(temp,"NOTICE.md").isFile) { "Required model licence files are missing." }
            dest.deleteRecursively()
            check(temp.renameTo(dest)) { "Could not install model." }
        } catch (e:Throwable) { temp.deleteRecursively(); throw e }
    }

    suspend fun importZip(uri:Uri):String = withContext(Dispatchers.IO) {
        val temp=File(root,".import-"+System.currentTimeMillis()).apply { mkdirs() }
        try {
            context.contentResolver.openInputStream(uri).use { stream ->
                requireNotNull(stream) { "Cannot open selected archive." }
                ZipInputStream(BufferedInputStream(stream)).use { zip ->
                    var entry=zip.nextEntry
                    while(entry!=null) {
                        val name=entry.name.replace('\\','/')
                        require(!name.startsWith("/") && !name.split("/").contains("..")) { "Unsafe ZIP entry." }
                        if(!entry.isDirectory) {
                            val out=File(temp,name)
                            require(out.canonicalPath.startsWith(temp.canonicalPath+File.separator))
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { zip.copyTo(it) }
                        }
                        zip.closeEntry(); entry=zip.nextEntry
                    }
                }
            }
            val manifest=temp.walkTopDown().firstOrNull { it.isFile && it.name=="bundle.json" } ?: error("Unsupported model archive: bundle.json missing.")
            val bundle=manifest.parentFile ?: error("Invalid model archive.")
            require(bundle.walkTopDown().any { it.isFile && (it.extension.equals("mnn",true) || it.name=="unet_npu.bin") }) { "No supported model weights found." }
            val targetName=bundle.name+"-"+System.currentTimeMillis()
            check(bundle.renameTo(File(root,targetName))) { "Could not install imported model." }
            temp.deleteRecursively()
            targetName
        } catch(e:Throwable) { temp.deleteRecursively(); throw e }
    }

    private fun readTree(url:URL):List<RemoteFile> {
        val c=url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout=20000; c.readTimeout=30000
            require(c.responseCode in 200..299) { "Catalogue request failed: "+c.responseCode }
            val result=mutableListOf<RemoteFile>()
            JsonReader(c.inputStream.reader()).use { r ->
                r.beginArray()
                while(r.hasNext()) {
                    var path:String?=null; var size=0L; var sha:String?=null
                    r.beginObject()
                    while(r.hasNext()) when(r.nextName()) {
                        "path" -> path=r.nextString()
                        "size" -> size=if(r.peek()==JsonToken.NUMBER) r.nextLong() else { r.skipValue(); 0L }
                        "lfs" -> if(r.peek()==JsonToken.NULL) r.nextNull() else {
                            r.beginObject()
                            while(r.hasNext()) when(r.nextName()) { "sha256" -> sha=r.nextString(); else -> r.skipValue() }
                            r.endObject()
                        }
                        else -> r.skipValue()
                    }
                    r.endObject()
                    if(path!=null && !path!!.endsWith("/")) result.add(RemoteFile(path!!,size,sha))
                }
                r.endArray()
            }
            val prefix=url.path.substringAfterLast("/")+"/"
            return result.map { it.copy(path=it.path.removePrefix(prefix)) }.filter { it.path.isNotBlank() }
        } finally { c.disconnect() }
    }

    private fun fetch(url:URL,file:File,expected:Long) {
        val c=url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout=30000; c.readTimeout=60000; c.instanceFollowRedirects=true
            require(c.responseCode in 200..299) { "Download failed: "+file.name+" ("+c.responseCode+")" }
            BufferedInputStream(c.inputStream).use { input ->
                FileOutputStream(file).use { output ->
                    val buffer=ByteArray(262144); var count:Int; var total=0L
                    while(input.read(buffer).also { count=it }!=-1) { output.write(buffer,0,count); total+=count }
                    output.fd.sync()
                    require(expected<=0 || total==expected) { "Incomplete file: "+file.name }
                }
            }
        } finally { c.disconnect() }
    }

    private fun hash(file:File):String {
        val d=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val b=ByteArray(131072); var n:Int
            while(input.read(b).also { n=it }!=-1) d.update(b,0,n)
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
}