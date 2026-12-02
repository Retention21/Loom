# Loom Ideas & Backlog Scratchpad

Use this file to collect feature requests, performance ideas, and UX enhancements. When you are ready to implement them in a batch, let me know!

---

## Backlog Items

- [x] **Edit User Messages & Regenerate**: Long-press on user messages to edit text and trigger LLM regeneration, replacing subsequent replies.
- [x] **Granular LLM Controls**: Finer adjustment sliders for Top-K, Repetition Penalty, Max Output Tokens, Temperature, and Top-P.
- [x] **Remove Redundant Performance Toggles**: Auto-enable mmap, YNNPACK, and Auto CPU threading; consolidate technical notes behind `(i)` info popovers.
- [x] **Buffered Variable-Speed Streaming**: Buffer incoming LLM responses and stream them smoothly at `1..Max` tok/s, handing off to live tok/s once the buffer empties.
- [x] **Custom Theme Color**: HSV Color Wheel + `#RRGGBB` hex code input for custom Material 3 seed palette customization.
- [x] **Optimized Inference Caching**: Restrict temporary cache strictly to compiled GPU/shader artifacts (`litertlm_cache`) with cache size indicator & clear action.
- [x] **Thinking Mode Toggle**: Option to enable/disable model thinking (`enable_thinking=false` / `/no_think` when off; collapsible Thought Process card when on).
- [x] **Adaptive 120Hz/60Hz Refresh Rate Optimization**: Automatic display refresh switching (120Hz when idle/scrolling, stepping down to 60Hz during active token generation) plus `derivedStateOf` isolated streaming recomposition.
- [x] **Extended Context Size up to 16k**: Support context lengths up to 16,384 tokens (`1K..16K`) color-coded Green/Orange/Red by predicted RAM footprint.
- [x] **KleidiAI & ARM SIMD Optimizations**: Custom NDK-compiled `llama.cpp` with `-DGGML_CPU_KLEIDIAI=ON` (`arm64-v8a` + `x86_64` fallback), Advanced toggle (requires GGUF reload), and live SoC ISA diagnostics.

---

## Instructions for the Agent
- Keep this file updated as the user suggests new ideas.
- Do not implement items from this backlog until the user explicitly requests to build/implement them.
