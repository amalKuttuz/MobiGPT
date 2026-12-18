# Offline image generation

MobiGPT uses [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) for local Stable Diffusion inference. The project is included as a pinned Git submodule under its MIT licence. It is separate from the llama.cpp chat engine.

## First checkout

Clone with submodules, or initialise them after cloning:

```bash
git clone --recurse-submodules https://github.com/amalKuttuz/MobiGPT.git
# or, from an existing checkout:
git submodule update --init --recursive
```

The Android native image engine is built for `arm64-v8a` and `x86_64`. Chat remains available on other ABIs, but image generation is not packaged there. Build with Android Studio or `./gradlew assembleDeviceDebug`; the first native build compiles the image engine and may take longer than the normal chat build.

## Model catalogue

The first curated models are DreamShaper 8 LCM GGUF variants. The app verifies the Hugging Face file size, SHA-256 when provided by the repository, and GGUF magic before installing. Models are stored in app-private storage. Import accepts a single GGUF file; arbitrary safetensors and MNN bundles are not treated as compatible GGUF models.

The LCM sampler is used with six steps and low guidance. These are SD 1.5-family models; use 512×512 as the starting resolution. A 64-bit phone with at least 6 GB RAM is recommended. The app also checks currently available RAM before generation.

## Offline and privacy

Model downloads require internet once. Generation itself runs locally; prompts and generated images are not sent to a server. Generated PNG files are saved to Pictures/MobiGPT.

## Licences

The native engine is MIT-licensed. Model weights have their own licences, displayed in the model cards. Review and accept the model licence before downloading; keep the required attribution and usage restrictions when redistributing models or generated assets.
