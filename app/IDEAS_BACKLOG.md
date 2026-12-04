# Loom Ideas & Backlog Scratchpad

Use this file to collect feature requests, performance ideas, and UX enhancements. When you are ready to implement them in a batch, let me know!

---

## Completed Items
- [x] **Benchmarking Section**: Add a dedicated benchmarking view where users can select the benchmark duration/time alongside all variables affecting inference speed and RAM usage (model, engine/backend, KleidiAI vs. NEON, context size, half KV cache, CPU threads, FP16 activations, batch, and ubatch) and inspect prefill tok/s, decode tok/s, TTFT, and peak/delta RAM usage.
- [x] **Technical Runtime Log**: Add an inspectable log capturing technical details (native backend initialization, kernel/ISA dispatch such as KleidiAI/YNNPACK/OpenCL, mmap vs. staging paths, thinking prefill mode, and error/fallback diagnostics) so users can diagnose issues and verify exactly what is running underneath.
- [x] **Left-to-Right Word Reveal Sweep Animation**: Add a smooth left-to-right opacity gradient sweep for each incoming word (with upcoming words fully transparent until their turn). Includes user-configurable parameters (sweep duration/speed, gradient softness, and base inactive opacity) and is engineered for maximum efficiency with zero inference-speed overhead.
- [x] **Static Prefix & Prompt Caching**: Precompute and preserve/rewind the KV cache for invariant system prompts and unchanged conversation turns, reusing them across turns to drop follow-up TTFT near zero (toggleable).
- [x] **FlashAttention / Blocked PagedAttention**: Explicit FlashAttention mode control (`Auto / On / Off`) wired into GGUF model initialization to reduce long-context attention RAM overhead.
- [x] **Rich Text Formatting Support**: Add comprehensive support for varied text formatting and stylized texts (headings, bold, italics, bold-italic, strikethrough, inline code, links, bullet/numbered lists, blockquotes, horizontal rules, and fenced code blocks) so markdown formatting renders natively.
- [x] **Conditional Function Call & Tool Stripping**: Real-time nested `<tool_call>` / `<function=...>` / `<parameter=...>` stripping and explicit no-tool system guidance whenever thinking mode is turned off.
- [x] **Strict 120Hz / 60Hz Display Refresh Rate Engine**: Enforce deterministic 120Hz (or panel maximum) during idle/scrolling/browsing and drop strictly to 60Hz only during active token generation to prevent thermal/memory-bandwidth throttling.
- [x] **Streamlined 3-Tab Model & Tuning Architecture**: Restructure `ModelAndTuningSheet` into clean top-level tabs (`Models & Engine`, `Tuning & Sampling`, `Advanced`) to eliminate nested accordion clutter.
- [x] **Back-Only Modal Dismissal Guarantee**: Enforce that all application windows, bottom sheets, and dialogs dismiss exclusively via the physical/system back button (`BackHandler`), preventing accidental dismissal on outer scrim taps or vertical drag gestures.
- [x] **Word Sweep Left-to-Right Reveal Variations & Polish**: Added GPU-composited **Sliding Curtain** (`BlendMode.DstIn` horizontal alpha mask with configurable edge softness), directional **Shimmer Gradient** (`BlendMode.SrcAtop` highlight band), and **GPU Blur** styles alongside a looping **Live Preview** card with a manual **Replay** button inside Tuning & Sampling.

---

## Backlog Items & New Ideas
_All backlog items completed! Share new ideas anytime._

---

## Instructions for the Agent
- Keep this file updated as the user suggests new ideas.
- Do not implement items from this backlog until the user explicitly requests to build/implement them.
