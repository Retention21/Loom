package com.example.llm

import android.app.ActivityManager
import android.content.Context
import kotlin.math.roundToLong

enum class RamRiskLevel {
    LIGHT,
    MID,
    HEAVY,
}

data class ContextRamEstimate(
    val requestedContext: Int,
    val effectiveKvTokens: Int,
    val modelResidentMb: Long,
    val kvCacheMb: Long,
    val scratchAndOverheadMb: Long,
    val totalPredictedMb: Long,
    val totalDeviceRamMb: Long,
    val availableDeviceRamMb: Long,
    val riskLevel: RamRiskLevel,
    val justification: String,
)

object ContextRamPredictor {

    val SUPPORTED_CONTEXT_LENGTHS: List<Int> = listOf(
        1024, 2048, 3072, 4096, 6144, 8192, 12288, 16384
    )

    fun queryDeviceTotalRamMb(context: Context): Pair<Long, Long> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val totalMb = (info.totalMem / (1024L * 1024L)).coerceAtLeast(2048L)
        val availMb = (info.availMem / (1024L * 1024L)).coerceAtLeast(512L)
        return totalMb to availMb
    }

    /**
     * Predicts working RAM for a given context length using:
     * 1. Model weight footprint: ~100% of file size (mmap still faults active weight pages into RSS)
     *    or a 2,200 MB fallback estimate if no model is loaded yet (~3B-4B Q4 mobile default).
     * 2. KV-cache scaling: ~0.16 MB/token at FP16 for 2B-4B class GQA transformers (26-32 layers, 4-8 KV heads).
     *    Halving tokens or quantizing KV to Q8_0 shrinks KV footprint proportionally (~50%).
     * 3. Compute buffer + Android/UI heap scratch (~380 MB base + ~45 MB per 4K context for attention masks/logits).
     *
     * Color thresholds:
     * - Green (LIGHT): <= 52% of total device RAM AND <= 75% of currently available RAM
     * - Orange (MID):  52%-75% of total device RAM OR 75%-95% of available RAM
     * - Red (HEAVY):   > 75% of total device RAM OR > 95% of available RAM (risks Android LMK eviction)
     */
    fun predict(
        requestedContext: Int,
        halfKvCache: Boolean,
        activeModelSizeBytes: Long?,
        totalDeviceRamMb: Long,
        availableDeviceRamMb: Long,
        isPureRecurrent: Boolean = false,
    ): ContextRamEstimate {
        val effectiveTokens = requestedContext.coerceAtLeast(256)

        val modelWeightMb = if (activeModelSizeBytes != null && activeModelSizeBytes > 0L) {
            (activeModelSizeBytes / (1024.0 * 1024.0)).roundToLong().coerceAtLeast(256L)
        } else {
            2200L
        }

        val kvCacheMb: Long
        val effectiveKvMbPerToken: Double
        val scratchMb: Long

        if (isPureRecurrent) {
            // Pure recurrent models (RWKV-6/7, Mamba/Mamba-2) allocate constant hidden state matrices
            // rather than token-growing K/V tensors.
            kvCacheMb = when {
                modelWeightMb < 1400L -> 72L
                modelWeightMb < 3200L -> 128L
                else -> 192L
            }
            effectiveKvMbPerToken = kvCacheMb.toDouble() / effectiveTokens.toDouble()
            scratchMb = 340L + ((effectiveTokens / 4096.0) * 18.0).roundToLong()
        } else {
            // Scale KV-cache rate gently with model size (1B ~= 0.08 MB/tok, 3-4B ~= 0.16 MB/tok, 7-8B ~= 0.28 MB/tok)
            val baseKvMbPerToken = when {
                modelWeightMb < 1400L -> 0.09
                modelWeightMb < 3200L -> 0.16
                else -> 0.28
            }
            effectiveKvMbPerToken = if (halfKvCache) baseKvMbPerToken * 0.52 else baseKvMbPerToken
            kvCacheMb = (effectiveTokens * effectiveKvMbPerToken).roundToLong().coerceAtLeast(48L)
            scratchMb = 360L + ((effectiveTokens / 4096.0) * 64.0).roundToLong()
        }
        val totalPredicted = modelWeightMb + kvCacheMb + scratchMb

        val totalRatio = totalPredicted.toDouble() / totalDeviceRamMb.coerceAtLeast(2048L).toDouble()
        val availRatio = totalPredicted.toDouble() / availableDeviceRamMb.coerceAtLeast(512L).toDouble()

        val risk = when {
            totalRatio > 0.75 || availRatio > 0.95 -> RamRiskLevel.HEAVY
            totalRatio > 0.52 || availRatio > 0.75 -> RamRiskLevel.MID
            else -> RamRiskLevel.LIGHT
        }

        val modelNote = if (activeModelSizeBytes != null && activeModelSizeBytes > 0L) {
            "active model weights (${modelWeightMb} MB)"
        } else {
            "typical 3B-4B Q4 model (~${modelWeightMb} MB baseline)"
        }
        val kvModeNote = when {
            isPureRecurrent -> "Fixed Recurrent WKV/SSM State ($effectiveTokens tok window)"
            halfKvCache -> "Q8_0 Half-KV ($effectiveTokens tokens)"
            else -> "FP16 KV ($effectiveTokens tokens)"
        }
        val riskLabel = when (risk) {
            RamRiskLevel.LIGHT -> "Green (Light) — comfortable margin for background apps"
            RamRiskLevel.MID -> "Orange (Mid) — noticeable RAM pressure under multitasking"
            RamRiskLevel.HEAVY -> "Red (Heavy) — close to OS low-memory killer threshold"
        }

        val justification = buildString {
            appendLine("Predicted Peak RAM: ~$totalPredicted MB ($riskLabel)")
            appendLine()
            appendLine("Breakdown:")
            appendLine("• Model weights: ~$modelWeightMb MB ($modelNote)")
            if (isPureRecurrent) {
                appendLine("• State memory ($kvModeNote): ~$kvCacheMb MB (constant across context; uses Lorebook rollover at limit)")
            } else {
                appendLine("• KV Cache ($kvModeNote): ~$kvCacheMb MB (~${String.format("%.2f", effectiveKvMbPerToken)} MB/tok)")
            }
            appendLine("• Compute scratch & app heap: ~$scratchMb MB")
            appendLine()
            if (totalDeviceRamMb in 6000L..9000L) {
                append("8 GB Device Target (~4-5 GB free): ")
            }
            append("Device memory: $availableDeviceRamMb MB free / $totalDeviceRamMb MB total RAM.")
        }

        return ContextRamEstimate(
            requestedContext = requestedContext,
            effectiveKvTokens = effectiveTokens,
            modelResidentMb = modelWeightMb,
            kvCacheMb = kvCacheMb,
            scratchAndOverheadMb = scratchMb,
            totalPredictedMb = totalPredicted,
            totalDeviceRamMb = totalDeviceRamMb,
            availableDeviceRamMb = availableDeviceRamMb,
            riskLevel = risk,
            justification = justification,
        )
    }

}
