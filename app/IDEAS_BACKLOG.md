# Loom Ideas & Backlog Scratchpad

Use this file to collect feature requests, performance ideas, and UX enhancements. When you are ready to implement them in a batch, let me know!

---

## Backlog Items

- [x] **Benchmarking Section**: Add a dedicated benchmarking view where users can select the benchmark duration/time alongside all variables affecting inference speed and RAM usage (model, engine/backend, KleidiAI vs. NEON, context size, half KV cache, CPU threads, FP16 activations, batch, and ubatch) and inspect prefill tok/s, decode tok/s, TTFT, and peak/delta RAM usage.
- [x] **Technical Runtime Log**: Add an inspectable log capturing technical details (native backend initialization, kernel/ISA dispatch such as KleidiAI/YNNPACK/OpenCL, mmap vs. staging paths, template/thinking prefill mode, and error/fallback diagnostics) so users can diagnose issues and verify exactly what is running underneath.
- [x] **Left-to-Right Word Reveal Sweep Animation**: Add a smooth left-to-right opacity gradient sweep for each incoming word (with upcoming words fully transparent until their turn). Includes user-configurable parameters (sweep duration/speed, gradient softness, and base inactive opacity) and is engineered for maximum efficiency with zero inference-speed overhead (plus Off / Performance / Quality modes).
- [x] **Speculative Decoding**: Pair the target model with a tiny draft model (150M-300M params via opt-in Draft Model slot for GGUF) to predict candidate tokens verified in a single forward pass, boosting decode tok/s by 1.5x–2.2x.
- [x] **Static Prefix & Prompt Caching**: Precompute and preserve/rewind the KV cache for invariant system prompts and unchanged conversation turns, reusing them across turns to drop follow-up TTFT near zero (toggleable).
- [x] **FlashAttention / Blocked PagedAttention**: Explicit FlashAttention mode control (`Auto / On / Off`) wired into GGUF model initialization to reduce long-context attention RAM overhead (server multi-tenant Blocked PagedAttention is N/A on single-user mobile inference).
- [x] **Rich Text Formatting Support**: Add comprehensive support for varied text formatting and stylized texts (headings, bold, italics, bold-italic, strikethrough, inline code, links, bullet/numbered lists, blockquotes, horizontal rules, and fenced code blocks) so markdown formatting renders natively.
- [x] **Conditional Function Call & Tool Stripping**: Real-time nested `<tool_call>` / `<function=...>` / `<parameter=...>` stripping and explicit no-tool system guidance whenever thinking mode is turned off.

---

## Instructions for the Agent
- Keep this file updated as the user suggests new ideas.
- Do not implement items from this backlog until the user explicitly requests to build/implement them.
