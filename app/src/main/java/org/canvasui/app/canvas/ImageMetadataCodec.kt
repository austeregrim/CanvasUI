package org.canvasui.app.canvas

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.canvasui.app.core.model.GenerationMetadata
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream

data class ExtractedImageMetadata(
    val metadata: GenerationMetadata,
    val sourceFormat: String
)

/**
 * Pure-JVM codec for embedding and extracting AI generation metadata in PNG chunks,
 * EXIF UserComment strings, Automatic1111 `parameters`, and ComfyUI `prompt` graphs.
 */
object ImageMetadataCodec {
    const val PNG_KEY_CANVASUI = "canvasui"
    const val PNG_KEY_PARAMETERS = "parameters"
    const val PNG_KEY_COMFY_PROMPT = "prompt"
    const val EXIF_PREFIX = "CanvasUI:"

    private val pngSignature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun isPng(bytes: ByteArray): Boolean {
        if (bytes.size < pngSignature.size) return false
        for (i in pngSignature.indices) {
            if (bytes[i] != pngSignature[i]) return false
        }
        return true
    }

    fun embedIntoPng(pngBytes: ByteArray, metadata: GenerationMetadata): ByteArray {
        if (!isPng(pngBytes) || !metadata.hasContent) return pngBytes
        val out = ByteArrayOutputStream(pngBytes.size + 1024)
        out.write(pngSignature)

        val buf = ByteBuffer.wrap(pngBytes)
        buf.position(pngSignature.size)
        var injected = false

        while (buf.remaining() >= 12) {
            val chunkStart = buf.position()
            val length = buf.int
            if (length < 0 || buf.remaining() < length + 8) {
                // Truncated/corrupt PNG; return original unmodified
                return pngBytes
            }
            val typeBytes = ByteArray(4)
            buf.get(typeBytes)
            val chunkType = String(typeBytes, Charsets.US_ASCII)
            val data = ByteArray(length)
            buf.get(data)
            val crc = buf.int

            // Strip any previous CanvasUI or parameters tEXt chunks to avoid duplicates
            if (chunkType == "tEXt") {
                val nulIdx = data.indexOf(0.toByte())
                if (nulIdx > 0) {
                    val key = String(data, 0, nulIdx, Charsets.ISO_8859_1)
                    if (key == PNG_KEY_CANVASUI || key == PNG_KEY_PARAMETERS) {
                        continue
                    }
                }
            }

            if (chunkType == "IEND" && !injected) {
                val jsonPayload = json.encodeToString(metadata)
                writeTextChunk(out, PNG_KEY_CANVASUI, jsonPayload)
                val a1111 = metadata.toA1111Parameters()
                if (a1111.isNotBlank()) {
                    writeTextChunk(out, PNG_KEY_PARAMETERS, a1111)
                }
                injected = true
            }

            // Copy original chunk verbatim
            out.write(pngBytes, chunkStart, 12 + length)
            // Keep `crc` referenced cleanly
            @Suppress("UNUSED_VARIABLE")
            val _crc = crc
        }

        return out.toByteArray()
    }

    fun extractFromPng(pngBytes: ByteArray): GenerationMetadata? =
        extractDetailedFromPng(pngBytes)?.metadata

