package com.example.llm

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
                if (pending.any { !it.isWhitespace() }) {
                    ready.add(pending.toString())
                    pending.clear()
                }
            } else {
                pending.append(ch)
                if (pending.length >= 32) {
                    ready.add(pending.toString())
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
        return listOf(tail)
    }

    fun hasPending(): Boolean = pending.isNotEmpty()
}

object StreamPacerHelper {

    /**
     * Breaks an oversized multi-token chunk (e.g. LiteRT-LM coarse delta) into smooth
     * word/token display pieces while keeping single-token llama.cpp chunks intact.
     */
    fun splitForSmoothPacing(chunk: String): List<String> {
        if (chunk.length <= 8) return listOf(chunk)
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

    fun computeDelayMs(paceTokensPerSec: Float): Long {
        val safeRate = paceTokensPerSec.coerceAtLeast(1f)
        return (1000.0 / safeRate.toDouble()).roundToLong().coerceIn(10L, 1000L)
    }

    /**
     * Water-level adaptive delay: when buffered words run low while upstream is still generating,
     * gently stretches the emit interval so newer words fill the buffer without jarring stalls;
     * eases straight back to [baseIntervalMs] once buffer depth >= 4 or upstream finishes.
     */
    fun computeAdaptiveDelayMs(
        baseIntervalMs: Long,
        queuedUnits: Int,
        upstreamClosed: Boolean,
    ): Long {
        val safeBase = baseIntervalMs.coerceIn(10L, 1000L)
        if (upstreamClosed) return safeBase
        val multiplier = when {
            queuedUnits <= 1 -> 2.1
            queuedUnits == 2 -> 1.55
            queuedUnits == 3 -> 1.2
            else -> 1.0
        }
        return (safeBase * multiplier).roundToLong().coerceIn(safeBase, 650L)
    }

    /**
     * Adaptive FIFO pacer for Buffered Stream Pace & optional GPU Word Reveal Sweep.
     * When [requireWordBuffer] is true, accumulates until at least one complete word exists in
     * the queue before emission and dynamically stretches intervals when buffer depth dips low
     * so sweeps stay fluid rather than choppy.
     */
    fun pace(
        upstream: Flow<String>,
        enabled: Boolean,
        paceTokensPerSec: Float,
        isUnthrottled: Boolean,
        requireWordBuffer: Boolean = false,
    ): Flow<String> {
        if (!enabled || isUnthrottled) {
            return upstream
        }

        return flow {
            val bufferChannel = Channel<String>(Channel.UNLIMITED)
            val baseIntervalMs = computeDelayMs(paceTokensPerSec)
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
                var lastEmitMs = 0L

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
                            if (lastEmitMs != 0L) {
                                val targetInterval = if (requireWordBuffer) {
                                    computeAdaptiveDelayMs(
                                        baseIntervalMs = baseIntervalMs,
                                        queuedUnits = localQueue.size,
                                        upstreamClosed = upstreamClosed,
                                    )
                                } else {
                                    baseIntervalMs
                                }
                                val elapsed = System.currentTimeMillis() - lastEmitMs
                                val waitMs = targetInterval - elapsed
                                if (waitMs > 0L) {
                                    delay(waitMs)
                                }
                            }
                            val unit = localQueue.removeFirst()
                            emit(unit)
                            lastEmitMs = System.currentTimeMillis()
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
