package net.bontal.typesafesdk.internal

import net.bontal.typesafesdk.LogLevel
import net.bontal.typesafesdk.TypeSafeConfig

internal class Log(val config: TypeSafeConfig) {

    fun isEnabled(level: LogLevel): Boolean =
        level != LogLevel.OFF && config.logLevel != LogLevel.OFF && level >= config.logLevel

    inline fun debug(message: () -> String) = log(LogLevel.DEBUG, message)

    inline fun info(message: () -> String) = log(LogLevel.INFO, message)

    inline fun warn(message: () -> String) = log(LogLevel.WARN, message)

    inline fun log(level: LogLevel, message: () -> String) {
        if (isEnabled(level)) config.logger.log(level, message())
    }
}

internal fun logBody(body: String): String =
    if ("\"data_base64\"" in body) "<image payload omitted>" else logPreview(body)

private const val MAX_LOGGED_BODY = 4096

internal fun logPreview(body: String): String =
    if (body.length <= MAX_LOGGED_BODY) body else "${body.take(MAX_LOGGED_BODY)}… (${body.length} characters)"

internal fun redactHeaders(headers: Iterable<Map.Entry<String, List<String>>>): String =
    headers.joinToString(prefix = "{", postfix = "}") { (name, values) ->
        "$name: ${if (isSecretHeader(name)) "<redacted>" else values.joinToString()}"
    }

private fun isSecretHeader(name: String): Boolean {
    val normalized = name.lowercase().replace('_', '-')
    return SECRET_HEADER_MARKERS.any { it in normalized }
}

private val SECRET_HEADER_MARKERS =
    listOf("auth", "cookie", "api-key", "apikey", "token", "secret", "password", "session")
