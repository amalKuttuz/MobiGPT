package com.keralatechreach.mobigpt.image

import android.graphics.Bitmap

class StableDiffusionEngine {
    interface ProgressListener {
        fun onProgress(stage: String, completed: Int, total: Int)
    }

    companion object {
        val isAvailable: Boolean = try {
            System.loadLibrary("mobigpt-image")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    external fun nativeCreateContext(modelPath: String, threads: Int): Long
    external fun nativeGenerate(
        context: Long, prompt: String, negativePrompt: String,
        width: Int, height: Int, steps: Int, cfg: Float, seed: Long,
        sampler: String, scheduler: String, clipSkip: Int,
        listener: ProgressListener
    ): Bitmap?
    external fun nativeCancel(context: Long)
    external fun nativeRelease(context: Long)
}
