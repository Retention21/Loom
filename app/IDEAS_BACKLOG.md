# Loom Ideas & Backlog Scratchpad

Use this file to collect feature requests, performance ideas, and UX enhancements. When you are ready to implement them in a batch, let me know!

---

## Backlog Items

- [ ] **Benchmarking Section**: Add a dedicated benchmarking view where users can select the benchmark duration/time alongside all variables affecting inference speed and RAM usage (model, engine/backend, KleidiAI vs. NEON, context size, half KV cache, CPU threads, FP16 activations) and inspect prefill tok/s, decode tok/s, TTFT, and peak/delta RAM usage.
- [x] **Technical Runtime Log**: Add an inspectable log capturing technical details (native backend initialization, kernel/ISA dispatch such as KleidiAI/YNNPACK/OpenCL, mmap vs. staging paths, template/thinking prefill mode, and error/fallback diagnostics) so users can diagnose issues and verify exactly what is running underneath.
- [ ] **Left-to-Right Word Reveal Sweep Animation**: Add a smooth left-to-right opacity gradient sweep for each incoming word (with upcoming words fully transparent until their turn). Includes user-configurable parameters (sweep duration/speed, gradient softness, and base inactive opacity) and is engineered for maximum efficiency with zero inference-speed overhead.
- [ ] **Speculative Decoding**: Pair the target model with a tiny draft model (150M-300M params) to predict candidate tokens verified in a single forward pass, boosting decode tok/s by 1.5x–2.2x.
- [ ] **Static Prefix & Prompt Caching**: Precompute and freeze the KV cache for invariant system prompts and lorebook rules, reusing them across turns to drop follow-up TTFT near zero.
- [ ] **FlashAttention / Blocked PagedAttention**: Optimize self-attention memory access and eliminate KV cache fragmentation to support massive context windows with minimal RAM overhead.

---

## Instructions for the Agent
- Keep this file updated as the user suggests new ideas.
- Do not implement items from this backlog until the user explicitly requests to build/implement them.
