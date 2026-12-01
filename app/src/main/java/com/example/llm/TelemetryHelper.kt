package com.example.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Debug

object TelemetryHelper {

    data class RamSnapshot(
        val appPssMb: Long,
        val systemAvailableMb: Long,
    )

    /**
     * On-demand RAM snapshot. Never polled on a background timer; invoked only around
     * active model lifecycle transitions and token decode milestones.
     */
    fun sampleRam(context: Context): RamSnapshot {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss.toLong() / 1024L

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(sysInfo)
        val availMb = sysInfo.availMem / (1024L * 1024L)

        return RamSnapshot(
            appPssMb = pssMb,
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
