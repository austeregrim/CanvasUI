package org.canvasui.app.canvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.canvasui.app.core.model.GenerationMetadata
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

data class OraLayerSpec(
    val name: String,
    val src: String,
    val x: Int = 0,
    val y: Int = 0,
    val opacity: Float = 1.0f,
    val visible: Boolean = true
)

data class OraDocumentSpec(
    val width: Int,
    val height: Int,
    val layersTopToBottom: List<OraLayerSpec>
)

data class ImportedOraProject(
    val name: String,
    val width: Int,
    val height: Int,
    val layersBottomToTop: List<CanvasLayer>,
    val maskBitmap: Bitmap?,
    val hasActiveMask: Boolean,
    val metadata: GenerationMetadata? = null
)

/**
 * Pure JVM OpenRaster `stack.xml` serializer/parser so XML logic can be unit tested cleanly.
 */
object OraStackXml {

    fun buildStackXml(doc: OraDocumentSpec): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append('\n')
        append("""<image version="0.0.3" w="${doc.width}" h="${doc.height}">""")
        append('\n')
        append("""  <stack name="root" opacity="1.0" visibility="visible">""")
        append('\n')
        for (layer in doc.layersTopToBottom) {
            val vis = if (layer.visible) "visible" else "hidden"
            val op = "%.3f".format(layer.opacity.coerceIn(0f, 1f))
            append(
                """    <layer name="${escapeXml(layer.name)}" src="${escapeXml(layer.src)}" """ +
                    """x="${layer.x}" y="${layer.y}" opacity="$op" visibility="$vis" composite-op="svg:src-over" />"""
            )
            append('\n')
        }
        append("  </stack>\n")
        append("</image>\n")
    }

    fun parseStackXml(xml: String): OraDocumentSpec {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val root = document.documentElement
        val width = root.getAttribute("w").toIntOrNull()?.coerceAtLeast(1) ?: 1024
        val height = root.getAttribute("h").toIntOrNull()?.coerceAtLeast(1) ?: 1024
        val collected = mutableListOf<OraLayerSpec>()
        collectLayers(root, collected)
        return OraDocumentSpec(width = width, height = height, layersTopToBottom = collected)
    }

    private fun collectLayers(parent: Element, out: MutableList<OraLayerSpec>) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            when (el.tagName) {
                "stack" -> collectLayers(el, out)
                "layer" -> {
                    val src = el.getAttribute("src")
                    if (src.isBlank()) continue
                    val name = el.getAttribute("name").ifBlank { src.substringAfterLast('/').removeSuffix(".png") }
                    val x = el.getAttribute("x").toIntOrNull() ?: 0
                    val y = el.getAttribute("y").toIntOrNull() ?: 0
                    val opacity = el.getAttribute("opacity").toFloatOrNull()?.coerceIn(0f, 1f) ?: 1.0f
                    val visible = el.getAttribute("visibility").lowercase() != "hidden"
                    out.add(OraLayerSpec(name = name, src = src, x = x, y = y, opacity = opacity, visible = visible))
                }
            }
        }
    }

    private fun escapeXml(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
}

/**
 * Krita-compatible OpenRaster (.ora) archive exporter & importer.
 */
object OpenRasterCodec {
    const val MIMETYPE = "image/openraster"
    const val MIME_EXTENSION = "ora"

