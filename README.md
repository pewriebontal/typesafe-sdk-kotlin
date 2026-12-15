# typesafe-sdk-kotlin

[![Maven Central](https://img.shields.io/maven-central/v/net.bontal/typesafe-sdk-kotlin.svg)](https://central.sonatype.com/artifact/net.bontal/typesafe-sdk-kotlin)
[![Build](https://github.com/pewriebontal/typesafe-sdk-kotlin/actions/workflows/build.yml/badge.svg)](https://github.com/pewriebontal/typesafe-sdk-kotlin/actions/workflows/build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A Kotlin and Java client for the [TypeSafe AI](https://docs.typesafe.ai) System One API
(`POST /v1/systemone` and `GET /v1/models`). It is a Kotlin Multiplatform library with Android and
JVM targets, and it can be called from Kotlin or Java.

This is an independent SDK maintained by Bontal LLC. It is not an official TypeSafe AI product.

## Requirements

- Java 11 or newer, or Android API level 21 or newer.
- Kotlin 2.2 or newer, when the SDK is used from Kotlin.
- A Ktor client engine, version 3.3.3 or newer.

## Installation

### Gradle

```kotlin
dependencies {
    implementation("net.bontal:typesafe-sdk-kotlin:0.1.0")
    implementation("io.ktor:ktor-client-okhttp:3.3.3")
}
```

The SDK depends on `ktor-client-core` and leaves the choice of HTTP engine to the application:

| Engine | Typical use |
|---|---|
| `io.ktor:ktor-client-okhttp` | Android and JVM |
| `io.ktor:ktor-client-cio` | JVM, with no dependencies beyond Kotlin coroutines |
| `io.ktor:ktor-client-apache5` | JVM applications that already use Apache HttpClient 5 |
| Any other `HttpClientEngine` | Pass it to `engine(...)` |

Gradle selects the Android or JVM variant of the SDK automatically.

### Maven

Maven does not read Gradle module metadata, so Maven projects depend on the JVM artifact and on
the `-jvm` variant of the Ktor engine:

```xml
<dependency>
  <groupId>net.bontal</groupId>
  <artifactId>typesafe-sdk-kotlin-jvm</artifactId>
  <version>0.1.0</version>
</dependency>
<dependency>
  <groupId>io.ktor</groupId>
  <artifactId>ktor-client-okhttp-jvm</artifactId>
  <version>3.3.3</version>
</dependency>
```

## Usage

### Kotlin

```kotlin
val client = TypeSafeClientAsync { apiKey(System.getenv("TYPESAFE_API_KEY")) }

val result = client.systemOne(
    SystemOneRequest {
        state("I was charged twice. Please help.")
        putQuestion(
            "department",
            ChoiceQuestion {
                instructions("Which team should handle this")
                putCriterion("billing", "Payment or subscription issues")
                putCriterion("technical", "Bugs or integration problems")
            },
        )
        putQuestion(
            "urgency",
            ScoreQuestion {
                instructions("How urgent is this message")
                addCriterion("Can wait")
                addCriterion("Needs attention this week")
                addCriterion("Needs attention today")
            },
        )
        putQuestion("spam", NoulQuestion { instructions("Is this message spam") })
    },
)

println(result.choices.getValue("department").choice)
println(result.scores.getValue("urgency").score)
println(result.nouls.getValue("spam").noul)

client.close()
```

### Java

```java
TypeSafeClient client = TypeSafeClient.builder()
    .apiKey(System.getenv("TYPESAFE_API_KEY"))
    .build();

SystemOneRequest request = SystemOneRequest.builder()
    .state("I was charged twice. Please help.")
    .putQuestion("department", ChoiceQuestion.builder()
        .instructions("Which team should handle this")
        .putCriterion("billing", "Payment or subscription issues")
        .putCriterion("technical", "Bugs or integration problems")
        .build())
    .build();

SystemOneResult result = client.systemOne(request);
System.out.println(result.getChoices().get("department").getChoice());

client.close();
```

Use `Type { ... }` in Kotlin or `Type.builder()` in Java to build requests and questions.
To edit a copy of a request, call `toBuilder()`.

### Image input

[Image input](https://docs.typesafe.ai/images) is experimental. For a single photo, pass
the image to `state` and opt in with `images(true)` in the request options.

```kotlin
val photo = Image.fromBytes(photoBytes)
val request = SystemOneRequest {
    state(photo)
    putQuestion("mug", NoulQuestion { instructions("Is there a mug in the photo?") })
}
val result = client.systemOne(request, RequestOptions { images(true) })
```

In Java, pass the photo to `SystemOneRequest.builder().state(photo)` and use
`RequestOptions.builder().images(true).build()`. You can also set the
`TypeSafe-Danger-Zone-Images` header to `true`.

`Image.fromBase64(data)` ignores whitespace in wrapped base64. `Image.fromFile(path)`
reads a file synchronously and can throw `IOException`. Call it off the main thread.

For several images, call `image(photo)` for each one. The builder returns an
`ImageReference` and reuses it for equal bytes. Interpolate the reference in text
or use `reference.value` in JSON. To use a photo as a question's instructions or as
one of its criteria, pass `imageEntry(photo)` there. For a custom name, use
`putImage(reference, photo)`.
Replacing `state(photo)` drops the old photo unless another field still uses it.
Explicitly registered images need a reference in the state, instructions or criteria.
Use `removeImage(reference)` to drop an image when editing a request.

Use an upright, still PNG or JPEG up to 16 MiB, with each side between 280 and 1,568 pixels.
The SDK checks the signature, and at the default endpoint the 16 MiB size, before
sending. TypeSafe checks the contents and dimensions.
TypeSafe's 32 MiB limit on a JSON request includes the full base64 string. The SDK
checks it for the default endpoint and leaves other base URLs to their own limit.

### Noul questions

A `NoulQuestion` needs instructions or at least one outcome in `NoulCriteria`.
You can supply both. The builder rejects empty questions.

### Box questions

A [Box question](https://docs.typesafe.ai/primitives/box) locates one object in an image.
This feature is experimental in Jev 1.14. Include an image and set
`TypeSafe-Danger-Zone-Images` to `true`.

In Kotlin, add `putQuestion("location", BoxQuestion { instructions("Locate the mug.") })`
and read `result.boxes.getValue("location").box`.

In Java, start with a request builder that already contains the image.

```java
builder.putQuestion("location", BoxQuestion.builder().instructions("Locate the mug.").build());
RequestOptions options = RequestOptions.builder()
        .images(true)
        .build();
SystemOneResult result = client.systemOne(builder.build(), options);
BoxCoordinates box = result.getBoxes().get("location").getBox();
```

Jev can return a box even if the mug is missing. Ask a Noul question in the same request
to check for the mug. Missing or null confidence becomes `null`.

Each edge is an independent prediction relative to the top left. The SDK keeps
the values as received, even when edges coincide or cross. To get pixels, multiply
`left` and `right` by the image width and `top` and `bottom` by its height.

Add cases for `BoxQuestion` and `BoxAnswer` to exhaustive Kotlin `when` expressions
over `Question` and `Answer`.
### Multipart images

At the default endpoint, `Image` values are uploaded as multipart files. The SDK sends
the request JSON first and each file once, straight from its bytes. At other base URLs
they stay inline as base64 JSON, which every implementation of the API accepts.

Raw image assets are sent in the JSON body as you supplied them. To choose the format
yourself, set the transport:

```kotlin
val options = RequestOptions {
    images(true)
    imageTransport(ImageTransport.MULTIPART)
}
```

With `ImageTransport.MULTIPART` the SDK also decodes raw assets that have `format` and
`data_base64`, and sets the part names and boundary. `ImageTransport.JSON` always keeps
images inline. These options also work with text requests and `models()`.

At the default endpoint each file can be up to 16 MiB, and the
[32 MiB limit](https://docs.typesafe.ai/images) includes the JSON and multipart framing.
The SDK leaves size limits at other base URLs to that service.

### Blocking, coroutine, and future clients

- `TypeSafeClientAsync` has `suspend` functions for coroutine code.
- `TypeSafeClient` blocks the calling thread. On Android it throws if called on the main thread.
- `TypeSafeFutureClient.of(client)` returns `CompletableFuture` results on the JVM. Cancelling a
  future cancels its request. Closing the future client cancels pending futures but does not close
  the underlying client.

`client.async()` and `client.sync()` switch between the blocking and coroutine clients and share
one connection pool. Create one client per application and close it on shutdown.

### Per-request options

```kotlin
client.systemOne(
    request,
    RequestOptions {
        timeout(5.seconds)
        retry(RetryStrategy.NONE)
        putHeader("X-Trace-Id", traceId)
    },
)
```

`RequestOptions` override the timeout, retry policy, and headers for a single call.

On Jev 1.13 and 1.14, use `RequestOptions { longContext(true) }` to raise
[both context limits](https://docs.typesafe.ai/models) to 262k tokens for one System One
request. In Java, use `RequestOptions.builder().longContext(true).build()`.

Long context is off by default. `longContext(false)` removes the header set in
`TypeSafeConfig` or Ktor defaults for that call. An explicit per-request header takes precedence.
`models()` ignores the option.

`withOptions` returns a client with a modified configuration:

```kotlin
val pinned = client.withOptions { it.defaultModel("jev-1.13.0") }
```

A client returned by `withOptions` shares the parent's connection pool. Closing the parent closes
the pool. Closing the copy has no effect unless the copy changed `engine` or `httpClientConfig`.

An engine passed to `engine(...)` belongs to the caller. Closing the client does not close it, so
close the engine yourself when it is no longer needed.

### Raw responses

```kotlin
val raw: HttpResponseFor<SystemOneResult> = client.withRawResponse().systemOne(request)
raw.statusCode
raw.headers["x-typesafe-request-id"]
raw.requestId
raw.body
```

Header lookups are case-insensitive.

### Token counts

Use `result.usage.inputTokensOrNull` and `result.usage.outputTokensOrNull` to distinguish
a reported zero from a missing count. If a provider omits a count or sends `null`,
the corresponding `inputTokens` or `outputTokens` getter throws `IllegalStateException`.

When building `TokenUsage` yourself, set each count or call `noInputTokens()` or
`noOutputTokens()` for the missing count. An incomplete builder fails at `build()`.

If the entire `usage` object is missing or a count is malformed, the client throws
`ApiResponseValidationException`.

### OpenRouter and other gateways

Any service that implements the [TypeSafe OpenAPI specification](https://api.typesafe.ai/openapi.json)
can be used by setting `baseUrl`, `apiKey`, and `defaultModel`:

```kotlin
val client = TypeSafeClient {
    apiKey(System.getenv("OPENROUTER_API_KEY"))
    baseUrl("https://openrouter.ai/api")
    defaultModel("typesafe/jev-1.13")
}
```

Differences to be aware of when using OpenRouter:

- Model names use OpenRouter's format, for example `typesafe/jev-1.13` or `~typesafe/jev-latest`.
- `models()` expects the TypeSafe model list and does not work with OpenRouter's catalog.
- Every question must have `instructions`, and `NoulCriteria` must set both `yes` and `no`.
- Error responses carry OpenRouter's `request-id` header, so `requestId` is `null`.
- Responses include `usage.cost` in USD, which can be read from the raw response body.

## Configuration

| Setting | System property | Environment variable | Default |
|---|---|---|---|
| `apiKey` | `typesafe.apiKey` | `TYPESAFE_API_KEY` | None, required |
| `baseUrl` | `typesafe.baseUrl` | `TYPESAFE_BASE_URL` | `https://api.typesafe.ai` |
| `defaultModel` | `typesafe.defaultModel` | `TYPESAFE_DEFAULT_MODEL` | `jev-latest` |
| `logLevel` | `typesafe.logLevel` | `TYPESAFE_LOG_LEVEL` | `WARN` |
| `compression` | | | `RequestCompression.AUTO` |
| `timeout` | | | 10 seconds per attempt |
| `retry` | | | `RetryStrategy.DEFAULT` |
| `headers` | | | None |
| `engine`, `httpClientConfig`, `logger` | | | Ktor default engine, platform logger |

A value set on the builder takes precedence, followed by the system property, then the
environment variable, then the default. Blank values are ignored. `TypeSafeClient.fromEnv()`
builds a client from system properties and environment variables alone.

Android apps cannot read environment variables, so they must set `apiKey` on the builder. API keys
are trimmed, and keys that contain whitespace, control characters, or non-ASCII characters are
rejected before any request is sent.

### Request compression

For System One requests of 1,024 bytes or more, `AUTO` uses Zstandard at the default
TypeSafe endpoint. It skips compression for custom base URLs or when zstd-jni
cannot load. The client sends smaller requests and `models()` calls uncompressed.
It compresses each request once and reuses the same bytes for retries.
The default retry policy does not replay a request on HTTP 400 or 415.
For a mock engine that expects plain JSON, use `RequestCompression.NONE`.

Zstandard is optional. Include `com.github.luben:zstd-jni:1.6.0-2` on the JVM or
`com.github.luben:zstd-jni:1.6.0-2@aar` on Android to enable it. Gzip uses the platform
library. Java callers can use `TypeSafeClient.builder().compression(RequestCompression.GZIP)`.

Use `compression(RequestCompression.NONE)` to turn compression off. To send one request
with gzip, use a client copy.

```kotlin
client.withOptions { it.compression(RequestCompression.GZIP) }.use { gzip ->
    gzip.systemOne(request)
}
```

The same size threshold applies to `GZIP` and `ZSTD`. The SDK sets `Content-Encoding` from the actual body.
If you select `ZSTD` and the native library cannot load, the call fails before upload.
TypeSafe limits the body to 32 MiB before and after compression. The SDK checks this
for the default endpoint and leaves other base URLs to their own limit. DEBUG logs
show the first 4,096 characters of the uncompressed request and of the response.

### Retries

By default the client follows the retry policy in the TypeSafe documentation:

- Up to 2 retries after the first attempt.
- Retries on status 408, 429, and 500 to 599 (including 529), on connection errors, and on timeouts.
- Exponential backoff starting at 500 ms, capped at 5 seconds, with up to 25% jitter.
- `retry-after-ms` and `Retry-After` response headers are honored when they request 60 seconds
  or less.
- The whole call, including retries, has a budget of 30 seconds. Each attempt's timeout is
  shortened to fit the remaining budget, and no retry starts if its delay would exceed it.

Each setting can be changed with `RetryStrategy.builder()`. `RetryStrategy.NONE` disables retries
and the budget, so only the per-attempt `timeout` applies.
Retried requests carry an `X-TypeSafe-Retry-Count` header. The SDK sets that header,
`X-TypeSafe-SDK` and `X-TypeSafe-Runtime` itself and replaces any value you supply. At the
default endpoint it also sends the configured API key in `Authorization`. Other base URLs
accept an `Authorization` header from your options.

### Logging

At `INFO`, the client logs one line per request. At `DEBUG`, it also logs headers and bodies.
Headers that carry credentials, such as `Authorization`, API keys, cookies, tokens, and secrets,
are redacted. The SDK omits bodies with a `data_base64` field and keeps the request method,
endpoint and headers. Other request and response text can still appear in the log.

Logs go to `System.Logger` (name `net.bontal.typesafesdk`) on the JVM and to `android.util.Log`
(tag `TypeSafe`) on Android. Use `logger { level, message -> ... }` to send them elsewhere.

On the JVM, `DEBUG` messages are logged at `System.Logger.Level.DEBUG`. With the default
`java.util.logging` configuration, which prints `INFO` and above, they are not shown until the
`net.bontal.typesafesdk` logger and its handler are set to `FINE`, or until a logging bridge such
as SLF4J routes them.

## Error handling

The client throws a subclass of `TypeSafeException` for API errors, connection failures,
and invalid responses.

| Exception | Thrown when |
|---|---|
| `BadRequestException` | The API returned 400. |
| `AuthenticationException` | The API returned 401. |
| `PermissionDeniedException` | The API returned 403. |
| `NotFoundException` | The API returned 404. |
| `PayloadTooLargeException` | The API returned 413. Reduce the size of the request body. |
| `UnsupportedMediaTypeException` | The API returned 415. Check `Content-Encoding`. |
| `UnprocessableEntityException` | The API returned 422. |
| `RateLimitException` | The API returned 429. `retryAfterMillis` holds the requested wait. |
| `InternalServerException` | The API returned a 5xx status. |
| `UnexpectedStatusCodeException` | The API returned any other non-2xx status. |
| `ApiResponseValidationException` | A 2xx response was missing required data. `fieldPath` names the field, for example `answers.tone.confidence`. |
| `ApiConnectionException` | The request failed without an HTTP response. |
| `ApiTimeoutException` | An attempt exceeded the timeout. Extends `ApiConnectionException`. |

A catch block for `UnexpectedStatusCodeException` also catches 413 and 415. The client
does not retry either response by default.

The status exceptions extend `ApiException`, which provides `statusCode`, `body` (`null` for an
empty body), `headers`, `endpoint`, and `requestId`. `endpoint` contains the method and URL without
credentials, query string, or fragment. A typical message is:

```
401 Unauthorized from GET https://api.typesafe.ai/v1/models: Invalid API key (request id req_1)
```

Invalid arguments throw `IllegalArgumentException`. Building a model without a required field
throws `IllegalStateException`. Calls on a closed client throw `IllegalStateException` and are not
retried.

## Forward compatibility

- `SystemOneRequest.Builder.putAdditionalBodyProperty` sends request fields that the SDK does not
  model yet. They are added last and replace any field with the same name.
- Use `RawQuestion(jsonObject)` for question types the SDK does not recognize.
- Answers of an unknown type are skipped and logged as a warning. They remain available in the raw
  response body.
- Unknown fields in responses are ignored.

### Structured input

TypeSafe [accepts only finite numbers](https://docs.typesafe.ai/api/errors). The client
sends `NaN`, `Infinity`, and `-Infinity` as strings. It also quotes numbers that overflow
a `Double`, so `1e400` becomes `"1e400"`. Other numbers and strings keep their types.

The client applies overrides first, then normalizes numbers in typed questions, raw
questions and extra fields. It counts up to 64 nested objects or arrays in each
`state`, `instructions` and `criteria` value. The `criteria` object or array counts
as one level, leaving 63 for an individual entry. Other extension fields have no
SDK depth limit.

## Platform notes

### Android

Use `TypeSafeClientAsync` from a coroutine and add the `INTERNET` permission. Do not ship a
long-lived API key in an APK. Call the API from your own backend, or have your backend issue
short-lived keys. The SDK uses no reflection and needs no R8 or ProGuard keep rules.

### Spring Boot

Spring Boot's dependency management sets the versions of Kotlin, kotlinx-coroutines, and
kotlinx-serialization for the whole application, including libraries. A Ktor engine that requires
newer versions than Spring Boot provides fails at runtime with `NoSuchMethodError`.

| Spring Boot | Ktor engine | Required overrides |
|---|---|---|
| 4.0 and 4.1 | 3.3.x | None |
| 3.5 | 3.3.x | `kotlin.version` = 2.2.21, `kotlin-coroutines.version` = 1.10.2, `kotlin-serialization.version` = 1.9.0 |

For Spring Boot 3.5 with Gradle:

```kotlin
extra["kotlin.version"] = "2.2.21"
extra["kotlin-coroutines.version"] = "1.10.2"
extra["kotlin-serialization.version"] = "1.9.0"
```

With Maven, set the same three properties in `<properties>`.

Register the client as a singleton bean so that it is closed on shutdown:

```java
@Bean(destroyMethod = "close")
TypeSafeClient typeSafeClient() {
    return TypeSafeClient.builder().apiKey(apiKey).build();
}
```

### Tested versions

The SDK has been tested with Java 11, Kotlin 2.2.21, a Ktor 3.3.3 server application, Spring Boot
3.5.16, 4.0.8, and 4.1.1 (with Gradle and Maven), and an Android application with minimum API level
21 built with R8 enabled.

## Examples

The [`examples`](examples) directory contains runnable programs for support ticket triage,
confidence-based routing, intent routing, agent tool-call checks, batch classification, weighted
scoring, error handling, and Java usage. See [`examples/README.md`](examples/README.md).

## Development

```bash
./gradlew build                 # Compile and test all targets
./gradlew apiCheck              # Compare the public API with api/jvm/typesafe-sdk-kotlin.api
./gradlew apiDump               # Update the API file after an intended API change
./gradlew dokkaGenerate         # Generate API documentation
./gradlew publishToMavenLocal   # Install into ~/.m2 for local testing
```

Tests that call the real APIs are skipped unless `TYPESAFE_LIVE_TESTS=1` is set. With only that
variable set, they test error handling. Setting `TYPESAFE_API_KEY` or `OPENROUTER_API_KEY` as well
enables requests to the TypeSafe API or to OpenRouter.

```bash
TYPESAFE_LIVE_TESTS=1 TYPESAFE_API_KEY=... ./gradlew jvmTest --tests '*LiveApiTest*'
```

The public API is declared explicitly with `explicitApi()`. `apiCheck` runs in CI and fails the
build when a change would break binary compatibility.

## License

MIT. See [LICENSE](LICENSE).
