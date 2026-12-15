package net.bontal.typesafesdk.internal

import com.github.luben.zstd.Zstd
import net.bontal.typesafesdk.RequestCompression
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

private val zstdLoaded: Boolean by lazy {
    try {
        Zstd.defaultCompressionLevel()
        true
    } catch (_: LinkageError) {
        false
    }
}

internal actual fun zstdAvailable(): Boolean = zstdLoaded

internal actual fun compressRequest(bytes: ByteArray, mode: RequestCompression): ByteArray? = when (mode) {
    RequestCompression.NONE -> null
    RequestCompression.GZIP -> ByteArrayOutputStream().use { output ->
        GZIPOutputStream(output).use { it.write(bytes) }
        output.toByteArray()
    }
    RequestCompression.AUTO, RequestCompression.ZSTD -> try {
        Zstd.compress(bytes, 3)
    } catch (error: LinkageError) {
        if (mode == RequestCompression.ZSTD) {
            throw RequestEncodingException("Zstandard is unavailable on this platform", error)
        }
        null
    }
}
