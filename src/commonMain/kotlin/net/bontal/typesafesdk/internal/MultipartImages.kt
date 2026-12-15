package net.bontal.typesafesdk.internal

import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.Image
import net.bontal.typesafesdk.ImageFormat
import net.bontal.typesafesdk.ImageTransport
import kotlin.io.encoding.Base64

internal fun JsonObject.toRequestBody(transport: ImageTransport, maxBytes: Long?): OutgoingContent {
    val assets = this["assets"] as? JsonObject
    if (transport != ImageTransport.MULTIPART || assets.isNullOrEmpty()) {
        if (maxBytes != null) {
            val encoded = assets?.values.orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("data_base64") as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            }
            for (data in encoded) requireImageSize(decodedBase64Size(data), maxBytes)
            requireRequestSize(encoded.sumOf { it.length.toLong() }, maxBytes, "JSON request")
        }
        val json = TextContent(toString(), ContentType.Application.Json)
        requireRequestSize(json.contentLength, maxBytes, "JSON request")
        return json
    }

    return multipartBody(assets.keys, maxBytes) { reference ->
        val element = assets.getValue(reference)
        require(element is JsonObject) { "Expected an image asset" }
        element.imagePart()
    }
}

internal fun JsonObject.multipartImages(images: Map<String, Image>, maxBytes: Long?): OutgoingContent =
    multipartBody(images.keys, maxBytes) { reference ->
        val image = images.getValue(reference)
        ImagePart(if (image.format == ImageFormat.PNG) "png" else "jpeg", image.toByteArray())
    }

private fun decodedBase64Size(data: String): Long = data.count { !it.isWhitespace() && it != '=' } * 3L / 4

internal class ImagePart(val format: String, val bytes: ByteArray)

internal fun JsonObject.multipartBody(
    references: Set<String>,
    maxBytes: Long?,
    file: (String) -> ImagePart,
): OutgoingContent {
    val images = mutableListOf<ImagePart>()
    var total = 0L
    val parts = buildJsonObject {
        for (reference in references) {
            val image = file(reference)
            require(image.bytes.isNotEmpty()) { "Image must not be empty" }
            requireImageSize(image.bytes.size.toLong(), maxBytes)
            total += image.bytes.size
            requireRequestSize(total, maxBytes, "Multipart request")
            put(reference, buildJsonObject {
                put("type", "image")
                put("part", "image-${images.size}")
            })
            images.add(image)
        }
    }
    val request = JsonObject(this + ("assets" to parts)).toString()
    val payload = MultiPartFormDataContent(formData {
        append("request", request, headersOf(HttpHeaders.ContentType, "application/json"))
        for ((index, image) in images.withIndex()) {
            val name = "image-$index"
            append(name, image.bytes, Headers.build {
                append(HttpHeaders.ContentType, "image/${image.format}")
                append(HttpHeaders.ContentDisposition, "filename=\"$name.${image.format}\"")
            })
        }
    })
    requireRequestSize(checkNotNull(payload.contentLength), maxBytes, "Multipart request")
    return payload
}

private fun JsonObject.imagePart(): ImagePart {
    fun string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    require("type" !in this || string("type") == "image") { "Only image assets can be uploaded as files" }
    require("part" !in this) { "Multipart upload generates its own part names" }
    val format = when (string("format")) {
        "jpg", "jpeg" -> "jpeg"
        "png" -> "png"
        else -> throw IllegalArgumentException("Expected png, jpg, or jpeg for a multipart image")
    }
    val raw = requireNotNull(string("data_base64")) { "Expected data_base64 for a multipart image" }
    val encoded = if (raw.any(Char::isWhitespace)) raw.filterNot(Char::isWhitespace) else raw
    val bytes = try {
        Base64.decode(encoded)
    } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid base64 image data")
    }
    return ImagePart(format, bytes)
}
