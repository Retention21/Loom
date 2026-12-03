package com.example.llm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class TechnicalLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR;

    val shortLabel: String
        get() = when (this) {
            DEBUG -> "DBG"
            INFO -> "INF"
            WARN -> "WRN"
            ERROR -> "ERR"
        }
}

enum class TechnicalLogCategory(val displayName: String) {
    ALL("All"),
    NATIVE("Native & Kernels"),
    INFERENCE("Inference"),
    STORAGE("Storage & MMAP"),
    GENERAL("General")
}

data class TechnicalLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: TechnicalLogLevel,
    val category: TechnicalLogCategory,
    val tag: String,
    val message: String,
    val details: String? = null,
) {
    fun formatTime(): String = TIME_FORMAT.get()?.format(Date(timestampMs)).orEmpty()

    companion object {
        private val TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
        }
    }

    fun toPlainString(): String = buildString {
        append("[").append(formatTime()).append("] ")
        append("[").append(level.shortLabel).append("] ")
        append("[").append(tag).append("] ")
        append(message)
        if (!details.isNullOrBlank()) {
            append("\n  Details: ").append(details.replace("\n", "\n  "))
        }
    }
}

object TechnicalLogManager {

    private const val MAX_LOG_ENTRIES = 500
    private val nextId = AtomicLong(1L)
    private val lock = Any()

    private val _logs = MutableStateFlow<List<TechnicalLogEntry>>(emptyList())
    val logs: StateFlow<List<TechnicalLogEntry>> = _logs.asStateFlow()

    fun log(
        level: TechnicalLogLevel,
        category: TechnicalLogCategory,
        tag: String,
        message: String,
        details: String? = null,
    ) {
        val entry = TechnicalLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            tag = tag,
            message = message,
            details = details?.takeIf { it.isNotBlank() },
        )
        synchronized(lock) {
            _logs.update { current ->
                val updated = if (current.size >= MAX_LOG_ENTRIES) {
                    current.drop(current.size - MAX_LOG_ENTRIES + 1) + entry
                } else {
                    current + entry
                }
                updated
            }
        }
    }

    fun info(
        category: TechnicalLogCategory,
        tag: String,
        message: String,
        details: String? = null,
    ) = log(TechnicalLogLevel.INFO, category, tag, message, details)

    fun warn(
        category: TechnicalLogCategory,
        tag: String,
        message: String,
        details: String? = null,
    ) = log(TechnicalLogLevel.WARN, category, tag, message, details)

    fun error(
        category: TechnicalLogCategory,
        tag: String,
        message: String,
        details: String? = null,
    ) = log(TechnicalLogLevel.ERROR, category, tag, message, details)

    fun debug(
        category: TechnicalLogCategory,
        tag: String,
        message: String,
        details: String? = null,
    ) = log(TechnicalLogLevel.DEBUG, category, tag, message, details)

    fun clear() {
        synchronized(lock) {
            _logs.value = emptyList()
        }
    }

    fun exportPlainText(categoryFilter: TechnicalLogCategory = TechnicalLogCategory.ALL): String {
        val entries = _logs.value
        val filtered = if (categoryFilter == TechnicalLogCategory.ALL) {
            entries
        } else {
            entries.filter { it.category == categoryFilter }
        }
        if (filtered.isEmpty()) {
            return "No technical log entries recorded."
        }
        return buildString {
            appendLine("=== Loom Technical Runtime Log ===")
            appendLine("Exported: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())}")
            appendLine("Total entries: ${filtered.size}")
            appendLine("----------------------------------------")
            filtered.forEach { entry ->
                appendLine(entry.toPlainString())
            }
            appendLine("=== End of Log ===")
        }
    }
}
