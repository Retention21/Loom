package com.example.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.system.Os
import android.system.OsConstants
import java.io.File

object TelemetryHelper {

    data class RamSnapshot(
        val appPssMb: Long,
        val systemAvailableMb: Long,
    )

    private val pageSizeBytes: Long by lazy {
        runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }
            .getOrDefault(4096L)
            .coerceAtLeast(4096L)
    }

    /**
     * Reads VmRSS directly from `/proc/self/statm` in microseconds with zero Binder IPC overhead.
     */
    fun readProcessVmRssMb(): Long {
        val line = runCatching { File("/proc/self/statm").readText() }.getOrNull() ?: return 0L
        return parseStatmVmRssMb(line, pageSizeBytes)
    }

    internal fun parseStatmVmRssMb(statmLine: String, pageSize: Long = 4096L): Long {
        val parts = statmLine.trim().split(' ')
        if (parts.size < 2) return 0L
        val rssPages = parts[1].toLongOrNull() ?: return 0L
        return (rssPages * pageSize) / (1024L * 1024L)
    }

    /**
     * On-demand RAM snapshot. Pass [fastRssOnly] = true during inference/benchmark loops
     * to read `/proc/self/statm` without Binder IPC (`Debug.getMemoryInfo()`).
     */
    fun sampleRam(
        context: Context,
        fastRssOnly: Boolean = false,
    ): RamSnapshot {
        val appMb = if (fastRssOnly) {
            readProcessVmRssMb().takeIf { it > 0L } ?: run {
                val memInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memInfo)
                memInfo.totalPss.toLong() / 1024L
            }
        } else {
            val memInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memInfo)
            memInfo.totalPss.toLong() / 1024L
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(sysInfo)
        val availMb = sysInfo.availMem / (1024L * 1024L)

        return RamSnapshot(
            appPssMb = appMb,
            systemAvailableMb = availMb,
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.0f MB", bytes / mb)
            else -> String.format("%.0f KB", bytes / kb)
        }
    }
}
