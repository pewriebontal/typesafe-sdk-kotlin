package net.bontal.typesafesdk.internal

import net.bontal.typesafesdk.TypeSafeConfig

private const val TYPESAFE_REQUEST_BYTES = 32L * 1024 * 1024
private const val TYPESAFE_IMAGE_BYTES = 16L * 1024 * 1024

internal val TypeSafeConfig.maxRequestBytes: Long? get() = if (usesTypeSafeEndpoint) TYPESAFE_REQUEST_BYTES else null

internal fun requireRequestSize(bytes: Long, maxBytes: Long?, kind: String) {
    require(maxBytes == null || bytes <= maxBytes) { "$kind exceeds 32 MiB" }
}

internal fun requireImageSize(bytes: Long, maxBytes: Long?) {
    require(maxBytes == null || bytes <= TYPESAFE_IMAGE_BYTES) { "Image size exceeds 16 MiB" }
}
