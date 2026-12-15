package net.bontal.typesafesdk

import net.bontal.typesafesdk.internal.requireValidHeaders
import net.bontal.typesafesdk.internal.requireValidTimeout
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSynthetic
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

public enum class ImageTransport {
    AUTO,
    JSON,
    MULTIPART,
}

public class RequestOptions private constructor(
    public val timeout: Duration?,
    public val retry: RetryStrategy?,
    headers: Map<String, String>,
    public val longContext: Boolean?,
    public val images: Boolean?,
    public val imageTransport: ImageTransport,
) {
    init {
        timeout?.let(::requireValidTimeout)
        requireValidHeaders(headers)
    }

    public val headers: Map<String, String> = buildMap { putAll(headers) }

    public val timeoutMillis: Long? get() = timeout?.inWholeMilliseconds

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RequestOptions) return false
        return timeout == other.timeout && retry == other.retry && headers == other.headers &&
            longContext == other.longContext &&
            images == other.images &&
            imageTransport == other.imageTransport
    }

    override fun hashCode(): Int {
        var result = timeout?.hashCode() ?: 0
        result = 31 * result + (retry?.hashCode() ?: 0)
        result = 31 * result + headers.hashCode()
        result = 31 * result + longContext.hashCode()
        result = 31 * result + images.hashCode()
        result = 31 * result + imageTransport.hashCode()
        return result
    }

    override fun toString(): String =
        "RequestOptions(timeout=$timeout, retry=$retry, headers=${headers.keys}, " +
        "longContext=$longContext, images=$images, imageTransport=$imageTransport)"

    public fun toBuilder(): Builder = Builder()
        .timeout(timeout)
        .retry(retry)
        .headers(headers)
        .apply { this@RequestOptions.longContext?.let { longContext(it) } }
        .apply { this@RequestOptions.images?.let { images(it) } }
        .imageTransport(imageTransport)

    public class Builder internal constructor() {
        private var timeout: Duration? = null
        private var retry: RetryStrategy? = null
        private val headers = LinkedHashMap<String, String>()
        private var longContext: Boolean? = null
        private var images: Boolean? = null
        private var imageTransport: ImageTransport = ImageTransport.AUTO

        public fun longContext(enabled: Boolean): Builder = apply { longContext = enabled }

        public fun images(enabled: Boolean): Builder = apply { images = enabled }

        public fun imageTransport(transport: ImageTransport): Builder = apply { imageTransport = transport }

        public fun timeout(timeout: Duration?): Builder = apply { this.timeout = timeout }

        public fun timeoutMillis(timeoutMillis: Long): Builder = timeout(timeoutMillis.milliseconds)

        public fun retry(retry: RetryStrategy?): Builder = apply { this.retry = retry }

        public fun headers(headers: Map<String, String>): Builder = apply {
            this.headers.clear()
            this.headers.putAll(headers)
        }

        public fun putHeader(name: String, value: String): Builder = apply { headers[name] = value }

        public fun build(): RequestOptions =
            RequestOptions(timeout, retry, headers, longContext, images, imageTransport)
    }

    public companion object {
        @JvmField
        public val NONE: RequestOptions = Builder().build()

        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

@JvmSynthetic
public fun RequestOptions(configure: RequestOptions.Builder.() -> Unit): RequestOptions =
    RequestOptions.builder().apply(configure).build()
