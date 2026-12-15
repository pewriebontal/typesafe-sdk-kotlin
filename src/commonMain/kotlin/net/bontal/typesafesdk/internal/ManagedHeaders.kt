package net.bontal.typesafesdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpSendPipeline
import io.ktor.http.HeadersBuilder
import io.ktor.util.AttributeKey

private val MANAGED_HEADERS = AttributeKey<Map<String, String?>>("TypeSafe managed headers")

internal fun HttpRequestBuilder.manageHeaders(values: Map<String, String?>) {
    attributes.put(MANAGED_HEADERS, values)
    headers.replaceAll(values)
}

internal fun HttpClient.installManagedHeaders() {
    sendPipeline.intercept(HttpSendPipeline.Before) {
        context.attributes.getOrNull(MANAGED_HEADERS)?.let { context.headers.replaceAll(it) }
    }
}

private fun HeadersBuilder.replaceAll(values: Map<String, String?>) {
    for ((name, value) in values) {
        remove(name)
        if (value != null) set(name, value)
    }
}
