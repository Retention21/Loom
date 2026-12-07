package com.example.llm

import com.example.util.MarkdownStreamHoldBuffer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

internal class WordBufferAccumulator {
    private val pending = StringBuilder()

    fun accept(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        val ready = mutableListOf<String>()
        for (ch in chunk) {
            if (ch.isWhitespace()) {
                pending.append(ch)
                val snapshot = pending.toString()
                val hasContent = snapshot.any { !it.isWhitespace() }
                // Only emit on whitespace if no short inline span is open, OR if buffer exceeds safety cap.
                if (hasContent && (!MarkdownStreamHoldBuffer.hasOpenInlineSpan(snapshot.trimEnd()) || pending.length >= MAX_PENDING_CHARS)) {
                    ready.addAll(StreamPacerHelper.splitForSmoothPacing(snapshot))
                    pending.clear()
                }
            } else {
                pending.append(ch)
                if (pending.length >= MAX_PENDING_CHARS && pending.any { it.isWhitespace() }) {
                    val snapshot = pending.toString()
                    val lastWs = snapshot.indexOfLast { it.isWhitespace() }
                    if (lastWs >= 0) {
                        ready.addAll(StreamPacerHelper.splitForSmoothPacing(snapshot.substring(0, lastWs + 1)))
                        pending.delete(0, lastWs + 1)
                    }
                } else if (pending.length >= HARD_CAP_CHARS) {
                    ready.addAll(StreamPacerHelper.splitForSmoothPacing(pending.toString()))
                    pending.clear()
                }
            }
        }
        return ready
    }

    fun flushRemaining(): List<String> {
        if (pending.isEmpty()) return emptyList()
        val tail = pending.toString()
        pending.clear()
        return StreamPacerHelper.splitForSmoothPacing(tail)
    }

    fun hasPending(): Boolean = pending.isNotEmpty()

    private companion object {
        const val MAX_PENDING_CHARS = 32
        const val HARD_CAP_CHARS = 64
    }
}

object StreamPacerHelper {

    private const val ESTIMATED_WORDS_PER_LINE = 10.0

    /**
     * Breaks an oversized multi-token chunk (e.g. LiteRT-LM coarse delta) into smooth
     * word/token display pieces while keeping single-token llama.cpp chunks intact.
     */
    fun splitForSmoothPacing(chunk: String): List<String> {
        if (chunk.isEmpty()) return emptyList()
        if (chunk.length <= 8 && !chunk.trimEnd().any { it.isWhitespace() }) {
            return listOf(chunk)
        }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var lastWasSpace = chunk[0].isWhitespace()
        for (ch in chunk) {
            val isSpace = ch.isWhitespace()
            if (isSpace != lastWasSpace && !isSpace && current.isNotEmpty()) {
                out.add(current.toString())
                current.clear()
            }
            current.append(ch)
            lastWasSpace = isSpace
        }
        if (current.isNotEmpty()) {
            out.add(current.toString())
        }
        return if (out.isEmpty()) listOf(chunk) else out
    }

    /**
     * Converts desired full-line display duration (0ms = instant .. 5000ms) into a per-word
     * emission interval so words glide continuously without choppy stalls.
     */
    fun computeWordIntervalMs(lineDisplayDurationMs: Int): Long {
        if (lineDisplayDurationMs <= 0) return 0L
        return (lineDisplayDurationMs.coerceIn(1, 5000).toDouble() / ESTIMATED_WORDS_PER_LINE)
            .roundToLong()
            .coerceIn(8L, 550L)
    }

    /**
     * Water-level adaptive delay: when buffered words run low while upstream is still generating,
     * gently stretches the emit interval so newer words fill the buffer without jarring stalls;
     * when upstream completes, preserves [activeIntervalMs] so buffered text continues streaming
     * at the exact same pace instead of speeding up or dumping.
     */
    fun computeAdaptiveDelayMs(
        baseIntervalMs: Long,
        queuedUnits: Int,
        upstreamClosed: Boolean,
        activeIntervalMs: Long = baseIntervalMs,
    ): Long {
        val safeBase = baseIntervalMs.coerceIn(8L, 650L)
        if (upstreamClosed) return activeIntervalMs.coerceIn(safeBase, 750L)
        val multiplier = when {
            queuedUnits <= 1 -> 2.0
            queuedUnits == 2 -> 1.5
            queuedUnits == 3 -> 1.18
            else -> 1.0
        }
        return (safeBase * multiplier).roundToLong().coerceIn(safeBase, 750L)
    }

