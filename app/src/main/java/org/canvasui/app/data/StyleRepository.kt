package org.canvasui.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.ModelCatalog
import org.canvasui.app.core.model.ModelCatalogEntry
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.SamplerPreset
import org.canvasui.app.core.model.ServerDiagnostics
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadiness
import org.canvasui.app.core.model.StyleReadinessStatus
import org.canvasui.app.core.model.ConnectionStatus
import java.io.File
import java.util.UUID

/**
 * Pure parsing/readiness helper kept Android-free for fast JVM unit testing.
 */
object StyleCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        prettyPrint = true
        isLenient = true
    }

    fun decodeStyle(rawJson: String, id: String, fileName: String, isBuiltIn: Boolean): StylePreset {
        val parsed = json.decodeFromString<StylePreset>(rawJson)
        return parsed.copy(id = id, fileName = fileName, isBuiltIn = isBuiltIn)
    }

    fun encodeStyle(style: StylePreset): String = json.encodeToString(style)

    fun decodeSamplers(rawJson: String): Map<String, SamplerPreset> =
        json.decodeFromString(rawJson)

    fun decodeModelCatalog(rawJson: String): List<ModelCatalogEntry> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return emptyList()
        val entries = mutableListOf<ModelCatalogEntry>()
        for ((_, value) in root) {
            if (value is JsonArray) {
                for (item in value) {
                    runCatching {
                        json.decodeFromJsonElement(ModelCatalogEntry.serializer(), item)
                    }.getOrNull()?.let { entries.add(it) }
                }
            }
        }
        return entries
    }

    fun evaluateReadiness(
        style: StylePreset,
        diagnostics: ServerDiagnostics,
        catalog: List<ModelCatalogEntry>
    ): StyleReadiness {
        if (diagnostics.status != ConnectionStatus.CONNECTED) {
            return StyleReadiness(
                status = StyleReadinessStatus.DISCONNECTED,
                resolvedArch = style.resolvedArchitecture()
            )
        }
        return evaluateReadinessForModels(style, diagnostics.models, catalog)
    }

    fun evaluateReadinessForModels(
        style: StylePreset,
        models: ServerModels,
        catalog: List<ModelCatalogEntry>
    ): StyleReadiness {
        if (style.isCustomWorkflow) {
            val inspection = org.canvasui.app.backend.CustomWorkflowEngine.inspect(style.customWorkflowJson.orEmpty())
            if (!inspection.isValid) {
                return StyleReadiness(
                    status = StyleReadinessStatus.MISSING_CHECKPOINT,
                    resolvedArch = style.resolvedArchitecture()
                )
            }
            val missingNodes = inspection.classTypes.filter {
                models.availableNodeClasses.isNotEmpty() && it !in models.availableNodeClasses
            }
            return if (missingNodes.isEmpty()) {
                StyleReadiness(
                    status = StyleReadinessStatus.READY,
                    resolvedArch = style.resolvedArchitecture()
                )
            } else {
                StyleReadiness(
                    status = StyleReadinessStatus.MISSING_SUPPORT_MODELS,
                    resolvedArch = style.resolvedArchitecture()
                )
            }
        }

        val matched = models.findMatchingBaseModel(style.checkpoints)
        if (matched == null) {
            val arch = style.resolvedArchitecture()
            val saveFolder = if (arch.usesSd3Latent && arch != DiffusionArch.SD3) "diffusion_models" else "checkpoints"
            val fileCandidates = style.checkpoints.filter { it.endsWith(".safetensors") || it.endsWith(".gguf") }
            val resolvedSpec = fileCandidates
                .mapNotNull { ModelCatalog.findDownloadSpec(it, catalog, saveFolder) }
                .firstOrNull { !it.isEstimated }
                ?: (fileCandidates.firstOrNull() ?: style.checkpoints.firstOrNull().orEmpty())
                    .takeIf { it.isNotBlank() }
                    ?.let { ModelCatalog.findDownloadSpec(it, catalog, saveFolder) }
            val missing = listOfNotNull(resolvedSpec)
            return StyleReadiness(
                status = StyleReadinessStatus.MISSING_CHECKPOINT,
                resolvedArch = arch,
                missingFiles = missing
            )
        }

        val arch = style.resolvedArchitecture(matched.filename)
        val missingSupport = mutableListOf<ModelDownloadSpec>()

        if (matched.isDiffusionOnly) {
            val hasClip = if (arch.requiresDualClip) {
                val hasL = models.textEncoders.any {
                    val low = it.lowercase()
                    ("clip_l" in low || "clip-l" in low) && "clip_g" !in low && "clip-g" !in low
                }
                val hasSecond = when (arch) {
                    DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT ->
                        models.textEncoders.any { "t5" in it.lowercase() }
                    else -> models.textEncoders.any {
                        val low = it.lowercase()
                        "clip_g" in low || "clip-g" in low
                    }
                }
                if (!hasL) {
                    ModelCatalog.findDownloadSpec("clip_l.safetensors", catalog, "text_encoders")
                        ?.let { missingSupport.add(it) }
                }
                if (!hasSecond) {
                    val secondName = if (arch == DiffusionArch.FLUX || arch == DiffusionArch.FLUX_KONTEXT) {
                        "t5xxl_fp8_e4m3fn.safetensors"
                    } else {
                        "clip_g.safetensors"
                    }
                    ModelCatalog.findDownloadSpec(secondName, catalog, "text_encoders")
                        ?.let { missingSupport.add(it) }
                }
                hasL && hasSecond
            } else {
                val matchedClip = org.canvasui.app.backend.ComfyWorkflowBuilder.pickBestSingleClip(arch, models.textEncoders)
                if (matchedClip == null) {
                    val expectedClip = org.canvasui.app.backend.ComfyWorkflowBuilder.expectedSingleClipFilename(arch)
                    ModelCatalog.findDownloadSpec(expectedClip, catalog, "text_encoders")
                        ?.let { missingSupport.add(it) }
                }
                matchedClip != null
            }

            if (!hasClip && missingSupport.isEmpty()) {
                val expectedClip = org.canvasui.app.backend.ComfyWorkflowBuilder.expectedSingleClipFilename(arch)
                missingSupport.add(
                    ModelDownloadSpec(
                        name = "${arch.displayName} Text Encoder",
                        filename = expectedClip,
                        type = "clip",
                        base = "other",
                        savePath = "text_encoders",
                        url = "https://huggingface.co/models?search=${arch.clipType}+text+encoder",
                        isEstimated = true
                    )
                )
            }

            val hasCustomVae = style.vae.isNotBlank() && style.vae != StylePreset.DEFAULT_VAE &&
                models.vaes.any { it.equals(style.vae, ignoreCase = true) }
            val hasVae = hasCustomVae ||
                org.canvasui.app.backend.ComfyWorkflowBuilder.pickBestVae(arch, models.vaes) != null
            if (!hasVae) {
                val vaeName = org.canvasui.app.backend.ComfyWorkflowBuilder.expectedVaeFilename(arch)
                ModelCatalog.findDownloadSpec(vaeName, catalog, "vae")?.let { missingSupport.add(it) }
            }
        }

        return if (missingSupport.isNotEmpty()) {
            StyleReadiness(
                status = StyleReadinessStatus.MISSING_SUPPORT_MODELS,
                matchedModel = matched,
                resolvedArch = arch,
                missingFiles = missingSupport
            )
        } else {
            StyleReadiness(
                status = StyleReadinessStatus.READY,
                matchedModel = matched,
                resolvedArch = arch
            )
        }
    }
}

