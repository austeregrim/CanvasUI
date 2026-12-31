package org.canvasui.app.canvas

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.canvasui.app.core.model.GenerationMetadata
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    PNG("PNG (Lossless)", "png", "image/png"),
    JPEG("JPEG (92%)", "jpg", "image/jpeg"),
    WEBP("WebP (92%)", "webp", "image/webp")
}

object ImageIoHelper {
    private const val MAX_IMPORT_DIMENSION = 4096

    data class ImageMetadata(
        val width: Int,
        val height: Int,
        val rotationDegrees: Float
    )

    suspend fun inspectUriMetadata(context: Context, uri: Uri): ImageMetadata? =
        withContext(Dispatchers.IO) {
            runCatching {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                val rawW = boundsOpts.outWidth
                val rawH = boundsOpts.outHeight
                if (rawW <= 0 || rawH <= 0) return@runCatching null

                val rotation = readExifRotation(context, uri)
                if (rotation == 90f || rotation == 270f) {
                    ImageMetadata(width = rawH, height = rawW, rotationDegrees = rotation)
                } else {
                    ImageMetadata(width = rawW, height = rawH, rotationDegrees = rotation)
                }
            }.getOrNull()
        }

    suspend fun decodePreview(context: Context, uri: Uri, maxEdge: Int = 1600): Bitmap? =
        decodeUriSafely(context, uri, maxEdge = maxEdge)

    suspend fun decodeCropAndScale(
        context: Context,
        uri: Uri,
        crop: NormalizedCropRect,
        targetWidth: Int?,
        targetHeight: Int?
    ): Bitmap? = withContext(Dispatchers.IO) {
        val meta = inspectUriMetadata(context, uri) ?: return@withContext null
        val cropPx = crop.toPixelRect(meta.width, meta.height)

        var sampleSize = 1
        if (targetWidth != null && targetHeight != null && targetWidth > 0 && targetHeight > 0) {
            // Keep at least 2x target pixels for crisp downscaling while avoiding unnecessary memory spikes
            while ((cropPx.width / (sampleSize * 2)) >= targetWidth &&
                (cropPx.height / (sampleSize * 2)) >= targetHeight
            ) {
                sampleSize *= 2
            }
        }

        var rawBmp: Bitmap? = null
        while (rawBmp == null && sampleSize <= 16) {
            try {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                rawBmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                }
                if (rawBmp == null) return@withContext null
            } catch (_: OutOfMemoryError) {
                sampleSize *= 2
            }
        }
        val decoded = rawBmp ?: return@withContext null

        val rotated = if (meta.rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(meta.rotationDegrees) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val cropped = if (crop.isFullImage) {
            rotated
        } else {
            val rect = crop.toPixelRect(rotated.width, rotated.height)
            Bitmap.createBitmap(rotated, rect.left, rect.top, rect.width, rect.height).also {
                if (it !== rotated) rotated.recycle()
            }
        }

        if (targetWidth != null && targetHeight != null && targetWidth > 0 && targetHeight > 0 &&
            (cropped.width != targetWidth || cropped.height != targetHeight)
        ) {
            Bitmap.createScaledBitmap(cropped, targetWidth, targetHeight, true).also {
                if (it !== cropped) cropped.recycle()
            }
        } else {
            cropped
        }
    }

    suspend fun decodeUriSafely(context: Context, uri: Uri, maxEdge: Int = MAX_IMPORT_DIMENSION): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                val rawW = boundsOpts.outWidth
                val rawH = boundsOpts.outHeight
                if (rawW <= 0 || rawH <= 0) return@runCatching null

                var sampleSize = 1
                while (maxOf(rawW / sampleSize, rawH / sampleSize) > maxEdge) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val rawBmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@runCatching null

                val rotation = readExifRotation(context, uri)
                if (rotation != 0f) {
                    val matrix = Matrix().apply { postRotate(rotation) }
                    val rotated = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
                    if (rotated !== rawBmp) rawBmp.recycle()
                    rotated
                } else {
                    rawBmp
                }
            }.getOrNull()
        }

    private fun readExifRotation(context: Context, uri: Uri): Float = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)

    suspend fun readGenerationMetadata(context: Context, uri: Uri): GenerationMetadata? =
        readGenerationMetadataDetailed(context, uri)?.metadata

    suspend fun readGenerationMetadataDetailed(context: Context, uri: Uri): ExtractedImageMetadata? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val maxBytes = 32 * 1024 * 1024
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) return@use null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: return@runCatching null

                if (ImageMetadataCodec.isPng(bytes)) {
                    return@runCatching ImageMetadataCodec.extractDetailedFromPng(bytes)
                }
                val exifComment = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
                        ?: exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
                }
                ImageMetadataCodec.decodeDetailedFromExif(exifComment)
            }.getOrNull()
        }

    suspend fun writeToUri(
        context: Context,
        bitmap: Bitmap,
        uri: Uri,
        format: ExportFormat,
        metadata: GenerationMetadata? = null
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val hasMeta = metadata?.hasContent == true
            if (format == ExportFormat.PNG) {
                val rawOut = ByteArrayOutputStream()
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, rawOut)
                if (!ok) return@runCatching false
                val finalBytes = if (hasMeta) {
                    ImageMetadataCodec.embedIntoPng(rawOut.toByteArray(), metadata!!)
                } else {
                    rawOut.toByteArray()
                }
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(finalBytes)
                } ?: return@runCatching false
                true
            } else {
                val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                val tmp = File(exportDir, "export_${System.currentTimeMillis()}.${format.extension}")
                try {
                    FileOutputStream(tmp).use { out ->
                        when (format) {
                            ExportFormat.JPEG -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                            ExportFormat.WEBP -> bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, out)
                            ExportFormat.PNG -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                    if (hasMeta) {
                        runCatching {
                            val exif = ExifInterface(tmp)
                            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, ImageMetadataCodec.encodeForExif(metadata!!))
                            exif.saveAttributes()
                        }
                    }
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tmp.inputStream().use { input -> input.copyTo(out) }
                    } ?: return@runCatching false
                    true
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }
        }.getOrDefault(false)
    }

    suspend fun createShareIntent(
        context: Context,
        bitmap: Bitmap,
        name: String,
        format: ExportFormat = ExportFormat.PNG,
        metadata: GenerationMetadata? = null
    ): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safe = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "canvasui_export" }
            val file = File(exportDir, "$safe.${format.extension}")
            val hasMeta = metadata?.hasContent == true
            if (format == ExportFormat.PNG) {
                val rawOut = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, rawOut)
                val finalBytes = if (hasMeta) {
                    ImageMetadataCodec.embedIntoPng(rawOut.toByteArray(), metadata!!)
                } else {
                    rawOut.toByteArray()
                }
                FileOutputStream(file).use { out -> out.write(finalBytes) }
            } else {
                FileOutputStream(file).use { out ->
                    when (format) {
                        ExportFormat.JPEG -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                        ExportFormat.WEBP -> bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, out)
                        ExportFormat.PNG -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                }
                if (hasMeta) {
                    runCatching {
                        val exif = ExifInterface(file)
                        exif.setAttribute(ExifInterface.TAG_USER_COMMENT, ImageMetadataCodec.encodeForExif(metadata!!))
                        exif.saveAttributes()
                    }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }.getOrNull()
    }
}
