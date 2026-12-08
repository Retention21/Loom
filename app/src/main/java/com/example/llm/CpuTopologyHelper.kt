package com.example.llm

import java.io.File

data class CpuTopologyProfile(
    val totalCores: Int,
    val bigCoreCount: Int,
    val maxBigFreqMhz: Int?,
    val hasHeterogeneousClusters: Boolean,
    val prefillThreadCount: Int = bigCoreCount.coerceAtLeast(2),
)

object CpuTopologyHelper {

    val detectedProfile: CpuTopologyProfile by lazy { detectFromSysfs() }

    fun detectFromSysfs(): CpuTopologyProfile {
        val total = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqsKhz = mutableListOf<Int>()

        for (cpuIdx in 0 until total.coerceAtMost(32)) {
            val freqFile = File("/sys/devices/system/cpu/cpu$cpuIdx/cpufreq/cpuinfo_max_freq")
            val freq = runCatching {
                if (freqFile.exists()) freqFile.readText().trim().toIntOrNull() else null
            }.getOrNull()
            if (freq != null && freq > 0) {
                freqsKhz.add(freq)
            }
        }

        return computeBigCoreProfile(maxFreqsKhz = freqsKhz, fallbackTotalCores = total)
    }

    fun computeBigCoreProfile(
        maxFreqsKhz: List<Int>,
        fallbackTotalCores: Int = Runtime.getRuntime().availableProcessors(),
    ): CpuTopologyProfile {
        val safeTotal = maxFreqsKhz.size.takeIf { it > 0 } ?: fallbackTotalCores.coerceAtLeast(1)
        val distinctFreqs = maxFreqsKhz.distinct()
        if (distinctFreqs.size >= 2) {
            val minClusterKhz = maxFreqsKhz.min()
            val maxClusterKhz = maxFreqsKhz.max()
            val bigCores = maxFreqsKhz.count { it > minClusterKhz }.coerceIn(1, 8)
            // Compute-bound prompt/WKV/SSM prefill benefits from extra efficiency cores,
            // capped at 4 on 2+6 SoCs (e.g., MT6886) so LPDDR4X bandwidth doesn't saturate.
            val prefillThreads = when {
                bigCores <= 2 && safeTotal >= 6 -> 4
                bigCores < safeTotal -> (bigCores + 2).coerceAtMost(safeTotal).coerceAtMost(6)
                else -> bigCores
            }
            return CpuTopologyProfile(
                totalCores = safeTotal,
                bigCoreCount = bigCores,
                maxBigFreqMhz = maxClusterKhz / 1000,
                hasHeterogeneousClusters = true,
                prefillThreadCount = prefillThreads,
            )
        }

        val recommended = when {
            safeTotal >= 6 -> 4
            safeTotal >= 4 -> (safeTotal / 2).coerceAtLeast(2)
            else -> safeTotal
        }.coerceIn(1, 8)

        return CpuTopologyProfile(
            totalCores = safeTotal,
            bigCoreCount = recommended,
            maxBigFreqMhz = distinctFreqs.firstOrNull()?.div(1000),
            hasHeterogeneousClusters = false,
            prefillThreadCount = safeTotal.coerceIn(recommended, 6),
        )
    }
}