class StyleRepository(private val context: Context) {

    private val userStylesDir: File
        get() = File(context.filesDir, "styles").apply { mkdirs() }

    private val _styles = MutableStateFlow<List<StylePreset>>(emptyList())
    val styles: StateFlow<List<StylePreset>> = _styles.asStateFlow()

    private val _samplers = MutableStateFlow<Map<String, SamplerPreset>>(emptyMap())
    val samplers: StateFlow<Map<String, SamplerPreset>> = _samplers.asStateFlow()

    private val _modelCatalog = MutableStateFlow<List<ModelCatalogEntry>>(emptyList())
    val modelCatalog: StateFlow<List<ModelCatalogEntry>> = _modelCatalog.asStateFlow()

    suspend fun loadAll() = withContext(Dispatchers.IO) {
        // 1. Samplers
        runCatching {
            val raw = context.assets.open("krita_presets/samplers.json").bufferedReader().use { it.readText() }
            _samplers.value = StyleCodec.decodeSamplers(raw)
        }

        // 2. Model catalog
        runCatching {
            val raw = context.assets.open("krita_presets/models.json").bufferedReader().use { it.readText() }
            _modelCatalog.value = StyleCodec.decodeModelCatalog(raw)
        }

        // 3. Built-in styles
        val builtIn = mutableListOf<StylePreset>()
        val assetFiles = runCatching {
            context.assets.list("krita_styles")?.filter { it.endsWith(".json") }?.sorted().orEmpty()
        }.getOrDefault(emptyList())

        for (fileName in assetFiles) {
            runCatching {
                val raw = context.assets.open("krita_styles/$fileName").bufferedReader().use { it.readText() }
                StyleCodec.decodeStyle(
                    rawJson = raw,
                    id = "builtin:${fileName.removeSuffix(".json")}",
                    fileName = fileName,
                    isBuiltIn = true
                )
            }.getOrNull()?.let { builtIn.add(it) }
        }

        // 4. User styles (created/edited/imported)
        val userStyles = userStylesDir.listFiles { f -> f.extension == "json" }
            ?.sortedBy { it.name }
            ?.mapNotNull { file ->
                runCatching {
                    StyleCodec.decodeStyle(
                        rawJson = file.readText(),
                        id = "user:${file.nameWithoutExtension}",
                        fileName = file.name,
                        isBuiltIn = false
                    )
                }.getOrNull()
            }.orEmpty()

        _styles.value = userStyles + builtIn
    }

