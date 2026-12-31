package org.canvasui.app

import kotlinx.serialization.json.Json
import org.canvasui.app.canvas.ImageMetadataCodec
import org.canvasui.app.canvas.ProjectMeta
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GenerationMetadata
import org.canvasui.app.core.model.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

class ImageMetadataCodecTest {

    private fun buildMinimalPng(): ByteArray {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val out = ByteArrayOutputStream()
        out.write(signature)

        fun writeChunk(type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply {
                update(typeBytes)
                update(data)
            }.value
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(typeBytes)
            out.write(data)
            out.write(ByteBuffer.allocate(4).putInt(crc.toInt()).array())
        }

        val ihdr = ByteBuffer.allocate(13)
            .putInt(1) // width
            .putInt(1) // height
            .put(8)    // bit depth
            .put(2)    // color type RGB
            .put(0)    // compression
            .put(0)    // filter
            .put(0)    // interlace
            .array()
        writeChunk("IHDR", ihdr)
        writeChunk("IDAT", byteArrayOf(0x78, 0x9C.toByte(), 0x63, 0x60, 0x60, 0x60, 0x00, 0x00, 0x00, 0x04, 0x00, 0x01))
        writeChunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun countTextChunks(png: ByteArray, targetKey: String): Int {
        val buf = ByteBuffer.wrap(png)
        buf.position(8)
        var count = 0
        while (buf.remaining() >= 12) {
            val len = buf.int
            val type = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val data = ByteArray(len).also { buf.get(it) }
            val storedCrc = buf.int
            val expectedCrc = CRC32().apply {
                update(type.toByteArray(Charsets.US_ASCII))
                update(data)
            }.value.toInt()
            assertEquals("CRC mismatch for chunk $type", expectedCrc, storedCrc)
            if (type == "tEXt") {
                val nul = data.indexOf(0.toByte())
                if (nul > 0 && String(data, 0, nul, Charsets.ISO_8859_1) == targetKey) {
                    count++
                }
            }
        }
        return count
    }

    @Test
    fun pngEmbedAndExtractRoundTripsAndPreservesValidCrc() {
        val sample = GenerationMetadata(
            prompt = "a sunlit portrait photograph, natural skin texture",
            negativePrompt = "anime, cartoon, blurry",
            styleId = "builtin:cinematic-photo-xl",
            styleName = "Cinematic Photo XL",
            modelFilename = "juggernautXL_v9.safetensors",
            architecture = "sdxl",
            workMode = WorkMode.REFINE.name,
            editSubMode = EditSubMode.INPAINT_FILL.name,
            strength = 0.72f,
            seed = 123456789L,
            steps = 25,
            cfgScale = 6.5f,
            sampler = "dpmpp_2m",
            scheduler = "karras",
            width = 1024,
            height = 1024,
            batchSize = 2
        )

        val png = buildMinimalPng()
        val embedded = ImageMetadataCodec.embedIntoPng(png, sample)
        assertEquals(1, countTextChunks(embedded, ImageMetadataCodec.PNG_KEY_CANVASUI))
        assertEquals(1, countTextChunks(embedded, ImageMetadataCodec.PNG_KEY_PARAMETERS))

        val extracted = ImageMetadataCodec.extractFromPng(embedded)
        assertNotNull(extracted)
        assertEquals(sample.prompt, extracted!!.prompt)
        assertEquals(sample.negativePrompt, extracted.negativePrompt)
        assertEquals(sample.styleName, extracted.styleName)
        assertEquals(sample.modelFilename, extracted.modelFilename)
        assertEquals(sample.seed, extracted.seed)
        assertEquals(sample.strength, extracted.strength, 0.001f)
        assertEquals(sample.steps, extracted.steps)
        assertEquals(sample.width, extracted.width)
        assertEquals(sample.height, extracted.height)

        // Re-embedding replaces previous chunks without duplicating
        val reEmbedded = ImageMetadataCodec.embedIntoPng(embedded, sample.copy(seed = 999L))
        assertEquals(1, countTextChunks(reEmbedded, ImageMetadataCodec.PNG_KEY_CANVASUI))
        assertEquals(1, countTextChunks(reEmbedded, ImageMetadataCodec.PNG_KEY_PARAMETERS))
        assertEquals(999L, ImageMetadataCodec.extractFromPng(reEmbedded)!!.seed)
    }

    @Test
    fun parseA1111ParametersExtractsAllCommonFields() {
        val raw = """
            dramatic mountain sunset, oil painting
            Negative prompt: watermark, lowres
            Steps: 28, Sampler: dpmpp_2m karras, CFG scale: 7.5, Seed: 424242, Size: 1152x896, Model: juggernautXL.safetensors, Denoising strength: 0.65
        """.trimIndent()
        val meta = ImageMetadataCodec.parseA1111Parameters(raw)
        assertNotNull(meta)
        assertEquals("dramatic mountain sunset, oil painting", meta!!.prompt)
        assertEquals("watermark, lowres", meta.negativePrompt)
        assertEquals(28, meta.steps)
        assertEquals(7.5f, meta.cfgScale, 0.01f)
        assertEquals(424242L, meta.seed)
        assertEquals(1152, meta.width)
        assertEquals(896, meta.height)
        assertEquals("juggernautXL.safetensors", meta.modelFilename)
        assertEquals(0.65f, meta.strength, 0.01f)
    }

    @Test
    fun parseComfyPromptGraphExtractsPromptSeedAndModel() {
        val comfyJson = """
            {
              "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "dreamshaper_8.safetensors"}},
              "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "cozy cabin in snow"}},
              "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "ugly, dark"}},
              "4": {"class_type": "KSampler", "inputs": {"seed": 7777, "steps": 20, "cfg": 6.0, "sampler_name": "euler", "scheduler": "normal", "denoise": 0.75, "positive": ["2", 0], "negative": ["3", 0]}},
              "5": {"class_type": "EmptyLatentImage", "inputs": {"width": 768, "height": 512}}
            }
        """.trimIndent()
        val meta = ImageMetadataCodec.parseComfyPromptGraph(comfyJson)
        assertNotNull(meta)
        assertEquals("cozy cabin in snow", meta!!.prompt)
        assertEquals("ugly, dark", meta.negativePrompt)
        assertEquals("dreamshaper_8.safetensors", meta.modelFilename)
        assertEquals(7777L, meta.seed)
        assertEquals(20, meta.steps)
        assertEquals(6.0f, meta.cfgScale, 0.01f)
        assertEquals("euler", meta.sampler)
        assertEquals("normal", meta.scheduler)
        assertEquals(0.75f, meta.strength, 0.01f)
        assertEquals(768, meta.width)
        assertEquals(512, meta.height)
    }

    @Test
    fun exifCommentEncodeDecodeRoundTrips() {
        val original = GenerationMetadata(prompt = "cyberpunk street", seed = 55L, styleName = "Flux Schnell")
        val encoded = ImageMetadataCodec.encodeForExif(original)
        assertTrue(encoded.startsWith(ImageMetadataCodec.EXIF_PREFIX))
        val decoded = ImageMetadataCodec.decodeFromExif(encoded)
        assertNotNull(decoded)
        assertEquals("cyberpunk street", decoded!!.prompt)
        assertEquals(55L, decoded.seed)
        assertEquals("Flux Schnell", decoded.styleName)
    }

    @Test
    fun legacyProjectMetaWithoutGenerationMetadataDecodesCleanly() {
        val legacyJson = """{"id":"p1","name":"Old Project","width":1024,"height":1024}"""
        val meta = Json { ignoreUnknownKeys = true }.decodeFromString<ProjectMeta>(legacyJson)
        assertEquals("p1", meta.id)
        assertEquals("Old Project", meta.name)
        assertNull(meta.generationMetadata)
    }

    private fun buildPngWithChunk(type: String, data: ByteArray): ByteArray {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val out = ByteArrayOutputStream()
        out.write(signature)

        fun writeChunk(chunkType: String, payload: ByteArray) {
            val typeBytes = chunkType.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply {
                update(typeBytes)
                update(payload)
            }.value
            out.write(ByteBuffer.allocate(4).putInt(payload.size).array())
            out.write(typeBytes)
            out.write(payload)
            out.write(ByteBuffer.allocate(4).putInt(crc.toInt()).array())
        }

        val ihdr = ByteBuffer.allocate(13)
            .putInt(1).putInt(1).put(8).put(2).put(0).put(0).put(0).array()
        writeChunk("IHDR", ihdr)
        writeChunk(type, data)
        writeChunk("IDAT", byteArrayOf(0x78, 0x9C.toByte(), 0x63, 0x60, 0x60, 0x60, 0x00, 0x00, 0x00, 0x04, 0x00, 0x01))
        writeChunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    @Test
    fun parseComfyPromptGraphResolvesFluxGuidanceAndConditioningZeroOut() {
        val comfyJson = """
            {
              "1": {"class_type": "UNETLoader", "inputs": {"unet_name": "flux-2-klein-4b-fp8.safetensors"}},
              "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "sunlit forest cabin in autumn"}},
              "3": {"class_type": "FluxGuidance", "inputs": {"conditioning": ["2", 0], "guidance": 3.5}},
              "4": {"class_type": "ConditioningZeroOut", "inputs": {"conditioning": ["3", 0]}},
              "5": {"class_type": "EmptyFlux2LatentImage", "inputs": {"width": 1024, "height": 768}},
              "6": {"class_type": "KSampler", "inputs": {"seed": 98765, "steps": 4, "cfg": 1.0, "sampler_name": "euler", "scheduler": "simple", "denoise": 1.0, "positive": ["3", 0], "negative": ["4", 0]}}
            }
        """.trimIndent()
        val meta = ImageMetadataCodec.parseComfyPromptGraph(comfyJson)
        assertNotNull(meta)
        assertEquals("sunlit forest cabin in autumn", meta!!.prompt)
        assertEquals("", meta.negativePrompt)
        assertEquals("flux-2-klein-4b-fp8.safetensors", meta.modelFilename)
        assertEquals(98765L, meta.seed)
        assertEquals(4, meta.steps)
        assertEquals(3.5f, meta.cfgScale, 0.01f)
        assertEquals("euler", meta.sampler)
        assertEquals("simple", meta.scheduler)
        assertEquals(1024, meta.width)
        assertEquals(768, meta.height)
    }

    @Test
    fun pngZtxtChunkAndExifAsciiPrefixExtractProperly() {
        val rawParams = "misty harbor at dawn\nSteps: 20, CFG scale: 6.5, Seed: 31415"
        val compressed = ByteArrayOutputStream().use { out ->
            DeflaterOutputStream(out).use { it.write(rawParams.toByteArray(Charsets.UTF_8)) }
            out.toByteArray()
        }
        val keyBytes = "parameters".toByteArray(Charsets.ISO_8859_1)
        val ztxtPayload = keyBytes + byteArrayOf(0, 0) + compressed
        val png = buildPngWithChunk("zTXt", ztxtPayload)

        val detailed = ImageMetadataCodec.extractDetailedFromPng(png)
        assertNotNull(detailed)
        assertEquals("Automatic1111", detailed!!.sourceFormat)
        assertEquals("misty harbor at dawn", detailed.metadata.prompt)
        assertEquals(31415L, detailed.metadata.seed)

        val exifAscii = "ASCII\u0000\u0000\u0000CanvasUI:{\"prompt\":\"neon alley\",\"seed\":77}"
        val exifDetailed = ImageMetadataCodec.decodeDetailedFromExif(exifAscii)
        assertNotNull(exifDetailed)
        assertEquals("CanvasUI", exifDetailed!!.sourceFormat)
        assertEquals("neon alley", exifDetailed.metadata.prompt)
        assertEquals(77L, exifDetailed.metadata.seed)
    }

    @Test
    fun extractDetailedFromPngReportsSourceFormat() {
        val sample = GenerationMetadata(prompt = "portrait", seed = 12L)
        val canvasPng = ImageMetadataCodec.embedIntoPng(buildMinimalPng(), sample)
        assertEquals("CanvasUI", ImageMetadataCodec.extractDetailedFromPng(canvasPng)?.sourceFormat)

        val comfyPayload = "prompt".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0) +
            """{"1":{"class_type":"CLIPTextEncode","inputs":{"text":"mountain lake"}},"2":{"class_type":"KSampler","inputs":{"seed":9,"positive":["1",0]}}}"""
                .toByteArray(Charsets.UTF_8)
        val comfyPng = buildPngWithChunk("tEXt", comfyPayload)
        assertEquals("ComfyUI", ImageMetadataCodec.extractDetailedFromPng(comfyPng)?.sourceFormat)
    }
}
