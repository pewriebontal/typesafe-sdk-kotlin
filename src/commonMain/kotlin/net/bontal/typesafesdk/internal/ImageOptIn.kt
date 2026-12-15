package net.bontal.typesafesdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpSendPipeline
import io.ktor.util.AttributeKey
import net.bontal.typesafesdk.RequestOptions

private const val IMAGES_HEADER = "TypeSafe-Danger-Zone-Images"
private val IMAGE_REQUEST = AttributeKey<Unit>("TypeSafe image request")

internal class ImageOptInException : IllegalArgumentException(
    "Images and Box questions require the $IMAGES_HEADER: true header",
)

internal fun HttpRequestBuilder.applyImageOptions(options: RequestOptions) {
    attributes.put(IMAGE_REQUEST, Unit)
    if (options.headers.keys.any { it.equals(IMAGES_HEADER, ignoreCase = true) }) return
    when (options.images) {
        true -> headers[IMAGES_HEADER] = "true"
        false -> throw ImageOptInException()
        null -> Unit
    }
}

internal fun HttpClient.installImageOptIn() {
    sendPipeline.intercept(HttpSendPipeline.Before) {
        if (context.attributes.contains(IMAGE_REQUEST) && context.headers[IMAGES_HEADER] != "true") {
            throw ImageOptInException()
        }
    }
}