    /**
     * Adaptive FIFO pacer calibrated to [lineDisplayDurationMs] (0ms instant .. 5000ms/line).
     * When [lineDisplayDurationMs] > 0, incoming words are queued in a formatting-aware word
     * buffer so the GPU Sliding Curtain can sweep each word continuously.
     */
    fun pace(
        upstream: Flow<String>,
        lineDisplayDurationMs: Int,
        requireWordBuffer: Boolean = true,
        nowMs: () -> Long = System::currentTimeMillis,
    ): Flow<String> {
        if (lineDisplayDurationMs <= 0) {
            return upstream
        }

        return flow {
            val bufferChannel = Channel<String>(Channel.UNLIMITED)
            val baseIntervalMs = computeWordIntervalMs(lineDisplayDurationMs)
            coroutineScope {
                val producer = launch {
                    try {
                        upstream.collect { chunk ->
                            if (chunk.isNotEmpty()) {
                                bufferChannel.trySend(chunk)
                            }
                        }
                    } finally {
                        bufferChannel.close()
                    }
                }

                val localQueue = ArrayDeque<String>()
                val wordAccumulator = if (requireWordBuffer) WordBufferAccumulator() else null
                var upstreamClosed = false
                var hasEmittedAny = false
                var lastEmitMs = 0L
                var activeIntervalMs = baseIntervalMs

                fun enqueueChunk(raw: String) {
                    if (wordAccumulator != null) {
                        localQueue.addAll(wordAccumulator.accept(raw))
                    } else {
                        localQueue.addAll(splitForSmoothPacing(raw))
                    }
                }

                fun refillFromChannelNonBlocking() {
                    while (true) {
                        val recv = bufferChannel.tryReceive()
                        if (recv.isClosed) {
                            upstreamClosed = true
                            wordAccumulator?.flushRemaining()?.let { localQueue.addAll(it) }
                            break
                        }
                        val next = recv.getOrNull() ?: break
                        enqueueChunk(next)
                    }
                }

                try {
                    while (true) {
                        refillFromChannelNonBlocking()
                        while (localQueue.isEmpty() && !upstreamClosed) {
                            val res = bufferChannel.receiveCatching()
                            if (res.isClosed) {
                                upstreamClosed = true
                                wordAccumulator?.flushRemaining()?.let { localQueue.addAll(it) }
                                break
                            }
                            val chunk = res.getOrNull()
                            if (chunk != null) {
                                enqueueChunk(chunk)
                            }
                        }
                        if (localQueue.isEmpty() && upstreamClosed) {
                            break
                        }

                        while (localQueue.isNotEmpty()) {
                            if (hasEmittedAny) {
                                val targetInterval = if (requireWordBuffer) {
                                    computeAdaptiveDelayMs(
                                        baseIntervalMs = baseIntervalMs,
                                        queuedUnits = localQueue.size,
                                        upstreamClosed = upstreamClosed,
                                        activeIntervalMs = activeIntervalMs,
                                    ).also { computed ->
                                        if (!upstreamClosed) {
                                            activeIntervalMs = computed
                                        }
                                    }
                                } else {
                                    baseIntervalMs
                                }
                                val elapsed = nowMs() - lastEmitMs
                                val waitMs = targetInterval - elapsed
                                if (waitMs > 0L) {
                                    delay(waitMs)
                                }
                            }
                            val unit = localQueue.removeFirst()
                            emit(unit)
                            hasEmittedAny = true
                            lastEmitMs = nowMs()
                            refillFromChannelNonBlocking()
                        }
                    }
                } finally {
                    producer.cancel()
                    bufferChannel.close()
                }
            }
        }
    }
}
