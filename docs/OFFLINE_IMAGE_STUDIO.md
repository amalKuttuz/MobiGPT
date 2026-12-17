# Offline Image Studio — implementation status

Image Studio introduces an on-device model management surface. It is intentionally separate from the existing llama.cpp chat engine.

## Model catalogue

The initial catalogue references Q-Dream SD 1.5 / LCM bundles from https://huggingface.co/Q-P1NG/qdream-models:
- DreamShaper 8 LCM, Realistic Vision 6 LCM and CyberRealistic LCM CPU bundles (MNN int8, 384 px baseline).
- DreamShaper NPU bundles compiled for Qualcomm Hexagon v73, v75, v79 and v81. These are not interchangeable.

Weights are downloaded on demand into app-private storage. The downloader reads the Hugging Face repository tree, checks remote file sizes, verifies LFS SHA-256 values when supplied, and requires bundle.json, LICENSE.md and NOTICE.md before installation. Downloads are not included in the APK.

## Custom model import

The first importer accepts ZIP archives containing a Q-Dream-style bundle with bundle.json and either MNN weights or a Qualcomm NPU context binary. ZIP entry paths are checked to prevent path traversal. Arbitrary GGUF and standalone safetensors checkpoints are not supported by this importer; they are not directly executable by the selected image runtime.

## Device guidance

The CPU bundles are documented upstream for arm64 devices with 6 GB RAM or more. This is a recommendation, not a guarantee. NPU bundles must match the Qualcomm Hexagon generation exactly. The catalogue does not claim that image generation works on every Android phone.

## Important implementation boundary

This change adds the Image Studio entry point, catalogue, model download/import and local inventory. It does **not** yet implement image inference. The app must not present a Generate action until the MNN pipeline (tokenizer/text encoder, LCM scheduler, UNet, TAESD/VAE decoder), native JNI bridge, cancellation, memory handling and content-safety checks are integrated and validated on physical devices. QNN acceleration additionally requires correctly licensed QAIRT runtime libraries.

## Model licensing

Q-Dream bundles require their Q-P1NG Q-Dream Model License, NOTICE.md and upstream CreativeML OpenRAIL terms to be preserved. The app must present and enforce the applicable use restrictions before model use or distribution. Review the upstream repository's current licence files before shipping model bundles.