    suspend fun saveUserStyle(style: StylePreset): StylePreset = withContext(Dispatchers.IO) {
        val fileSlug = if (!style.isBuiltIn && style.fileName.isNotBlank()) {
            style.fileName
        } else {
            val safe = style.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "style" }
            "${safe}-${UUID.randomUUID().toString().take(6)}.json"
        }
        val file = File(userStylesDir, fileSlug)
        val toSave = style.copy(
            id = "user:${file.nameWithoutExtension}",
            fileName = file.name,
            isBuiltIn = false
        )
        file.writeText(StyleCodec.encodeStyle(toSave))
        loadAll()
        toSave
    }

    suspend fun deleteUserStyle(style: StylePreset) = withContext(Dispatchers.IO) {
        if (style.isBuiltIn) return@withContext
        val file = File(userStylesDir, style.fileName)
        if (file.exists()) file.delete()
        loadAll()
    }

    suspend fun importStyleJson(rawJson: String, suggestedName: String? = null): StylePreset =
        withContext(Dispatchers.IO) {
            val decoded = StyleCodec.decodeStyle(
                rawJson = rawJson,
                id = "",
                fileName = "",
                isBuiltIn = false
            )
            val withName = if (decoded.name.isBlank() && !suggestedName.isNullOrBlank()) {
                decoded.copy(name = suggestedName.removeSuffix(".json"))
            } else decoded
            saveUserStyle(withName)
        }

    fun exportStyleJson(style: StylePreset): String = StyleCodec.encodeStyle(style)

    fun resolveSampler(samplerName: String): SamplerPreset {
        val all = _samplers.value
        return all[samplerName]
            ?: all["Default - DPM++ 2M"]
            ?: SamplerPreset()
    }

    fun evaluateReadiness(style: StylePreset, diagnostics: ServerDiagnostics): StyleReadiness =
        StyleCodec.evaluateReadiness(style, diagnostics, _modelCatalog.value)
}
