package com.keralatechreach.mobigpt.image

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.StatFs
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch

/** Catalogue and local model manager. Native generation remains disabled until runtime validation. */
class ImageStudioActivity : AppCompatActivity() {
    private lateinit var repo: ImageModelRepository
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = ImageModelRepository(this)
        title = "Image Studio"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        body = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(12),dp(18),dp(24)) }
        setContentView(ScrollView(this).apply { addView(body) })
        text("Offline Image Studio",22,true)
        text("Download compatible models or import your own Q-Dream bundle. Downloads need internet; image generation is designed to run locally.",14)
        status=text("Checking device…",13)
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { visibility=View.GONE; isIndeterminate=true }
        body.addView(progress,LinearLayout.LayoutParams(-1,dp(5)))
        button("Import custom model (.zip)") { picker.launch(arrayOf("application/zip","application/x-zip-compressed","application/octet-stream")) }
        text("Recommended model downloads",18,true)
        ImageModelCatalog.models.forEach { model ->
            val card=MaterialCardView(this).apply {
                radius=dp(14).toFloat()
                val col=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(12),dp(14),dp(12)) }
                col.addView(TextView(context).apply { text=model.title; textSize=16f; setTypeface(typeface,Typeface.BOLD) })
                col.addView(TextView(context).apply { text=model.accelerator+" · "+model.resolution+" px · "+model.size+"\n"+model.note; textSize=12f; setPadding(0,dp(5),0,dp(6)) })
                col.addView(Button(context).apply { text="Download"; setOnClickListener { download(model) } })
                addView(col)
            }
            body.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(9) })
        }
        text("Installed models",18,true)
        refreshInstalled()
        button("Open model source and licences") { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(ImageModelCatalog.SOURCE))) }
        val am=getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mem=ActivityManager.MemoryInfo(); am.getMemoryInfo(mem)
        val ram=(mem.totalMem/(1024L*1024L*1024L)).toInt()
        val abi=Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val arm=Build.SUPPORTED_ABIS.any { it=="arm64-v8a" }
        val free=StatFs(filesDir.absolutePath).availableBytes/(1024L*1024L*1024L)
        status.text=abi+" · "+ram+" GB RAM · "+free+" GB free\n"+when {
            !arm -> "Image models require a 64-bit ARM device."
            ram<6 -> "Below recommended 6 GB RAM baseline; image generation is not recommended."
            free<2 -> "Free at least 2 GB internal storage before downloading."
            else -> "Recommended starting point: 384 px CPU model. Performance varies by chipset and thermals."
        }
    }

    private fun download(model:ImageModelSpec) {
        val am=getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mem=ActivityManager.MemoryInfo(); am.getMemoryInfo(mem)
        val ram=(mem.totalMem/(1024L*1024L*1024L)).toInt()
        if(!Build.SUPPORTED_ABIS.any { it=="arm64-v8a" } || ram<model.ramGb) {
            Toast.makeText(this,"This model is not recommended for this device.",Toast.LENGTH_LONG).show(); return
        }
        lifecycleScope.launch {
            progress.visibility=View.VISIBLE
            try {
                repo.download(model) { msg -> runOnUiThread { status.text=msg } }
                Toast.makeText(this@ImageStudioActivity,"Model downloaded and checksum-verified.",Toast.LENGTH_LONG).show()
                refreshInstalled()
            } catch(e:Exception) {
                Toast.makeText(this@ImageStudioActivity,e.message ?: "Download failed",Toast.LENGTH_LONG).show()
            } finally { progress.visibility=View.GONE }
        }
    }

    private fun importModel(uri:Uri) {
        lifecycleScope.launch {
            progress.visibility=View.VISIBLE
            try {
                val name=repo.importZip(uri)
                Toast.makeText(this@ImageStudioActivity,"Imported "+name,Toast.LENGTH_LONG).show()
                refreshInstalled()
            } catch(e:Exception) {
                Toast.makeText(this@ImageStudioActivity,e.message ?: "Import failed",Toast.LENGTH_LONG).show()
            } finally { progress.visibility=View.GONE }
        }
    }

    private fun refreshInstalled() {
        repo.installed().forEach { text("✓ "+it.name+" · "+(it.bytes/(1024*1024))+" MB",13) }
        text("Generation is not enabled yet. The MNN/QNN native inference engine, sampler and safety checks must be integrated and tested before models can run.",12)
    }

    private fun text(value:String,size:Int,bold:Boolean=false):TextView =
        TextView(this).apply { text=value; textSize=size.toFloat(); if(bold) setTypeface(typeface,Typeface.BOLD); setPadding(0,dp(8),0,dp(4)); body.addView(this,LinearLayout.LayoutParams(-1,-2)) }

    private fun button(label:String,action:()->Unit) {
        body.addView(Button(this).apply { text=label; setOnClickListener { action() } },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
    }

    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    override fun onSupportNavigateUp():Boolean { finish(); return true }
}