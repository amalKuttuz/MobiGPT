# CMakeLists.txt for MobiGPT native engines.
cmake_minimum_required(VERSION 3.22.1)
project("mobigpt-llama")

if(ANDROID)
    add_link_options(-Wl,-z,max-page-size=16384)
    add_compile_definitions(GGML_USE_16KB_PAGES=1)
endif()

add_subdirectory(llama.cpp)

add_library(${CMAKE_PROJECT_NAME} SHARED
    llama-android.cpp
    mobigpt-llama-jni.cpp
)
target_link_libraries(${CMAKE_PROJECT_NAME} llama common android log)

# The image engine is built for 64-bit Android only. Chat remains available on
# the other ABIs; Kotlin checks for this library before exposing generation.
if(ANDROID AND (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64"))
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/CMakeLists.txt")
        # Reuse the GGML target already built by llama.cpp. The stable-diffusion.cpp
        # submodule carries a patched GGML fork with ggml-ext.h, but its nested
        # submodule is not the GGML implementation linked by this app. Explicitly
        # select upstream-GGML compatibility to avoid mixing the two ABIs.
        set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)
        set(SD_GGML_SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/ggml" CACHE PATH "" FORCE)
        set(SD_BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
        set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
        set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
        set(SD_BUILD_PCH OFF CACHE BOOL "" FORCE)
        set(SD_OPENSSL OFF CACHE BOOL "" FORCE)
        set(SD_WEBP OFF CACHE BOOL "" FORCE)
        set(SD_WEBM OFF CACHE BOOL "" FORCE)
        set(SD_OPENCL OFF CACHE BOOL "" FORCE)
        set(SD_VULKAN OFF CACHE BOOL "" FORCE)
        set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
        set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
        set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
        set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

        add_subdirectory(stable-diffusion.cpp)

        add_library(mobigpt-image SHARED image-generation-jni.cpp)
        target_include_directories(mobigpt-image PRIVATE
            "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/include"
        )
        target_compile_features(mobigpt-image PRIVATE cxx_std_17)
        target_link_options(mobigpt-image PRIVATE -Wl,-z,max-page-size=16384)
        target_link_libraries(mobigpt-image PRIVATE stable-diffusion android log)
    else()
        message(WARNING "stable-diffusion.cpp submodule is missing. Run git submodule update --init --recursive.")
    endif()
endif()
