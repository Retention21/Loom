package com.example.llm

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.example.data.model.ModelFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class InspectedModelUri(
    val displayName: String,
    val fileSizeBytes: Long,
    val format: ModelFormat,
    val hasPersistablePermission: Boolean,
)

object ModelStorageHelper {

    private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46) // "GGUF"

    fun inspectUri(context: Context, uri: Uri): InspectedModelUri? {
        val resolver = context.contentResolver
        val persistable = runCatching {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            true
        }.getOrDefault(false)

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "model"
        var sizeBytes = 0L

        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }

        val lower = displayName.lowercase()
        val format = when {
            lower.endsWith(".litertlm") || lower.endsWith(".task") -> ModelFormat.LITERT_LM
            lower.endsWith(".gguf") -> ModelFormat.GGUF
            else -> return null
        }

        return InspectedModelUri(
            displayName = displayName,
            fileSizeBytes = sizeBytes,
            format = format,
            hasPersistablePermission = persistable,
        )
    }

    fun detectAudioCapableName(fileName: String, format: ModelFormat): Boolean {
        if (format != ModelFormat.LITERT_LM) return false
        val lower = fileName.lowercase()
        val keywords = listOf(
            "gemma-3n", "gemma3n", "gemma-4", "gemma4",
            "audio", "omni", "speech", "voice", "ultravox",
        )
        return keywords.any { lower.contains(it) }
    }

    fun voiceMessagesDir(context: Context): File =
        File(context.filesDir, "voice_messages").apply { mkdirs() }

    fun verifyGgufFileMagic(path: String): Boolean = runCatching {
        val header = ByteArray(4)
        FileInputStream(File(path)).use { input ->
            input.read(header) == 4 && header.contentEquals(GGUF_MAGIC)
        }
    }.getOrDefault(false)

    fun verifyGgufUriMagic(context: Context, uri: Uri): Boolean = runCatching {
        val header = ByteArray(4)
        context.contentResolver.openInputStream(uri)?.use { input ->
            input.read(header) == 4 && header.contentEquals(GGUF_MAGIC)
        } ?: false
    }.getOrDefault(false)

    fun openReadOnlyFd(context: Context, uri: Uri): ParcelFileDescriptor? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")
    }.getOrNull()

    /**
     * Stages a model file into app-private storage (`filesDir/models/`) when a direct
     * filesystem path is required (e.g., LiteRT-LM EngineConfig, non-persistable URIs,
     * or fallback when `/proc/self/fd/<fd>` cannot be mmapped).
     */
    suspend fun stageModelToPrivateStorage(
        context: Context,
        uri: Uri,
        fileName: String,
        totalBytes: Long,
        onProgress: (Float) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
        val sanitized = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(modelsDir, "${System.currentTimeMillis()}_$sanitized")
        val buffer = ByteArray(1024 * 1024)
        var copied = 0L

        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Copying model stream to ${destFile.name} (${TelemetryHelper.formatBytes(totalBytes)})",
        )

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (totalBytes > 0L) {
                            onProgress((copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            } ?: error("Unable to open selected model file stream.")
        } catch (t: Throwable) {
            TechnicalLogManager.error(
                category = TechnicalLogCategory.STORAGE,
                tag = "Storage",
                message = "Failed staging model stream: ${t.message}",
            )
            runCatching { destFile.delete() }
            throw t
        }

        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Staging complete: ${destFile.absolutePath} (${TelemetryHelper.formatBytes(copied)})",
        )
        destFile.absolutePath
    }

    /**
     * Measures strictly inference-accelerating cache data (compiled OpenCL shaders / repacked weight caches).
     */
    fun getInferenceCacheSizeBytes(context: Context): Long {
        val shaderCache = File(context.cacheDir, "litertlm_cache")
        if (!shaderCache.exists()) return 0L
        return shaderCache.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Purges non-inference scratch artifacts if any exist, or clears compiled shader cache on user request.
     */
    suspend fun clearInferenceCache(
        context: Context,
        includeShaderCache: Boolean = true,
    ): Long = withContext(Dispatchers.IO) {
        var reclaimed = 0L
        val cacheRoot = context.cacheDir ?: return@withContext 0L
        cacheRoot.listFiles()?.forEach { child ->
            val isShaderDir = child.name == "litertlm_cache"
            if (!isShaderDir || includeShaderCache) {
                reclaimed += child.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                runCatching { child.deleteRecursively() }
            }
        }
        TechnicalLogManager.info(
            category = TechnicalLogCategory.STORAGE,
            tag = "Storage",
            message = "Inference cache cleared (reclaimed ${TelemetryHelper.formatBytes(reclaimed)}, includeShaders=$includeShaderCache)",
        )
        reclaimed
    }

    suspend fun pruneNonInferenceTempCaches(context: Context) = withContext(Dispatchers.IO) {
        val cacheRoot = context.cacheDir ?: return@withContext
        cacheRoot.listFiles()?.forEach { child ->
            if (child.name != "litertlm_cache") {
                runCatching { child.deleteRecursively() }
            }
        }
    }
}
