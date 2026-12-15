package net.bontal.typesafesdk.internal

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import net.bontal.typesafesdk.TypeSafeConfig

private val TYPESAFE_HOST = Url(TypeSafeConfig.DEFAULT_BASE_URL).host

internal val TypeSafeConfig.usesTypeSafeEndpoint: Boolean get() = isTypeSafeEndpoint(baseUrl)

internal fun isTypeSafeEndpoint(baseUrl: String): Boolean {
    val url = Url(baseUrl)
    return url.protocol == URLProtocol.HTTPS &&
        url.port == URLProtocol.HTTPS.defaultPort &&
        url.host.trimEnd('.').equals(TYPESAFE_HOST, ignoreCase = true) &&
        url.encodedPath.trim('/').isEmpty()
}