    fun extractDetailedFromPng(pngBytes: ByteArray): ExtractedImageMetadata? {
        if (!isPng(pngBytes)) return null
        val textEntries = linkedMapOf<String, String>()
        val buf = ByteBuffer.wrap(pngBytes)
        buf.position(pngSignature.size)

        while (buf.remaining() >= 12) {
            val length = buf.int
            if (length < 0 || buf.remaining() < length + 8) break
            val typeBytes = ByteArray(4)
            buf.get(typeBytes)
            val chunkType = String(typeBytes, Charsets.US_ASCII)
            val data = ByteArray(length)
            buf.get(data)
            buf.int // crc

            when (chunkType) {
                "tEXt" -> {
                    val nulIdx = data.indexOf(0.toByte())
                    if (nulIdx > 0) {
                        val key = String(data, 0, nulIdx, Charsets.ISO_8859_1)
                        val value = String(data, nulIdx + 1, data.size - nulIdx - 1, Charsets.UTF_8)
                        textEntries[key] = value
                    }
                }
                "zTXt" -> {
                    val nulIdx = data.indexOf(0.toByte())
                    if (nulIdx > 0 && nulIdx + 2 <= data.size) {
                        val key = String(data, 0, nulIdx, Charsets.ISO_8859_1)
                        val compressionMethod = data[nulIdx + 1].toInt()
                        if (compressionMethod == 0) {
                            inflateUtf8(data, nulIdx + 2)?.let { textEntries[key] = it }
                        }
                    }
                }
                "iTXt" -> {
                    val nulIdx = data.indexOf(0.toByte())
                    if (nulIdx > 0 && nulIdx + 2 < data.size) {
                        val key = String(data, 0, nulIdx, Charsets.ISO_8859_1)
                        val compressionFlag = data[nulIdx + 1].toInt()
                        val compressionMethod = data[nulIdx + 2].toInt()
                        // skip languageTag (nul), translatedKeyword (nul)
                        val langEnd = indexOfByte(data, 0.toByte(), nulIdx + 3)
                        if (langEnd >= 0) {
                            val transEnd = indexOfByte(data, 0.toByte(), langEnd + 1)
                            if (transEnd >= 0 && transEnd + 1 <= data.size) {
                                val textStart = transEnd + 1
                                if (compressionFlag == 0) {
                                    val value = String(data, textStart, data.size - textStart, Charsets.UTF_8)
                                    textEntries[key] = value
                                } else if (compressionFlag == 1 && compressionMethod == 0) {
                                    inflateUtf8(data, textStart)?.let { textEntries[key] = it }
                                }
                            }
                        }
                    }
                }
                "IEND" -> break
            }
        }

        textEntries[PNG_KEY_CANVASUI]?.let { raw ->
            runCatching { json.decodeFromString<GenerationMetadata>(raw) }
                .getOrNull()?.takeIf { it.hasContent }?.let {
                    return ExtractedImageMetadata(it, "CanvasUI")
                }
        }
        textEntries[PNG_KEY_PARAMETERS]?.let { raw ->
            parseA1111Parameters(raw)?.takeIf { it.hasContent }?.let {
                return ExtractedImageMetadata(it, "Automatic1111")
            }
        }
        textEntries[PNG_KEY_COMFY_PROMPT]?.let { raw ->
            parseComfyPromptGraph(raw)?.takeIf { it.hasContent }?.let {
                return ExtractedImageMetadata(it, "ComfyUI")
            }
        }
        return null
    }

    fun encodeForExif(metadata: GenerationMetadata): String =
        EXIF_PREFIX + json.encodeToString(metadata)

    fun decodeFromExif(comment: String?): GenerationMetadata? =
        decodeDetailedFromExif(comment)?.metadata

    fun decodeDetailedFromExif(comment: String?): ExtractedImageMetadata? {
        val raw = stripExifPrefix(comment)
        if (raw.isEmpty()) return null
        if (raw.startsWith(EXIF_PREFIX)) {
            val payload = raw.removePrefix(EXIF_PREFIX).trim()
            runCatching { json.decodeFromString<GenerationMetadata>(payload) }
                .getOrNull()?.takeIf { it.hasContent }?.let {
                    return ExtractedImageMetadata(it, "CanvasUI")
                }
        }
        if (raw.startsWith("{")) {
            runCatching { json.decodeFromString<GenerationMetadata>(raw) }
                .getOrNull()?.takeIf { it.hasContent }?.let {
                    return ExtractedImageMetadata(it, "CanvasUI")
                }
            parseComfyPromptGraph(raw)?.takeIf { it.hasContent }?.let {
                return ExtractedImageMetadata(it, "ComfyUI")
            }
        }
        return parseA1111Parameters(raw)?.takeIf { it.hasContent }?.let {
            ExtractedImageMetadata(it, "Automatic1111")
        }
    }

    private fun stripExifPrefix(comment: String?): String {
        if (comment == null) return ""
        val trimmedNul = comment.trim('\u0000', ' ', '\t', '\r', '\n')
        val prefixes = listOf(
            "ASCII\u0000\u0000\u0000",
            "UNICODE\u0000",
            "JIS\u0000\u0000\u0000\u0000"
        )
        for (prefix in prefixes) {
            if (comment.startsWith(prefix)) {
                return comment.removePrefix(prefix).trim('\u0000', ' ', '\t', '\r', '\n')
            }
        }
        return trimmedNul
    }

