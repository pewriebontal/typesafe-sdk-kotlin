package net.bontal.typesafesdk

import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.io.encoding.Base64
import kotlin.jvm.JvmStatic
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

public enum class ImageFormat {
    PNG,
    JPEG,
}

public class ImageReference(public val value: String) {
    internal val byteCount: Int = value.encodeToByteArray().size

    init {
        require(value.isNotBlank()) { "Image references must not be blank" }
        require(byteCount <= 1024) { "Image reference exceeds 1,024 UTF-8 bytes" }
    }

    override fun equals(other: Any?): Boolean = other is ImageReference && value == other.value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = value
}

public class Image private constructor(public val format: ImageFormat, private val bytes: ByteArray) {
    public val size: Int get() = bytes.size

    @OptIn(ExperimentalUuidApi::class)
    internal val reference: ImageReference by lazy { ImageReference(Uuid.random().toString()) }

    public fun toByteArray(): ByteArray = bytes.copyOf()

    internal fun toBase64(): String = Base64.encode(bytes)

    override fun equals(other: Any?): Boolean = this === other || (other is Image && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "Image(format=$format, size=$size)"

    public companion object {
        private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        private val jpeg = byteArrayOf(-1, -40, -1)

        @JvmStatic
        public fun fromBytes(bytes: ByteArray): Image = Image(formatOf(bytes), bytes.copyOf())

        private fun formatOf(bytes: ByteArray): ImageFormat {
            return when {
                bytes.matches(png) -> ImageFormat.PNG
                bytes.matches(jpeg) -> ImageFormat.JPEG
                else -> throw IllegalArgumentException("Expected a PNG or JPEG image")
            }
        }

        @JvmStatic
        public fun fromBase64(value: String): Image {
            val encoded = if (value.any(Char::isWhitespace)) value.filterNot(Char::isWhitespace) else value
            val bytes = try {
                Base64.decode(encoded)
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("Expected base64 image data without a data URL prefix")
            }
            return Image(formatOf(bytes), bytes)
        }

        @JvmStatic
        @Throws(IOException::class)
        public fun fromFile(path: String): Image = SystemFileSystem.source(Path(path)).buffered().use { source ->
            val bytes = source.readByteArray()
            Image(formatOf(bytes), bytes)
        }

        private fun ByteArray.matches(signature: ByteArray): Boolean =
            size > signature.size && signature.indices.all { this[it] == signature[it] }
    }
}
