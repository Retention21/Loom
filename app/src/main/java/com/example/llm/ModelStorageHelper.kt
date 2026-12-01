package com.example.llm

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.model.ModelFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class InspectedModelUri(
    val displayName: String,
    val fileSizeBytes: Long,
    val format: ModelFormat,
    val hasPersistablePermission: Boolean,
)

object ModelStorageHelper {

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

    /**
     * Stages a model file into app-private storage (`filesDir/models/`) when a direct
     * filesystem path is required (e.g., LiteRT-LM EngineConfig or non-persistable URIs).
     * GGUF models with persistable SAF URIs skip copying to preserve zero-copy mmap & storage.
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

        destFile.absolutePath
    }
}