    private fun inflateUtf8(data: ByteArray, offset: Int): String? {
        if (offset >= data.size) return null
        return runCatching {
            InflaterInputStream(ByteArrayInputStream(data, offset, data.size - offset)).use { stream ->
                stream.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull()
    }

    fun parseA1111Parameters(raw: String): GenerationMetadata? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        val lines = text.lines()
        val stepsLineIdx = lines.indexOfFirst { it.trimStart().startsWith("Steps:", ignoreCase = true) }
        val negLineIdx = lines.indexOfFirst { it.trimStart().startsWith("Negative prompt:", ignoreCase = true) }

        val promptEnd = listOfNotNull(
            negLineIdx.takeIf { it >= 0 },
            stepsLineIdx.takeIf { it >= 0 }
        ).minOrNull() ?: lines.size

        val prompt = lines.subList(0, promptEnd).joinToString("\n").trim()
        val negative = if (negLineIdx >= 0) {
            val negEnd = stepsLineIdx.takeIf { it > negLineIdx } ?: lines.size
            val negLines = lines.subList(negLineIdx, negEnd).toMutableList()
            negLines[0] = negLines[0].trimStart().removePrefix("Negative prompt:").trim()
            negLines.joinToString("\n").trim()
        } else ""

        val kvMap = mutableMapOf<String, String>()
        if (stepsLineIdx >= 0) {
            val paramText = lines.subList(stepsLineIdx, lines.size).joinToString(" ")
            val pairRegex = Regex("""([A-Za-z][A-Za-z0-9 _/-]*?):\s*([^,]+)""")
            for (m in pairRegex.findAll(paramText)) {
                kvMap[m.groupValues[1].trim().lowercase()] = m.groupValues[2].trim()
            }
        }

        val sizeParts = kvMap["size"]?.split("x", "X", "×")
        val width = sizeParts?.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
        val height = sizeParts?.getOrNull(1)?.trim()?.toIntOrNull() ?: 0

        val meta = GenerationMetadata(
            prompt = prompt,
            negativePrompt = negative,
            styleName = kvMap["style"].orEmpty(),
            modelFilename = kvMap["model"].orEmpty(),
            workMode = kvMap["mode"].orEmpty().ifBlank { "GENERATE" },
            strength = kvMap["denoising strength"]?.toFloatOrNull() ?: 1.0f,
            seed = kvMap["seed"]?.toLongOrNull() ?: 0L,
            steps = kvMap["steps"]?.toIntOrNull() ?: 20,
            cfgScale = kvMap["cfg scale"]?.toFloatOrNull() ?: 7.0f,
            sampler = kvMap["sampler"].orEmpty(),
            width = width,
            height = height
        )
        return meta.takeIf { it.hasContent }
    }

    fun parseComfyPromptGraph(rawJson: String): GenerationMetadata? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null

        var positiveText = ""
        var negativeText = ""
        var modelFilename = ""
        var seed = 0L
        var steps = 20
        var cfg = 7.0f
        var fluxGuidance: Float? = null
        var sampler = ""
        var scheduler = ""
        var denoise = 1.0f
        var width = 0
        var height = 0

        fun resolveConditioningText(id: String, visited: MutableSet<String>): String? {
            if (!visited.add(id)) return null
            val node = root[id] as? JsonObject ?: return null
            val classType = node["class_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val inputs = node["inputs"]?.jsonObject ?: return null

            when (classType) {
                "ConditioningZeroOut" -> return ""
                "CLIPTextEncode" -> {
                    val txt = inputs["text"]?.jsonPrimitive?.contentOrNull
                    if (txt != null) return txt
                }
                "CLIPTextEncodeFlux" -> {
                    val t5 = inputs["t5xxl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val clipL = inputs["clip_l"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    if (t5 != null || clipL != null) return t5 ?: clipL
                }
                "CLIPTextEncodeSDXL" -> {
                    val g = inputs["text_g"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    val l = inputs["text_l"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    if (g != null || l != null) return g ?: l
                }
            }

            val linkKeys = listOf("conditioning", "positive", "conditioning_1", "conditioning_to", "cond")
            for (key in linkKeys) {
                val refId = (inputs[key] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: continue
                val resolved = resolveConditioningText(refId, visited)
                if (resolved != null) return resolved
            }
            return null
        }

        for ((_, value) in root) {
            val node = value as? JsonObject ?: continue
            val classType = node["class_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val inputs = node["inputs"]?.jsonObject ?: continue

            when (classType) {
                "KSampler", "KSamplerAdvanced" -> {
                    seed = inputs["seed"]?.jsonPrimitive?.longOrNull
                        ?: inputs["noise_seed"]?.jsonPrimitive?.longOrNull
                        ?: seed
                    steps = inputs["steps"]?.jsonPrimitive?.intOrNull ?: steps
                    cfg = inputs["cfg"]?.jsonPrimitive?.floatOrNull ?: cfg
                    sampler = inputs["sampler_name"]?.jsonPrimitive?.contentOrNull ?: sampler
                    scheduler = inputs["scheduler"]?.jsonPrimitive?.contentOrNull ?: scheduler
                    denoise = inputs["denoise"]?.jsonPrimitive?.floatOrNull ?: denoise

                    val posRef = (inputs["positive"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    val negRef = (inputs["negative"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    if (posRef != null && positiveText.isBlank()) {
                        positiveText = resolveConditioningText(posRef, mutableSetOf()).orEmpty()
                    }
                    if (negRef != null && negativeText.isBlank()) {
                        negativeText = resolveConditioningText(negRef, mutableSetOf()).orEmpty()
                    }
                }
                "RandomNoise" -> {
                    seed = inputs["noise_seed"]?.jsonPrimitive?.longOrNull ?: seed
                }
                "BasicScheduler" -> {
                    steps = inputs["steps"]?.jsonPrimitive?.intOrNull ?: steps
                    scheduler = inputs["scheduler"]?.jsonPrimitive?.contentOrNull ?: scheduler
                    denoise = inputs["denoise"]?.jsonPrimitive?.floatOrNull ?: denoise
                }
                "KSamplerSelect" -> {
                    sampler = inputs["sampler_name"]?.jsonPrimitive?.contentOrNull ?: sampler
                }
                "CFGGuider" -> {
                    cfg = inputs["cfg"]?.jsonPrimitive?.floatOrNull ?: cfg
                    val posRef = (inputs["positive"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    val negRef = (inputs["negative"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    if (posRef != null && positiveText.isBlank()) {
                        positiveText = resolveConditioningText(posRef, mutableSetOf()).orEmpty()
                    }
                    if (negRef != null && negativeText.isBlank()) {
                        negativeText = resolveConditioningText(negRef, mutableSetOf()).orEmpty()
                    }
                }
                "BasicGuider" -> {
                    val condRef = (inputs["conditioning"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
                    if (condRef != null && positiveText.isBlank()) {
                        positiveText = resolveConditioningText(condRef, mutableSetOf()).orEmpty()
                    }
                }
                "FluxGuidance" -> {
                    fluxGuidance = inputs["guidance"]?.jsonPrimitive?.floatOrNull ?: fluxGuidance
                }
                "CheckpointLoaderSimple" -> {
                    if (modelFilename.isBlank()) {
                        modelFilename = inputs["ckpt_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    }
                }
                "UNETLoader", "UnetLoaderGGUF", "DiffusionModelLoader" -> {
                    if (modelFilename.isBlank()) {
                        modelFilename = inputs["unet_name"]?.jsonPrimitive?.contentOrNull
                            ?: inputs["model_name"]?.jsonPrimitive?.contentOrNull
                            ?: ""
                    }
                }
                "EmptyLatentImage", "EmptySD3LatentImage", "EmptyFlux2LatentImage" -> {
                    width = inputs["width"]?.jsonPrimitive?.intOrNull ?: width
                    height = inputs["height"]?.jsonPrimitive?.intOrNull ?: height
                }
            }
        }

        val effectiveCfg = if (fluxGuidance != null && cfg <= 1.01f) fluxGuidance else cfg

        val meta = GenerationMetadata(
            prompt = positiveText.trim(),
            negativePrompt = negativeText.trim(),
            modelFilename = modelFilename,
            strength = denoise,
            seed = seed,
            steps = steps,
            cfgScale = effectiveCfg,
            sampler = sampler,
            scheduler = scheduler,
            width = width,
            height = height
        )
        return meta.takeIf { it.hasContent }
    }

    private fun writeTextChunk(out: ByteArrayOutputStream, key: String, value: String) {
        val keyBytes = key.toByteArray(Charsets.ISO_8859_1)
        val valBytes = value.toByteArray(Charsets.UTF_8)
        val chunkType = "tEXt".toByteArray(Charsets.US_ASCII)
        val dataLen = keyBytes.size + 1 + valBytes.size

        val data = ByteArray(dataLen)
        System.arraycopy(keyBytes, 0, data, 0, keyBytes.size)
        data[keyBytes.size] = 0
        System.arraycopy(valBytes, 0, data, keyBytes.size + 1, valBytes.size)

        val crc = CRC32().apply {
            update(chunkType)
            update(data)
        }.value

        out.write(ByteBuffer.allocate(4).putInt(dataLen).array())
        out.write(chunkType)
        out.write(data)
        out.write(ByteBuffer.allocate(4).putInt(crc.toInt()).array())
    }

    private fun indexOfByte(data: ByteArray, target: Byte, start: Int): Int {
        for (i in start until data.size) {
            if (data[i] == target) return i
        }
        return -1
    }
}
