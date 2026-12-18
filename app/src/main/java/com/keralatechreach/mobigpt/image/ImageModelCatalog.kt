package com.keralatechreach.mobigpt.image

data class ImageModelSpec(
    val title: String, val folder: String, val accelerator: String,
    val ramGb: Int, val resolution: Int, val size: String, val note: String
) { val requiresQnn: Boolean get() = accelerator.startsWith("Qualcomm Hexagon") }

object ImageModelCatalog {
    const val REPO = "Q-P1NG/qdream-models"
    const val SOURCE = "https://huggingface.co/Q-P1NG/qdream-models"
    const val LICENSE_URL = "https://huggingface.co/Q-P1NG/qdream-models/blob/main/LICENSE.md"
    val models = listOf(
        ImageModelSpec("DreamShaper 8 LCM · CPU","dreamshaper8-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","General-purpose CPU bundle"),
        ImageModelSpec("Realistic Vision V6 · CPU","realisticvision6-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","Photorealistic CPU bundle"),
        ImageModelSpec("CyberRealistic · CPU","cyberrealistic-final-lcm-int8","ARM64 CPU",6,384,"~1.10 GB","Photorealistic CPU bundle"),
        ImageModelSpec("DreamShaper · NPU v73","dreamshaper8-lcm-npu-v73","Qualcomm Hexagon v73",8,512,"~1.01 GB","Snapdragon 8 Gen 2 / supported 7 Gen 4"),
        ImageModelSpec("DreamShaper · NPU v75","dreamshaper8-lcm-npu-v75","Qualcomm Hexagon v75",8,512,"~1.01 GB","Snapdragon 8 Gen 3"),
        ImageModelSpec("DreamShaper · NPU v79","dreamshaper8-lcm-npu-v79","Qualcomm Hexagon v79",8,512,"~1.01 GB","Snapdragon 8 Elite"),
        ImageModelSpec("DreamShaper · NPU v81","dreamshaper8-lcm-npu-v81","Qualcomm Hexagon v81",8,512,"~1.01 GB","Snapdragon 8 Elite Gen 5"),
        ImageModelSpec("CyberRealistic · NPU v73","cyberrealistic-final-lcm-npu-v73","Qualcomm Hexagon v73",8,512,"~1.01 GB","Snapdragon 8 Gen 2 / supported 7 Gen 4"),
        ImageModelSpec("CyberRealistic · NPU v75","cyberrealistic-final-lcm-npu-v75","Qualcomm Hexagon v75",8,512,"~1.01 GB","Snapdragon 8 Gen 3"),
        ImageModelSpec("CyberRealistic · NPU v79","cyberrealistic-final-lcm-npu-v79","Qualcomm Hexagon v79",8,512,"~1.01 GB","Snapdragon 8 Elite"),
        ImageModelSpec("CyberRealistic · NPU v81","cyberrealistic-final-lcm-npu-v81","Qualcomm Hexagon v81",8,512,"~1.01 GB","Snapdragon 8 Elite Gen 5")
    )
}