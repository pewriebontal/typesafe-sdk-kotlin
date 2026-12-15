package net.bontal.typesafesdk.internal

import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.bontal.typesafesdk.RequestCompression
import net.bontal.typesafesdk.TypeSafeConfig

private const val COMPRESSION_THRESHOLD = 1024L

internal class RequestEncodingException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

internal class EncodedBody(val content: OutgoingContent, val preview: String, val encoding: String? = null)

internal suspend fun TypeSafeConfig.encodeRequest(body: OutgoingContent, preview: String): EncodedBody {
    val plain = EncodedBody(body, preview)
    val length = checkNotNull(body.contentLength)
    requireRequestSize(length, maxRequestBytes, "Uncompressed request")
    if (length < COMPRESSION_THRESHOLD || compression == RequestCompression.NONE) return plain
    if (compression == RequestCompression.AUTO && !usesTypeSafeEndpoint) return plain

    if (compression != RequestCompression.GZIP && !zstdAvailable()) {
        require(compression == RequestCompression.AUTO) { "Zstandard is unavailable on this platform" }
        return plain
    }

    val compressed = withContext(Dispatchers.Default) {
        val bytes = when (body) {
            is OutgoingContent.ByteArrayContent -> body.bytes()
            is OutgoingContent.WriteChannelContent -> body.collectBytes()
            else -> return@withContext null
        }
        compressRequest(bytes, compression)
    } ?: return plain
    requireRequestSize(compressed.size.toLong(), maxRequestBytes, "Compressed request")
    val encoding = if (compression == RequestCompression.GZIP) "gzip" else "zstd"
    return EncodedBody(ByteArrayContent(compressed, body.contentType, body.status), preview, encoding)
}

private suspend fun OutgoingContent.WriteChannelContent.collectBytes(): ByteArray = coroutineScope {
    val channel = ByteChannel()
    launch {
        try {
            writeTo(channel)
        } finally {
            channel.flushAndClose()
        }
    }
    channel.toByteArray()
}

internal expect fun zstdAvailable(): Boolean

internal expect fun compressRequest(bytes: ByteArray, mode: RequestCompression): ByteArray?
