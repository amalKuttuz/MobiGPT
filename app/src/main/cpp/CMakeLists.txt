# CMakeLists.txt for MobiGPT native engines.
cmake_minimum_required(VERSION 3.22.1)
project("mobigpt-llama")

if(ANDROID)
    add_link_options(-Wl,-z,max-page-size=16384)
    add_compile_definitions(GGML_USE_16KB_PAGES=1)
endif()

# llama.cpp and stable-diffusion.cpp each carry a different GGML revision.
# They cannot safely share CMake's global "ggml" target: doing so mixes
# incompatible headers and symbols. Build the image engine in an isolated
# CMake sub-build so it uses the GGML fork pinned by stable-diffusion.cpp.
add_subdirectory(llama.cpp)

add_library(${CMAKE_PROJECT_NAME} SHARED
    llama-android.cpp
    mobigpt-llama-jni.cpp
)
target_link_libraries(${CMAKE_PROJECT_NAME} llama common android log)

# The image engine is built for 64-bit Android only. Chat remains available on
# the other ABIs; Kotlin checks for this library before exposing generation.
if(ANDROID AND (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64"))
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/CMakeLists.txt"
       AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/ggml/CMakeLists.txt")
        include(ExternalProject)

        set(SD_EXTERNAL_BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/stable-diffusion-build")
        set(SD_EXTERNAL_LIBRARY "${SD_EXTERNAL_BINARY_DIR}/bin/${CMAKE_SHARED_LIBRARY_PREFIX}stable-diffusion${CMAKE_SHARED_LIBRARY_SUFFIX}")

        # Android does not ship the POSIX spawn API on all supported API levels.
        # FFmpeg subprocess conversion is not used by still-image generation, so
        # compile a tiny Android-only stub in the upstream source before its build.
        set(SD_FFMPEG_SOURCE "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/src/dgl/ops/ffmpeg_process.cpp")
        file(READ "${SD_FFMPEG_SOURCE}" SD_FFMPEG_CONTENT)
        set(SD_FFMPEG_POSIX_BLOCK "#else\n    class FFmpegProcess {")
        set(SD_FFMPEG_ANDROID_BLOCK "#elif defined(__ANDROID__)\n    class FFmpegProcess {\n    public:\n        void start(const std::filesystem::path&, const std::vector<std::filesystem::path>&, const ProcessPipe&, const ProcessPipe&, const ProcessPipe&) {\n            throw std::runtime_error(\"FFmpeg subprocess conversion is unavailable on Android\");\n        }\n        bool wait(int& exit_code) { exit_code = -1; return true; }\n        void stop() noexcept {}\n    };\n    static size_t pipe_read(NativePipe, void*, size_t) { return 0; }\n    static size_t pipe_write(NativePipe, const void*, size_t) { return 0; }\n#else\n    class FFmpegProcess {")
        string(FIND "${SD_FFMPEG_CONTENT}" "${SD_FFMPEG_POSIX_BLOCK}" SD_FFMPEG_BLOCK_POS)
        if(SD_FFMPEG_BLOCK_POS LESS 0)
            message(FATAL_ERROR "Could not locate FFmpeg POSIX process block for Android compatibility patch")
        endif()
        string(REPLACE "${SD_FFMPEG_POSIX_BLOCK}" "${SD_FFMPEG_ANDROID_BLOCK}" SD_FFMPEG_CONTENT "${SD_FFMPEG_CONTENT}")
        file(WRITE "${SD_FFMPEG_SOURCE}" "${SD_FFMPEG_CONTENT}")

        ExternalProject_Add(mobigpt-stable-diffusion-build
            SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp"
            BINARY_DIR "${SD_EXTERNAL_BINARY_DIR}"
            CMAKE_GENERATOR "${CMAKE_GENERATOR}"
            CMAKE_ARGS
                "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
                "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
                "-DANDROID_NDK=${ANDROID_NDK}"
                "-DANDROID_ABI=${ANDROID_ABI}"
                "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
                "-DANDROID_STL=c++_static"
                "-DCMAKE_BUILD_TYPE=Release"
                "-DCMAKE_POSITION_INDEPENDENT_CODE=ON"
                "-DSD_BUILD_SHARED_LIBS=ON"
                "-DSD_BUILD_SHARED_GGML_LIB=OFF"
                "-DSD_USE_UPSTREAM_GGML=OFF"
                "-DSD_GGML_SOURCE_DIR=${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/ggml"
                "-DSD_BUILD_EXAMPLES=OFF"
                "-DSD_BUILD_PCH=OFF"
                "-DSD_OPENSSL=OFF"
                "-DSD_WEBP=OFF"
                "-DSD_WEBM=OFF"
                "-DSD_OPENCL=OFF"
                "-DSD_VULKAN=OFF"
                "-DSD_CUDA=OFF"
                "-DSD_METAL=OFF"
                "-DSD_HIPBLAS=OFF"
                "-DSD_SYCL=OFF"
                "-DSD_MUSA=OFF"
                "-DGGML_OPENMP=OFF"
                "-DGGML_NATIVE=OFF"
                "-DGGML_BUILD_TESTS=OFF"
                "-DGGML_BUILD_EXAMPLES=OFF"
            BUILD_COMMAND "${CMAKE_COMMAND}" --build <BINARY_DIR> --config Release --target stable-diffusion
            INSTALL_COMMAND ""
            BUILD_BYPRODUCTS "${SD_EXTERNAL_LIBRARY}"
            USES_TERMINAL_CONFIGURE TRUE
            USES_TERMINAL_BUILD TRUE
        )

        add_library(mobigpt-stable-diffusion SHARED IMPORTED GLOBAL)
        set_target_properties(mobigpt-stable-diffusion PROPERTIES
            IMPORTED_LOCATION "${SD_EXTERNAL_LIBRARY}"
        )
        add_dependencies(mobigpt-stable-diffusion mobigpt-stable-diffusion-build)

        add_library(mobigpt-image SHARED image-generation-jni.cpp)
        target_include_directories(mobigpt-image PRIVATE
            "${CMAKE_CURRENT_SOURCE_DIR}/stable-diffusion.cpp/include"
        )
        target_compile_features(mobigpt-image PRIVATE cxx_std_17)
        target_link_options(mobigpt-image PRIVATE -Wl,-z,max-page-size=16384)
        target_link_libraries(mobigpt-image PRIVATE mobigpt-stable-diffusion android log)
    else()
        message(WARNING "stable-diffusion.cpp or its GGML submodule is missing. Run git submodule update --init --recursive.")
    endif()
endif()
