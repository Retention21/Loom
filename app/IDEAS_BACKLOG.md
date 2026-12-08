# Loom Ideas & Backlog Scratchpad

Use this file to collect feature requests, performance ideas, and UX enhancements. When you are ready to implement them in a batch, let me know!

---

## Completed Items
- [x] **Post-Stream Viewport Stickiness Over Keyboard**: Persist the finished assistant reply before clearing streaming state and keep the chat viewport anchored cleanly to the bottom through post-streaming settlement and IME keyboard resize frames so streamed text stays visible above the keyboard.
- [x] **Remove App Line Spacing Customization**: Removed the app-wide line spacing control (`uiLineSpacingMultiplier`) from Tuning & Sampling, preferences, and theme typography scaling while preserving **App Font Size** (`12.0–18.0 sp`) and **Chat Font Size & Line Spacing**.
- [x] **Exit Confirmation Dialog**: Added a back-button confirmation dialog (`Exit Loom?` with `Stay` and `Exit` actions) on the main chat screen after all sheets and drawers are closed.
- [x] **Fix Streaming Stall Inside Formatted / Blockquote Boxes**: Capped inline markdown hold lookaheads (`22–28` chars) in `MarkdownStreamHoldBuffer`, lowered `WordBufferAccumulator` caps while splitting multi-word flushes into individual word pacing units, and raised `SweepRevealText` newly-mounted word threshold so long italic/bold blockquotes stream smoothly word-by-word without freezing or bursting.
- [x] **Vulkan GPU Backend for llama.cpp (Alongside KleidiAI)**: Added `GGML_VULKAN` build support and glslc discovery in `app/native_kleidiai/CMakeLists.txt`, strict CPU-only isolation for `n_gpu_layers == 0` so KleidiAI CPU repacking stays unaffected, hybrid `-ngl` offloading (`8 / 16 / 24 / All`) via `nativeLoadModelVulkanEx`, automatic fallback to ARM KleidiAI CPU if Vulkan native symbols are missing or load fails, Android Vulkan hardware diagnostics in SoC info, and `GPU (Vulkan)` controls in Models & Benchmarking Suite. Compiled `arm64-v8a` binaries (ARM KleidiAI CPU + `ggml-vulkan` GPU via NDK r27c and LunarG `glslc` with `GL_EXT_integer_dot_product` for Mali-G610 SDOT/UDOT, split cleanly into compact `libloom_kleidiai_jni.so` (~8.6 MB) + solid-zlib-packed `libloom_vk_shaders.so` (~7.9 MB) preloaded in `LoomKleidiaiBridge`, plus `x86_64` CPU parity) directly into `app/src/main/jniLibs/`.
- [x] **Hands-Free Voice Mode, Voice Messages & GGUF `mmproj` Support**: Implemented strict audio-model gating, a separate GGUF `.gguf` `mmproj` audio projector loader (backed by `llama.cpp` `mtmd` compiled for `arm64-v8a` and `x86_64`), tap-to-record WAV voice messages with waveform review and playable chat bubbles, a **Reply: Audio / Text** toggle for typed prompts to receive synthesized spoken audio bubbles, and a full-screen **Hands-Free Voice Mode** overlay with audio-reactive `Canvas` orb, automatic speech pause detection (`SpeechRecognizer` or VAD when using direct model audio input), live transcript, and sentence-buffered TTS playback.
- [x] **Fix Compile, Turn-Stop & BOS Deduplication Bugs**: Removed duplicate `@Suppress("DEPRECATION")` annotations (`REPEATED_ANNOTATION`) in `ChatComponents.kt` and `TechnicalLogsSheet.kt`; enforced chat template stop sequences (`g_template_stops` and standard turn delimiters like `<end_of_turn>`, `<|im_end|>`, `<|eot_id|>`) during native `llama.cpp` decoding to prevent self-answering; and deduplicated leading BOS tokens when already present in the formatted prompt.
- [x] **Smooth Post-Completion Pacing Continuity**: Updated `StreamPacerHelper` to split whitespace-containing chunks smoothly and preserve `activeIntervalMs` after `upstream` closes so buffered words continue draining at the same steady pace instead of dumping abruptly when generation finishes.
- [x] **Remove All Audio Support (Including TTS/STT)**: Removed GGUF `mmproj`/`mtmd` audio projector loading (`LLAMA_BUILD_MTMD OFF`), LiteRT `Backend.CPU()` audio input/generation, voice-message WAV recording/bubbles, `Reply: Audio / Text` toggles, Text-to-Speech (`TextToSpeech`), Speech-to-Text (`SpeechRecognizer`), `RECORD_AUDIO` permission, and Hands-Free Voice Mode overlay; rebuilt `arm64-v8a` (KleidiAI CPU + Vulkan GPU with `GL_EXT_integer_dot_product`) and `x86_64` native libraries; and retained Room `MIGRATION_1_2` / `MIGRATION_2_3` for clean upgrades.
- [x] **Non-Transformer Architecture Support & Hardware Optimization**: Auto-detects RWKV-6/7, Mamba/Mamba-2, Jamba, LFM, Gated DeltaNet, and Qwen3-Next GGUF models in native `llama.cpp`; fixes template empty-reply stops, RWKV World spacing, Flash Linear Attention preservation, and `/no_think` output recovery with per-model template overrides (`AUTO / GGUF / RWKV World / ChatML / Llama-3 / Raw`); triggers persistent visual fallback indicators (`FallbackNoticeBanner` + detail modal); uses Lorebook low-context rollover with Chat-model fallback when approaching non-shiftable recurrent ceilings; and tunes decode/prefill threads (`2/4`), `n_ubatch = 256`, `16` Vulkan layers, recurrent RAM prediction, and memory-trim handling for Dimensity 7200 Pro + 8 GB RAM.

---

## Backlog Items & New Ideas
_No pending items right now._

### UI Performance & Inference Preservation Guidelines
- **Avoid Recomposition Storms:** Ensure streaming token updates and animations do not trigger full-screen recompositions. Scope state reads tightly and use stable keys in lazy lists.
- **Isolate Heavy Graphics:** Use hardware-accelerated `Modifier.graphicsLayer` and `Canvas` (or AGSL shaders) so visual effects execute on the display compositor without stealing cycles from CPU/GPU inference.
- **Asynchronous Token Flow:** Keep text parsing, tokenization, and LLM inference strictly off the main UI thread, dispatching token buffers in throttled chunks to maintain UI responsiveness and high tokens-per-second (TPS).

---

## Instructions for the Agent
- Keep this file updated as the user suggests new ideas.
- Do not implement items from this backlog until the user explicitly requests to build/implement them.
