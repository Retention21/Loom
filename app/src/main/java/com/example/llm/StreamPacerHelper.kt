package com.example.llm

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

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
     * Token-clock FIFO pacer that emits the very first token immediately (zero initial
     * pre-buffering delay) and only sleeps the remaining target interval when buffered tokens
     * arrive faster than [paceTokensPerSec]. Whenever live inference speed is slower than
     * or equal to the selected pace, the queue drains immediately at live tok/s.
     */
    fun pace(
        upstream: Flow<String>,
        enabled: Boolean,
        paceTokensPerSec: Float,
        isUnthrottled: Boolean,
    ): Flow<String> {
        if (!enabled || isUnthrottled) {
            return upstream
        }

        return flow {
            val bufferChannel = Channel<String>(Channel.UNLIMITED)
            val intervalMs = computeDelayMs(paceTokensPerSec)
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
                var lastEmitMs = 0L

                fun refillFromChannelNonBlocking() {
                    while (true) {
                        val next = bufferChannel.tryReceive().getOrNull() ?: break
                        localQueue.addAll(splitForSmoothPacing(next))
                    }
                }

                try {
                    while (true) {
                        refillFromChannelNonBlocking()
                        if (localQueue.isEmpty()) {
                            val next = bufferChannel.receiveCatching().getOrNull() ?: break
                            localQueue.addAll(splitForSmoothPacing(next))
                        }

                        while (localQueue.isNotEmpty()) {
                            if (lastEmitMs != 0L) {
                                val elapsed = System.currentTimeMillis() - lastEmitMs
                                val waitMs = intervalMs - elapsed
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
