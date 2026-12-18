#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <string>
#include <vector>
#include "stable-diffusion.h"

#define TAG "MobiGPTImage"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
void throwJava(JNIEnv* env, const std::string& message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, message.c_str());
}
std::string lastError(const char* fallback) {
    const char* error = sd_get_last_error();
    return error && *error ? error : fallback;
}
struct ProgressState {
    JNIEnv* env;
    jobject listener;
    jmethodID method;
};
void progressCallback(const sd_generation_progress_t* event, void* opaque) {
    auto* state = static_cast<ProgressState*>(opaque);
    if (!state || !state->listener || !state->method || !event) return;
    jstring stage = state->env->NewStringUTF(event->stage ? event->stage : "working");
    state->env->CallVoidMethod(state->listener, state->method, stage,
        static_cast<jint>(event->completed), static_cast<jint>(event->total));
    state->env->DeleteLocalRef(stage);
    if (state->env->ExceptionCheck()) state->env->ExceptionClear();
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_keralatechreach_mobigpt_image_StableDiffusionEngine_nativeCreateContext(
    JNIEnv* env, jobject, jstring modelPath, jint threads) {
    if (!modelPath) { throwJava(env, "Model path is empty."); return 0; }
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    sd_ctx_opt_t* options = sd_ctx_opt_create();
    sd_ctx_t* context = nullptr;
    sd_status_t status = options ? sd_opt_set_string(options, "model_path", path) : SD_STATUS_OUT_OF_MEMORY;
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "n_threads", std::max(1, static_cast<int>(threads)));
    if (status == SD_STATUS_OK) status = sd_opt_set_bool(options, "flash_attn", true);
    if (status == SD_STATUS_OK) status = sd_ctx_create(options, &context);
    if (options) sd_opt_free(options);
    env->ReleaseStringUTFChars(modelPath, path);
    if (status != SD_STATUS_OK || !context) {
        throwJava(env, lastError("Could not initialise the Stable Diffusion context."));
        return 0;
    }
    if (!sd_ctx_supports_image_generation(context)) {
        sd_ctx_free(context);
        throwJava(env, lastError("The selected GGUF model is not supported for image generation."));
        return 0;
    }
    return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_keralatechreach_mobigpt_image_StableDiffusionEngine_nativeGenerate(
    JNIEnv* env, jobject, jlong handle, jstring prompt, jstring negativePrompt,
    jint width, jint height, jint steps, jfloat cfg, jlong seed,
    jstring sampler, jstring scheduler, jint clipSkip, jobject progressListener) {
    auto* context = reinterpret_cast<sd_ctx_t*>(handle);
    if (!context || !prompt) { throwJava(env, "Image engine is not initialised."); return nullptr; }

    const char* promptText = env->GetStringUTFChars(prompt, nullptr);
    const char* negativeText = negativePrompt ? env->GetStringUTFChars(negativePrompt, nullptr) : nullptr;
    const char* samplerText = sampler ? env->GetStringUTFChars(sampler, nullptr) : nullptr;
    const char* schedulerText = scheduler ? env->GetStringUTFChars(scheduler, nullptr) : nullptr;
    sd_img_gen_opt_t* options = sd_img_gen_opt_create();
    sd_result_t* result = nullptr;
    sd_status_t status = options ? sd_opt_set_string(options, "prompt", promptText) : SD_STATUS_OUT_OF_MEMORY;
    if (status == SD_STATUS_OK && negativeText && *negativeText)
        status = sd_opt_set_string(options, "negative_prompt", negativeText);
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "width", width);
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "height", height);
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "seed", seed);
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "sample.steps", steps);
    if (status == SD_STATUS_OK && samplerText && *samplerText)
        status = sd_opt_set_string(options, "sample.method", samplerText);
    if (status == SD_STATUS_OK && schedulerText && *schedulerText)
        status = sd_opt_set_string(options, "sample.scheduler", schedulerText);
    if (status == SD_STATUS_OK) status = sd_opt_set_int(options, "clip_skip", clipSkip);
    if (status == SD_STATUS_OK) status = sd_opt_set_float(options, "sample.guidance.txt_cfg", cfg);

    ProgressState progress{env, progressListener, nullptr};
    if (status == SD_STATUS_OK && progressListener) {
        jclass listenerClass = env->GetObjectClass(progressListener);
        progress.method = env->GetMethodID(listenerClass, "onProgress", "(Ljava/lang/String;II)V");
        if (progress.method) {
            sd_progress_options_t progressOptions{};
            progressOptions.console_progress = false;
            progressOptions.preview.mode = "none";
            status = sd_ctx_set_progress_callback(context, progressCallback, &progress, &progressOptions);
        }
    }
    if (status == SD_STATUS_OK) status = sd_generate_image(context, options, &result);
    sd_ctx_set_progress_callback(context, nullptr, nullptr, nullptr);

    jobject bitmap = nullptr;
    if (status == SD_STATUS_OK && result && sd_result_get_image_count(result) > 0) {
        const sd_tensor_t* image = sd_result_get_image(result, 0);
        if (!image) {
            status = SD_STATUS_GENERATION_FAILED;
        }
        const int channels = image ? static_cast<int>(sd_tensor_dim(image, 0)) : 0;
        const int imageWidth = image ? static_cast<int>(sd_tensor_dim(image, 1)) : 0;
        const int imageHeight = image ? static_cast<int>(sd_tensor_dim(image, 2)) : 0;
        const auto* bytes = image ? static_cast<const uint8_t*>(sd_tensor_data(image)) : nullptr;
        if (image && sd_tensor_type(image) == SD_TENSOR_U8 && channels >= 3 && imageWidth > 0 && imageHeight > 0 && bytes) {
            std::vector<jint> pixels(static_cast<size_t>(imageWidth) * imageHeight);
            for (int y = 0; y < imageHeight; ++y) {
                for (int x = 0; x < imageWidth; ++x) {
                    const size_t offset = (static_cast<size_t>(y) * imageWidth + x) * channels;
                    const uint8_t red = bytes[offset];
                    const uint8_t green = bytes[offset + 1];
                    const uint8_t blue = bytes[offset + 2];
                    pixels[static_cast<size_t>(y) * imageWidth + x] =
                        static_cast<jint>(0xff000000u | (red << 16) | (green << 8) | blue);
                }
            }
            jintArray pixelArray = env->NewIntArray(static_cast<jsize>(pixels.size()));
            env->SetIntArrayRegion(pixelArray, 0, static_cast<jsize>(pixels.size()), pixels.data());
            jclass bitmapClass = env->FindClass("android/graphics/Bitmap");
            jclass configClass = env->FindClass("android/graphics/Bitmap$Config");
            jfieldID argbField = env->GetStaticFieldID(configClass, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
            jobject config = env->GetStaticObjectField(configClass, argbField);
            jmethodID createBitmap = env->GetStaticMethodID(bitmapClass, "createBitmap",
                "([IIIIILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
            bitmap = env->CallStaticObjectMethod(bitmapClass, createBitmap, pixelArray, 0,
                imageWidth, imageWidth, imageHeight, config);
            env->DeleteLocalRef(pixelArray);
        } else {
            status = SD_STATUS_GENERATION_FAILED;
        }
    } else if (status == SD_STATUS_OK) {
        status = SD_STATUS_GENERATION_FAILED;
    }

    if (result) sd_result_free(result);
    if (options) sd_opt_free(options);
    if (negativeText) env->ReleaseStringUTFChars(negativePrompt, negativeText);
    if (samplerText) env->ReleaseStringUTFChars(sampler, samplerText);
    if (schedulerText) env->ReleaseStringUTFChars(scheduler, schedulerText);
    env->ReleaseStringUTFChars(prompt, promptText);
    if (status != SD_STATUS_OK) {
        throwJava(env, lastError("Image generation failed."));
        return nullptr;
    }
    return bitmap;
}

extern "C" JNIEXPORT void JNICALL
Java_com_keralatechreach_mobigpt_image_StableDiffusionEngine_nativeCancel(
    JNIEnv*, jobject, jlong handle) {
    auto* context = reinterpret_cast<sd_ctx_t*>(handle);
    if (context) sd_cancel_generation(context, SD_CANCEL_ALL);
}

extern "C" JNIEXPORT void JNICALL
Java_com_keralatechreach_mobigpt_image_StableDiffusionEngine_nativeRelease(
    JNIEnv*, jobject, jlong handle) {
    auto* context = reinterpret_cast<sd_ctx_t*>(handle);
    if (context) sd_ctx_free(context);
}
