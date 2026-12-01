package com.example.llm

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process

class PerformanceHintHelper(private val appContext: Context) {

    fun beginForCurrentThread(): AutoCloseable {
        val tid = Process.myTid()
        val prevPriority = runCatching { Process.getThreadPriority(tid) }
            .getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
        runCatching {
            Process.setThreadPriority(tid, Process.THREAD_PRIORITY_URGENT_DISPLAY)
        }

        val session = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val manager = appContext.getSystemService(PerformanceHintManager::class.java)
                val hintSession = manager?.createHintSession(intArrayOf(tid), TARGET_WORK_NS)
                if (hintSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    runCatching { hintSession.setPreferPowerEfficiency(false) }
                }
                hintSession
            }.getOrNull()
        } else {
            null
        }

        return AutoCloseable {
            runCatching { session?.close() }
            runCatching { Process.setThreadPriority(tid, prevPriority) }
        }
    }

    private companion object {
        const val TARGET_WORK_NS = 16_666_667L
    }
}
