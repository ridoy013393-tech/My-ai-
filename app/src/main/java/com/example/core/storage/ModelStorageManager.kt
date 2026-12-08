package com.example.core.storage

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.core.gguf.GgufHeaderParser
import com.example.core.gguf.ModelCompatibilityChecker
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.ImportedModelInfo
import com.example.core.model.ModelCompatibilityStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed interface ModelImportResult {
    data class Success(val model: ImportedModelInfo) : ModelImportResult
    data class Failure(val message: String) : ModelImportResult
}

/**
 * Handles zero-permission SAF (.gguf) file inspection, header validation,
 * storage space checks, and buffered copying into app-private filesDir/models.
 */
class ModelStorageManager(
    private val context: Context,
) {
    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    suspend fun importModelFromUri(
        uri: Uri,
        memorySnapshot: DeviceMemorySnapshot,
        onStageInspecting: (String) -> Unit,
        onCopyProgress: (fileName: String, percent: Int) -> Unit,
    ): ModelImportResult = withContext(Dispatchers.IO) {
        val (rawName, reportedSize) = queryUriMetadata(uri)
        val fileName = rawName.ifBlank { "imported_model.gguf" }

        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            return@withContext ModelImportResult.Failure(
                "Selected file '$fileName' does not have a .gguf extension. Please pick a valid GGUF model file."
            )
        }

        onStageInspecting(fileName)

        // 1. Validate GGUF header BEFORE copying gigabytes to private storage
        val headerResult = context.contentResolver.openInputStream(uri)?.use { stream ->
            GgufHeaderParser.parse(stream, fileName)
        } ?: return@withContext ModelImportResult.Failure(
            "Unable to open '$fileName'. Please check file permissions or pick the file again."
        )

        val metadata = headerResult.getOrElse { err ->
            return@withContext ModelImportResult.Failure(
                "GGUF validation failed for '$fileName': ${err.message ?: "Corrupt or unsupported header."}"
            )
        }

        // 2. Check available internal storage space before copying
        val sizeToCheck = reportedSize.coerceAtLeast(1L)
        if (reportedSize > 0L) {
            val availableBytes = availableInternalBytes()
            if (availableBytes < reportedSize + 128L * 1024L * 1024L) {
                val neededMb = reportedSize / (1024L * 1024L)
                val freeMb = availableBytes / (1024L * 1024L)
                return@withContext ModelImportResult.Failure(
                    "Not enough internal storage ($freeMb MB free, need at least ${neededMb + 128} MB to import '$fileName')."
                )
            }
        }

        // 3. Evaluate compatibility with current device RAM before copy if size is known
        if (reportedSize > 0L) {
            val preCheck = ModelCompatibilityChecker.evaluate(metadata, sizeToCheck, memorySnapshot)
            if (!preCheck.status.isLoadable) {
                return@withContext ModelImportResult.Failure(preCheck.detailMessage)
            }
        }

        // 4. Stream copy in 256KB chunks into app-private storage so llama.cpp can mmap directly
        val modelId = UUID.randomUUID().toString()
        val destFile = File(modelsDir, "$modelId.gguf")
        var totalCopied = 0L

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext ModelImportResult.Failure("Failed to read '$fileName' stream.")

            input.use { inStream ->
                FileOutputStream(destFile).use { outStream ->
                    val buffer = ByteArray(256 * 1024)
                    var lastReportedPct = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val bytesRead = inStream.read(buffer)
                        if (bytesRead <= 0) break
                        outStream.write(buffer, 0, bytesRead)
                        totalCopied += bytesRead
                        if (reportedSize > 0L) {
                            val pct = ((totalCopied * 100L) / reportedSize).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                onCopyProgress(fileName, pct)
                            }
                        }
                    }
                    outStream.flush()
                }
            }
        } catch (t: Throwable) {
            destFile.delete()
            return@withContext ModelImportResult.Failure(
                "Import interrupted: ${t.localizedMessage ?: "Failed writing model file."}"
            )
        }

        val finalSize = destFile.length().coerceAtLeast(totalCopied)
        if (finalSize <= 64L) {
            destFile.delete()
            return@withContext ModelImportResult.Failure("Imported file is empty or unreadable.")
        }

        // 5. Final compatibility gate on exact disk size
        val report = ModelCompatibilityChecker.evaluate(metadata, finalSize, memorySnapshot)
        if (report.status == ModelCompatibilityStatus.INCOMPATIBLE_TOO_LARGE ||
            report.status == ModelCompatibilityStatus.INCOMPATIBLE_UNSUPPORTED_ARCH ||
            report.status == ModelCompatibilityStatus.INCOMPATIBLE_CORRUPT
        ) {
            destFile.delete()
            return@withContext ModelImportResult.Failure(report.detailMessage)
        }

        val now = System.currentTimeMillis()
        val imported = ImportedModelInfo(
            id = modelId,
            displayName = metadata.modelName,
            filePath = destFile.absolutePath,
            fileSizeBytes = finalSize,
            architecture = metadata.architecture,
            quantization = metadata.quantizationLabel,
            contextLengthLimit = metadata.contextLength ?: 2048,
            blockCount = metadata.blockCount ?: 24,
            chatTemplateFamily = metadata.detectedTemplateFamily,
            rawChatTemplate = metadata.chatTemplate,
            compatibilityStatus = report.status,
            compatibilityNote = report.detailMessage,
            importedAt = now,
            lastUsedAt = now,
        )

        ModelImportResult.Success(imported)
    }

    fun deleteModelFile(filePath: String) {
        runCatching {
            val file = File(filePath)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun queryUriMetadata(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "model.gguf" } ?: "model.gguf"
        }
        return name to size
    }

    private fun availableInternalBytes(): Long {
        val stat = StatFs(modelsDir.absolutePath)
        return stat.availableBytes
    }
}
