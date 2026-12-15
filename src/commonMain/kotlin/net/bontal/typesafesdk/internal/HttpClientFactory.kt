package net.bontal.typesafesdk.internal

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpSendPipeline
import io.ktor.util.AttributeKey
import net.bontal.typesafesdk.TypeSafeConfig

internal const val LONG_CONTEXT_HEADER = "TypeSafe-Danger-Zone-Long-Context"
internal val LONG_CONTEXT = AttributeKey<Boolean>("TypeSafe long context")

internal const val REQUEST_ID_HEADER: String = "x-typesafe-request-id"

internal fun createHttpClient(config: TypeSafeConfig): HttpClient {
    val configuration: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        install(HttpTimeout)
        config.httpClientConfig?.configure(this)
    }
    val client = when (val engine = config.engine) {
        null -> HttpClient(configuration)
        else -> HttpClient(engine, configuration)
    }
    client.sendPipeline.intercept(HttpSendPipeline.Before) {
        when (context.attributes.getOrNull(LONG_CONTEXT)) {
            true -> context.headers[LONG_CONTEXT_HEADER] = "true"
            false -> context.headers.remove(LONG_CONTEXT_HEADER)
            null -> Unit
        }
    }
    client.installImageOptIn()
    return client
}
