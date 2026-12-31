package org.canvasui.app.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.canvasui.app.core.model.GenerationMetadata
import java.io.File
import java.io.FileOutputStream

@Serializable
data class LayerMeta(
    val id: String,
    val name: String,
    val type: LayerType,
    val visible: Boolean,
    val opacity: Float,
    val locked: Boolean
)

@Serializable
data class ProjectMeta(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val activeLayerId: String? = null,
    val hasActiveMask: Boolean = false,
    val layers: List<LayerMeta> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val generationMetadata: GenerationMetadata? = null
)

data class ProjectSummary(
    val meta: ProjectMeta,
    val thumbnailPath: String?
)

/**
 * Pure-JVM atomic file writer so writes never corrupt existing targets on crash/error.
 */
object AtomicFileWriter {
    fun writeBytes(target: File, write: (FileOutputStream) -> Unit) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                write(out)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    throw IllegalStateException("Failed to rename ${tmp.absolutePath} to ${target.absolutePath}")
                }
            }
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            throw t
        }
    }

    fun writeText(target: File, text: String) {
        writeBytes(target) { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        }
    }
}

class ProjectRepository(
    private val context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
) {
    private val ioMutex = Mutex()

    private val rootDir: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    private val autoSaveDir: File
        get() = File(context.filesDir, "autosave")

    private fun projectDir(id: String): File = File(rootDir, id).apply { mkdirs() }

    suspend fun saveProject(
        state: CanvasState,
        compositeBitmap: Bitmap? = null,
        metadata: GenerationMetadata? = null
    ) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            writeCanvasToDirectory(projectDir(state.projectId), state, compositeBitmap, metadata)
        }
    }

    suspend fun saveAutoSaveDraft(
        state: CanvasState,
        compositeBitmap: Bitmap? = null,
        metadata: GenerationMetadata? = null
    ) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            autoSaveDir.mkdirs()
            writeCanvasToDirectory(autoSaveDir, state, compositeBitmap, metadata)
        }
    }

    suspend fun hasAutoSaveDraft(): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            File(autoSaveDir, "project.json").exists()
        }
    }

    suspend fun loadAutoSaveDraftInto(engine: CanvasEngine): ProjectMeta? = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            loadFromDirectory(autoSaveDir, engine)
        }
    }

    suspend fun clearAutoSaveDraft() = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            if (autoSaveDir.exists()) autoSaveDir.deleteRecursively()
        }
    }

    suspend fun listProjects(): List<ProjectSummary> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            rootDir.listFiles { f -> f.isDirectory }
                ?.mapNotNull { dir ->
                    val metaFile = File(dir, "project.json")
                    if (!metaFile.exists()) return@mapNotNull null
                    val meta = runCatching { json.decodeFromString<ProjectMeta>(metaFile.readText()) }.getOrNull()
                        ?: return@mapNotNull null
                    val thumb = File(dir, "thumb.png").takeIf { it.exists() }?.absolutePath
                    ProjectSummary(meta, thumb)
                }
                ?.sortedByDescending { it.meta.updatedAtMs }
                .orEmpty()
        }
    }

    suspend fun loadProjectInto(id: String, engine: CanvasEngine): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            loadFromDirectory(File(rootDir, id), engine) != null
        }
    }

    suspend fun loadProjectMetaInto(id: String, engine: CanvasEngine): ProjectMeta? = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            loadFromDirectory(File(rootDir, id), engine)
        }
    }

    suspend fun deleteProject(id: String) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val dir = File(rootDir, id)
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    private fun writeCanvasToDirectory(
        dir: File,
        state: CanvasState,
        compositeBitmap: Bitmap?,
        metadata: GenerationMetadata? = null
    ) {
        dir.mkdirs()
        val layerMetas = mutableListOf<LayerMeta>()

        for (layer in state.layers) {
            val file = File(dir, "layer_${layer.id}.png")
            AtomicFileWriter.writeBytes(file) { out ->
                layer.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            layerMetas.add(
                LayerMeta(
                    id = layer.id,
                    name = layer.name,
                    type = layer.type,
                    visible = layer.visible,
                    opacity = layer.opacity,
                    locked = layer.locked
                )
            )
        }

        // Remove orphaned layer files
        val activeIds = state.layers.map { "layer_${it.id}.png" }.toSet()
        dir.listFiles { f -> f.name.startsWith("layer_") && f.name.endsWith(".png") }
            ?.filter { it.name !in activeIds }
            ?.forEach { it.delete() }

        val maskFile = File(dir, "mask.png")
        if (state.hasActiveMask && state.maskBitmap != null) {
            AtomicFileWriter.writeBytes(maskFile) { out ->
                state.maskBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } else if (maskFile.exists()) {
            maskFile.delete()
        }

        if (compositeBitmap != null) {
            val maxThumb = 256
            val ratio = (maxThumb.toFloat() / maxOf(compositeBitmap.width, compositeBitmap.height)).coerceAtMost(1f)
            val thumbW = (compositeBitmap.width * ratio).toInt().coerceAtLeast(1)
            val thumbH = (compositeBitmap.height * ratio).toInt().coerceAtLeast(1)
            val thumb = Bitmap.createScaledBitmap(compositeBitmap, thumbW, thumbH, true)
            try {
                AtomicFileWriter.writeBytes(File(dir, "thumb.png")) { out ->
                    thumb.compress(Bitmap.CompressFormat.PNG, 90, out)
                }
            } finally {
                if (thumb !== compositeBitmap) thumb.recycle()
            }
        }

        val meta = ProjectMeta(
            id = state.projectId,
            name = state.projectName,
            width = state.width,
            height = state.height,
            activeLayerId = state.activeLayerId,
            hasActiveMask = state.hasActiveMask,
            layers = layerMetas,
            updatedAtMs = System.currentTimeMillis(),
            generationMetadata = metadata
        )
        // Write metadata last so a crash never leaves half-written project.json
        AtomicFileWriter.writeText(File(dir, "project.json"), json.encodeToString(meta))
    }

    private fun loadFromDirectory(dir: File, engine: CanvasEngine): ProjectMeta? {
        val metaFile = File(dir, "project.json")
        if (!metaFile.exists()) return null
        val meta = runCatching { json.decodeFromString<ProjectMeta>(metaFile.readText()) }.getOrNull()
            ?: return null

        val layers = meta.layers.mapNotNull { lm ->
            val file = File(dir, "layer_${lm.id}.png")
            if (!file.exists()) return@mapNotNull null
            val opts = BitmapFactory.Options().apply { inMutable = true }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@mapNotNull null
            CanvasLayer(
                id = lm.id,
                name = lm.name,
                type = lm.type,
                bitmap = bmp,
                visible = lm.visible,
                opacity = lm.opacity,
                locked = lm.locked
            )
        }
        val maskFile = File(dir, "mask.png")
        val maskBmp = if (maskFile.exists()) {
            BitmapFactory.decodeFile(maskFile.absolutePath, BitmapFactory.Options().apply { inMutable = true })
        } else null

        engine.loadProject(
            projectId = meta.id,
            projectName = meta.name,
            width = meta.width,
            height = meta.height,
            layers = layers,
            activeLayerId = meta.activeLayerId,
            maskBitmap = maskBmp,
            hasActiveMask = meta.hasActiveMask && maskBmp != null
        )
        return meta
    }
}
