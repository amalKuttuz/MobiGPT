package com.keralatechreach.mobigpt.image

data class ImageModelSpec(
    val id: String,
    val title: String,
    val repo: String,
    val fileName: String,
    val size: String,
    val ramGb: Int,
    val licenseUrl: String,
    val note: String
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
        )
    )
}
