package net.bontal.typesafesdk

import com.github.luben.zstd.Zstd
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.bontal.typesafesdk.internal.toJson
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class CompressionInteropTest {
    @Test
    fun compressedMultipartRetriesKeepTheSameBoundaryAndBytes() = runTest {
        val jpeg = byteArrayOf(-1, -40, -1) + ByteArray(2048) { it.toByte() } + byteArrayOf(-1, -39)
        val query = SystemOneRequest {
            state(Image.fromBytes(jpeg))
            putQuestion("q", NoulQuestion { instructions("A mug?") })
        }
        for (mode in listOf(RequestCompression.AUTO, RequestCompression.GZIP)) {
            var attempts = 0
            val engine = MockEngine {
                if (++attempts == 1) respond("", HttpStatusCode.TooManyRequests)
                else respond("""{"model":"m","answers":{},"usage":{}}""")
            }
            TypeSafeClientAsync {
                apiKey("test-key")
                engine(engine)
                retry(RetryStrategy { baseDelay(1.milliseconds) })
                compression(mode)
            }.use { it.systemOne(query, RequestOptions { images(true) }) }
            val (first, second) = engine.requestHistory
            assertEquals(2, attempts)
            assertSame(first.body, second.body)
            val type = checkNotNull(first.body.contentType)
            assertTrue(type.match(ContentType.MultiPart.FormData))
            val boundary = checkNotNull(type.parameter("boundary"))
            val encoded = first.body.toByteArray()
            val body = if (mode == RequestCompression.GZIP) {
                assertEquals("gzip", first.headers[HttpHeaders.ContentEncoding])
                GZIPInputStream(encoded.inputStream()).use { it.readBytes() }
            } else {
                assertEquals("zstd", first.headers[HttpHeaders.ContentEncoding])
                Zstd.decompress(encoded, Zstd.getFrameContentSize(encoded).toInt())
            }
            val delimiter = "--$boundary"
            val parts = body.toString(Charsets.ISO_8859_1).split(delimiter)
            assertEquals(4, parts.size)
            assertTrue("data_base64" !in parts[1])
            val photo = parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n")
            assertContentEquals(jpeg, photo.toByteArray(Charsets.ISO_8859_1))
        }
    }

    @Test
    fun compressedRequestsDecompressToTheExactJson() = runTest {
        val query = SystemOneRequest {
            state("こんにちは".repeat(1000))
            putQuestion("q", NoulQuestion { instructions("A greeting?") })
        }
        val original = query.toJson("jev-latest").toString().encodeToByteArray()
        for (mode in listOf(RequestCompression.AUTO, RequestCompression.ZSTD, RequestCompression.GZIP)) {
            val engine = MockEngine {
                respond(
                    """{"model":"m","answers":{"q":{"type":"noul","noul":1}},""" +
                        """"usage":{"input_tokens":1,"output_tokens":1}}""",
                )
            }
            val config = TypeSafeConfig.builder().apiKey("test-key").engine(engine).compression(mode).build()
            assertEquals(mode, config.toBuilder().build().compression)
            TypeSafeClientAsync {
                apiKey("test-key")
                engine(engine)
                compression(mode)
            }.use { it.systemOne(query) }
            val sent = engine.requestHistory.single()
            assertTrue(checkNotNull(sent.body.contentType).match(ContentType.Application.Json))
            val bytes = sent.body.toByteArray()
            val encoding = sent.headers[HttpHeaders.ContentEncoding]
            assertEquals(if (mode == RequestCompression.GZIP) "gzip" else "zstd", encoding)
            val decompressed = if (mode == RequestCompression.GZIP) {
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            } else {
                Zstd.decompress(bytes, original.size)
            }
            assertContentEquals(original, decompressed)
        }
    }
}
