package io.github.mangi.eta.data.repository.catalog

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.isUserSelectable
import java.util.Locale

/** 生图目录与对话目录分开投影；图片输入能力不代表模型可以生成图片。 */
internal object ImageGenModelCatalog {
    /** Stay within one image family; compare numeric versions, not lexicographic model IDs. */
    fun pickLatest(models: List<Model>): Model? {
        val available = prepare(models).sortedBy { it.sortOrder }
        val first = available.firstOrNull { it.modelId.substringAfterLast('/').startsWith("gpt-image-", true) }
            ?: available.firstOrNull() ?: return null
        fun family(model: Model) = model.modelId.substringAfterLast('/').lowercase(Locale.ROOT).takeWhile { !it.isDigit() }
        fun version(model: Model) = Regex("[0-9]+").findAll(model.modelId.substringAfterLast('/'))
            .map { it.value.toLongOrNull() ?: 0 }.toList()
        return available.filter { family(it) == family(first) }.maxWithOrNull { a, b ->
            val left = version(a)
            val right = version(b)
            (0 until maxOf(left.size, right.size)).firstNotNullOfOrNull { index ->
                left.getOrElse(index) { 0L }.compareTo(right.getOrElse(index) { 0L }).takeIf { it != 0 }
            } ?: b.sortOrder.compareTo(a.sortOrder)
        }
    }

    fun prepare(models: List<Model>): List<Model> = models
        .filter { it.isEnabled && it.isUserSelectable && it.modelId.isNotBlank() && isImageCapable(it) }
        .distinctBy { it.modelId.normalizedModelId() }

    fun isImageCapable(model: Model): Boolean {
        val manualDefaultOutput = model.source == ModelSource.MANUAL &&
            model.outputModalities.size == 1 &&
            model.outputModalities.single().equals(Model.TEXT_MODALITY, ignoreCase = true)
        if (model.outputModalities.isNotEmpty() && !manualDefaultOutput) {
            return model.outputModalities.any { it.equals(Model.IMAGE_MODALITY, ignoreCase = true) }
        }
        val id = model.modelId.trim().substringAfterLast('/').lowercase(Locale.ROOT)
        return id.startsWith("gpt-image-") || id.startsWith("dall-e-") ||
            id.startsWith("flux") || id.startsWith("imagen-") ||
            id.startsWith("stable-diffusion") || id.startsWith("wanx") ||
            id.startsWith("hidream-") || id.startsWith("kolors") ||
            id.startsWith("ideogram") || id.startsWith("qwen-image") ||
            id.startsWith("doubao-seedream-") || id.startsWith("seedream-") ||
            id.startsWith("grok-imagine-image") || id.startsWith("grok-2-image") ||
            id.startsWith("gemini-") && (id.contains("-image") || id.contains("nano-banana"))
    }
}