    private val metadataJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun exportOra(
        state: CanvasState,
        compositeBitmap: Bitmap,
        outputStream: OutputStream,
        metadata: GenerationMetadata? = null
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            ZipOutputStream(outputStream).use { zip ->
                // 1. OpenRaster spec REQUIRES `mimetype` as the FIRST entry, STORED uncompressed with no extra bytes.
                val mimeBytes = MIMETYPE.toByteArray(Charsets.US_ASCII)
                val crc = CRC32().apply { update(mimeBytes) }
                val mimeEntry = ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mimeBytes.size.toLong()
                    compressedSize = mimeBytes.size.toLong()
                    this.crc = crc.value
                }
                zip.putNextEntry(mimeEntry)
                zip.write(mimeBytes)
                zip.closeEntry()

                // 2. Write each layer PNG (top-to-bottom in stack.xml)
                val topToBottom = state.layers.asReversed()
                val specs = topToBottom.mapIndexed { idx, layer ->
                    val src = "data/layer_$idx.png"
                    val layerBytes = bitmapToPngBytes(layer.bitmap)
                    putDeflatedEntry(zip, src, layerBytes)
                    OraLayerSpec(
                        name = layer.name,
                        src = src,
                        x = 0,
                        y = 0,
                        opacity = layer.opacity,
                        visible = layer.visible
                    )
                }

                // 3. stack.xml
                val xml = OraStackXml.buildStackXml(
                    OraDocumentSpec(
                        width = state.width,
                        height = state.height,
                        layersTopToBottom = specs
                    )
                )
                putDeflatedEntry(zip, "stack.xml", xml.toByteArray(Charsets.UTF_8))

                // 4. mergedimage.png
                putDeflatedEntry(zip, "mergedimage.png", bitmapToPngBytes(compositeBitmap))

                // 5. Thumbnails/thumbnail.png (<= 256px max edge)
                val maxEdge = 256
                val ratio = (maxEdge.toFloat() / maxOf(compositeBitmap.width, compositeBitmap.height)).coerceAtMost(1f)
                val thumbW = (compositeBitmap.width * ratio).toInt().coerceAtLeast(1)
                val thumbH = (compositeBitmap.height * ratio).toInt().coerceAtLeast(1)
                val thumb = Bitmap.createScaledBitmap(compositeBitmap, thumbW, thumbH, true)
                putDeflatedEntry(zip, "Thumbnails/thumbnail.png", bitmapToPngBytes(thumb))
                if (thumb !== compositeBitmap) thumb.recycle()

                // 6. Optional CanvasUI selection mask
                if (state.hasActiveMask && state.maskBitmap != null) {
                    putDeflatedEntry(zip, "canvasui/mask.png", bitmapToPngBytes(state.maskBitmap))
                }

                // 7. Optional CanvasUI generation metadata
                if (metadata?.hasContent == true) {
                    putDeflatedEntry(
                        zip,
                        "canvasui/metadata.json",
                        metadataJson.encodeToString(metadata).toByteArray(Charsets.UTF_8)
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    suspend fun importOra(
        inputStream: InputStream,
        fallbackName: String = "Krita Project"
    ): ImportedOraProject? = withContext(Dispatchers.IO) {
        runCatching {
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(inputStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val out = ByteArrayOutputStream()
                        zip.copyTo(out)
                        entries[entry.name] = out.toByteArray()
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val stackBytes = entries["stack.xml"] ?: return@runCatching null
            val doc = OraStackXml.parseStackXml(stackBytes.toString(Charsets.UTF_8))

            // Reverse top-to-bottom OpenRaster layers into CanvasUI's bottom-to-top list
            val layers = doc.layersTopToBottom.asReversed().mapNotNull { spec ->
                val raw = entries[spec.src] ?: return@mapNotNull null
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return@mapNotNull null
                val canvasBmp = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)
                Canvas(canvasBmp).drawBitmap(decoded, spec.x.toFloat(), spec.y.toFloat(), null)
                decoded.recycle()
                CanvasLayer(
                    name = spec.name,
                    type = LayerType.IMAGE,
                    bitmap = canvasBmp,
                    visible = spec.visible,
                    opacity = spec.opacity
                )
            }

            val maskBytes = entries["canvasui/mask.png"]
            val maskBmp = if (maskBytes != null) {
                val opts = BitmapFactory.Options().apply { inMutable = true }
                BitmapFactory.decodeByteArray(maskBytes, 0, maskBytes.size, opts)
            } else null

            val metaBytes = entries["canvasui/metadata.json"]
            val importedMeta = metaBytes?.let {
                runCatching { metadataJson.decodeFromString<GenerationMetadata>(it.toString(Charsets.UTF_8)) }.getOrNull()
            }

            ImportedOraProject(
                name = fallbackName.removeSuffix(".ora").ifBlank { "Krita Project" },
                width = doc.width,
                height = doc.height,
                layersBottomToTop = layers,
                maskBitmap = maskBmp,
                hasActiveMask = maskBmp != null,
                metadata = importedMeta
            )
        }.getOrNull()
    }

    private fun bitmapToPngBytes(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun putDeflatedEntry(zip: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply { method = ZipEntry.DEFLATED }
        zip.putNextEntry(entry)
        zip.write(data)
        zip.closeEntry()
    }
}
