package com.keralatechreach.mobigpt.image

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

data class ImageStudioUiState(
    val prompt: String = "",
    val negativePrompt: String = "",
    val steps: String = "6",
    val seed: String = "-1",
    val statusTitle: String = "Ready",
    val statusDetail: String = "Choose a model and enter a prompt.",
    val progressPercent: Int? = null,
    val busy: Boolean = false,
    val cancelling: Boolean = false,
    val bitmap: Bitmap? = null,
    val error: String? = null
)

class ImageStudioViewModel : ViewModel() {
    private val engine = StableDiffusionEngine()
    private val mutableState = MutableStateFlow(ImageStudioUiState())
    val state: StateFlow<ImageStudioUiState> = mutableState.asStateFlow()

    private val contextLock = Any()
    private val cleared = AtomicBoolean(false)
    private var contextHandle = 0L
    private var contextModelPath = ""
    private var generationJob: Job? = null
    private var autoSavePending = false
    private var currentProfile: ImageModelSpec? = null

    fun updateModelProfile(modelPath: String) {
        val profile = ImageModelCatalog.profileForPath(modelPath)
            ?: ImageModelCatalog.models.first()
        if (currentProfile?.id != profile.id) {
            currentProfile = profile
            mutableState.value = mutableState.value.copy(steps = profile.defaultSteps.toString())
        }
    }

    fun clearError() { mutableState.value = mutableState.value.copy(error = null) }
    fun claimAutoSave(): Boolean { if (!autoSavePending) return false; autoSavePending = false; return true }

    fun updatePrompt(value: String) { mutableState.value = mutableState.value.copy(prompt = value) }
    fun updateNegativePrompt(value: String) { mutableState.value = mutableState.value.copy(negativePrompt = value) }
    fun updateSteps(value: String) { mutableState.value = mutableState.value.copy(steps = value) }
    fun updateSeed(value: String) { mutableState.value = mutableState.value.copy(seed = value) }

    fun generate(modelPath: String) {
        if (mutableState.value.busy) return
        val input = mutableState.value
        val profile = currentProfile ?: ImageModelCatalog.models.first()
        val promptText = input.prompt.trim()
        if (promptText.isBlank()) {
            mutableState.value = input.copy(statusTitle = "Prompt is required", statusDetail = "Enter an image description before generating.", error = "Enter an image description.")
            return
        }
        autoSavePending = false
        // Publish busy synchronously before launching so a rapid double-tap
        // cannot start two native generation jobs.
        mutableState.value = input.copy(
            busy = true, cancelling = false, statusTitle = "Loading model into memory",
            statusDetail = "Reading model weights. This may take a while on the first run.",
            progressPercent = null, error = null
        )
        generationJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val reusableHandle = synchronized(contextLock) {
                        contextHandle.takeIf { it != 0L && contextModelPath == modelPath }
                    }
                    if (reusableHandle == null) {
                        val oldHandle = synchronized(contextLock) {
                            val old = contextHandle
                            contextHandle = 0L
                            contextModelPath = ""
                            old
                        }
                        if (oldHandle != 0L) engine.nativeRelease(oldHandle)
                        currentCoroutineContext().ensureActive()
                        val createdHandle = engine.nativeCreateContext(
                            modelPath,
                            minOf(4, max(1, Runtime.getRuntime().availableProcessors() - 2))
                        )
                        check(createdHandle != 0L) {
                            "Native engine returned an empty model context. Check device compatibility and model integrity."
                        }
                        val accepted = synchronized(contextLock) {
                            if (cleared.get() || generationJob?.isActive != true) false else {
                                contextHandle = createdHandle
                                contextModelPath = modelPath
                                true
                            }
                        }
                        if (!accepted) {
                            // Stop can be requested while native model loading is blocking.
                            // The load itself cannot be interrupted, so release its handle
                            // immediately when it returns instead of retaining an orphaned context.
                            runCatching { engine.nativeCancel(createdHandle) }
                            engine.nativeRelease(createdHandle)
                            throw kotlinx.coroutines.CancellationException(
                                "Image Studio was closed or generation was cancelled while loading the model."
                            )
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    val activeHandle = synchronized(contextLock) {
                        check(!cleared.get() && contextHandle != 0L) { "Image Studio is closing." }
                        contextHandle
                    }
                    engine.nativeGenerate(
                        activeHandle, promptText, input.negativePrompt, 512, 512,
                        input.steps.toIntOrNull()?.coerceIn(profile.minSteps, profile.maxSteps) ?: profile.defaultSteps,
                        profile.guidanceScale,
                        input.seed.toLongOrNull() ?: -1L,
                        profile.sampler, profile.scheduler.orEmpty(), profile.clipSkip,
                        object : StableDiffusionEngine.ProgressListener {
                            override fun onProgress(stage: String, completed: Int, total: Int) {
                                mutableState.value = mutableState.value.copy(
                                    statusTitle = stage.ifBlank { "Generating image" },
                                    statusDetail = if (total > 0) "Generation step $completed of $total" else "Image engine is working…",
                                    progressPercent = if (total > 0) (completed * 100 / total).coerceIn(0, 100) else null
                                )
                            }
                        }
                    )
                }
                val image = bitmap ?: error("The native image engine returned no image. Review the device log and confirm the GGUF model is supported.")
                autoSavePending = true
                mutableState.value = mutableState.value.copy(bitmap = image, statusTitle = "Generation complete", statusDetail = "Image generated successfully.", progressPercent = 100)
            } catch (e: kotlinx.coroutines.CancellationException) {
                mutableState.value = mutableState.value.copy(statusTitle = "Generation cancelled", statusDetail = "The generation was stopped. You can try again.", progressPercent = null, cancelling = false)
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                mutableState.value = mutableState.value.copy(statusTitle = "Image generation failed", statusDetail = message, progressPercent = null, error = message)
            } finally {
                mutableState.value = mutableState.value.copy(busy = false, cancelling = false)
            }
        }
    }

    fun cancel() {
        generationJob?.cancel()
        val handle = synchronized(contextLock) { contextHandle }
        if (handle != 0L) engine.nativeCancel(handle)
        mutableState.value = mutableState.value.copy(cancelling = true, statusTitle = "Cancelling", statusDetail = "Stopping the native generation safely…")
    }

    override fun onCleared() {
        cleared.set(true)
        generationJob?.cancel()
        // Detach the handle atomically. A context still being created will observe
        // 'cleared' before publishing its handle and release itself instead.
        val handle = synchronized(contextLock) {
            val current = contextHandle
            contextHandle = 0L
            contextModelPath = ""
            current
        }
        if (handle != 0L) {
            engine.nativeCancel(handle)
            // Release only after any blocking JNI call has returned.
            generationJob?.invokeOnCompletion {
                Thread({ runCatching { engine.nativeRelease(handle) } }, "MobiGPT-image-release").start()
            } ?: Thread({ runCatching { engine.nativeRelease(handle) } }, "MobiGPT-image-release").start()
        }
        super.onCleared()
    }
}
