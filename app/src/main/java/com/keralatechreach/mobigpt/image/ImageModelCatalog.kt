package com.keralatechreach.mobigpt.image

import java.io.File

data class ImageModelSpec(
    val id: String,
    val title: String,
    val repo: String,
    val fileName: String,
    val size: String,
    val ramGb: Int,
    val licenseUrl: String,
    val note: String,
    val sampler: String = "lcm",
    val scheduler: String? = null,
    val guidanceScale: Float = 1.5f,
    val clipSkip: Int = -1,
    val defaultSteps: Int = 6,
    val minSteps: Int = 4,
    val maxSteps: Int = 8,
    val expectedSizeBytes: Long? = null,
    val expectedSha256: String? = null
)

object ImageModelCatalog {
    val models = listOf(
        ImageModelSpec(
            "dreamshaper-lcm-q5",
            "DreamShaper 8 LCM · Q5_1",
            "acojaco/dreamshaper-lcm-gguf",
            "LCM_DreamShaper_v8-q5_1.gguf",
            "~1.69 GB",
            6,
            "https://huggingface.co/acojaco/dreamshaper-lcm-gguf",
            "Higher-quality 5-bit GGUF · LCM sampler · 4–8 steps"
        ),
        ImageModelSpec(
            "dreamshaper-lcm-q4",
            "DreamShaper 8 LCM · Q4_0",
            "haven-ai-companion/dreamshaper8-lcm-gguf",
            "DreamShaper8_LCM_q4_0.gguf",
            "~1.63 GB",
            6,
            "https://huggingface.co/haven-ai-companion/dreamshaper8-lcm-gguf",
            "Smaller 4-bit GGUF · LCM sampler · 4–8 steps"
        ),
        ImageModelSpec(
            "realistic-vision-v6-q4",
            "Realistic Vision 6.0 B1 · Q4_0",
            "second-state/Realistic_Vision_V6.0_B1-GGUF",
            "realisticVisionV60B1_v51HyperVAE-Q4_0.gguf",
            "~1.57 GB",
            6,
            "https://huggingface.co/second-state/Realistic_Vision_V6.0_B1-GGUF",
            "Photorealistic SD 1.5 Hyper GGUF · DPM++ 2M SDE / Karras · 6 steps · CFG 1.8",
            sampler = "dpm++2m_sde",
            scheduler = "karras",
            guidanceScale = 1.8f,
            clipSkip = 1,
            defaultSteps = 6,
            minSteps = 4,
            maxSteps = 8,
            expectedSizeBytes = 1570410496L,
            expectedSha256 = "04b3a83ff7511dca57e4733d7093f3f5eefd6dc88b1b44ed97279119ccecfa26"
        ),
        ImageModelSpec(
            "anything-v5-q4",
            "Anything V5 · Q4_0",
            "genai-archive/anything-v5-gguf",
            "anything-v5.q4_0.gguf",
            "~1.57 GB",
            6,
            "https://huggingface.co/genai-archive/anything-v5-gguf",
            "Anime / illustration SD 1.5 GGUF · Euler A / Discrete · 20 steps · CFG 7 · CLIP skip 2",
            sampler = "euler_a",
            scheduler = "discrete",
            guidanceScale = 7.0f,
            clipSkip = 2,
            defaultSteps = 20,
            minSteps = 4,
            maxSteps = 50,
            expectedSizeBytes = 1570410496L,
            expectedSha256 = "9f2facb57132e1c0714262d1d562e334d1f05da259a2a424c3c5b2ee0ae108f2"
        )
    )

    fun profileForPath(path: String): ImageModelSpec? {
        val fileName = File(path).name.lowercase()
        return models.firstOrNull { fileName == "${it.id}.gguf" }
            ?: when {
                "dreamshaper" in fileName -> models.firstOrNull { it.id == "dreamshaper-lcm-q4" }
                "realisticvision" in fileName || "realistic-vision" in fileName ->
                    models.firstOrNull { it.id == "realistic-vision-v6-q4" }
                "anything-v5" in fileName || "anything_v5" in fileName ->
                    models.firstOrNull { it.id == "anything-v5-q4" }
                else -> null
            }
    }
}
