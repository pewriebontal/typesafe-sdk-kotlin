package net.bontal.typesafesdk.internal

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.Image
import net.bontal.typesafesdk.ImageFormat
import net.bontal.typesafesdk.ImageReference

internal fun Map<String, Image>.toAssets(maxBytes: Long?): JsonObject = buildJsonObject {
    for (image in values) requireImageSize(image.size.toLong(), maxBytes)
    requireRequestSize(values.sumOf { (it.size + 2L) / 3 * 4 }, maxBytes, "JSON request")
    for ((reference, image) in this@toAssets) {
        put(reference, buildJsonObject {
            put("type", "image")
            put("format", if (image.format == ImageFormat.PNG) "png" else "jpg")
            put("data_base64", image.toBase64())
        })
    }
}

internal fun validateReferenceNames(references: Set<String>) {
    var total = 0
    for (reference in references) {
        total += ImageReference(reference).byteCount
        require(total <= 65_536) { "Image references exceed 65,536 UTF-8 bytes in total" }
    }
}

internal fun unusedImageReferences(
    state: JsonElement,
    questions: JsonElement?,
    references: Set<String>,
): Set<String> {
    val unused = references.toMutableSet()
    val ordered = references.sortedByDescending { it.length }

    fun useText(text: String) {
        if (text in references) {
            unused.remove(text)
            return
        }
        var start = 0
        while (start < text.length && unused.isNotEmpty()) {
            val (offset, reference) = text.findAnyOf(ordered, start) ?: break
            unused.remove(reference)
            start = offset + reference.length
        }
    }

    fun visit(element: JsonElement?, depth: Int = 0) {
        if (unused.isEmpty()) return
        require(depth <= 64) { "Image content exceeds 64 nested levels" }
        when (element) {
            is JsonPrimitive -> if (element.isString) useText(element.content)
            is JsonArray -> element.forEach { visit(it, depth + 1) }
            is JsonObject -> element.values.forEach { visit(it, depth + 1) }
            null -> Unit
        }
    }

    visit(state)
    for (question in (questions as? JsonObject)?.values.orEmpty()) {
        if (question is JsonObject) {
            visit(question["instructions"])
            visit(question["criteria"])
        }
    }
    return unused
}
