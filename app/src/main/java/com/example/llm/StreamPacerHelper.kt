package com.example.llm

import kotlinx.coroutines.channels.Channel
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
     * Buffers incoming upstream chunks into an unbounded FIFO channel so native decoding
     * never blocks, pacing emissions at [paceTokensPerSec] only while backlog remains in
     * the buffer. Once the buffer empties, passes live chunks immediately at native tok/s.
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
            val delayMs = computeDelayMs(paceTokensPerSec)
            kotlinx.coroutines.coroutineScope {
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

                fun refillFromChannelNonBlocking(): Boolean {
                    var pulled = false
                    while (true) {
                        val next = bufferChannel.tryReceive().getOrNull() ?: break
                        localQueue.addAll(splitForSmoothPacing(next))
                        pulled = true
                    }
                    return pulled
                }

                try {
                    while (true) {
                        if (localQueue.isEmpty()) {
                            refillFromChannelNonBlocking()
                            if (localQueue.isEmpty()) {
                                val nextResult = bufferChannel.receiveCatching()
                                val next = nextResult.getOrNull() ?: break
                                localQueue.addAll(splitForSmoothPacing(next))
                            }
                        }

                        while (localQueue.isNotEmpty()) {
                            val unit = localQueue.removeFirst()
                            emit(unit)
                            // Drain any freshly arrived upstream chunks before deciding if buffer is empty
                            refillFromChannelNonBlocking()
                            if (localQueue.isNotEmpty()) {
                                delay(delayMs)
                            }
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
