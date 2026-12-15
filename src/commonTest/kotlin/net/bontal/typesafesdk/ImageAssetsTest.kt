package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.DefaultRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.internal.isTypeSafeEndpoint
import net.bontal.typesafesdk.internal.maxRequestBytes
import net.bontal.typesafesdk.internal.toJson
import net.bontal.typesafesdk.internal.usesTypeSafeEndpoint
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageAssetsTest {
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13)
    private val photo = Image.fromBytes(png)
    private val jpeg = Image.fromBase64("/9j/2Q==")
    private val question = NoulQuestion { instructions("Is there a mug?") }

    @Test
    fun imagesOwnTheirContentAndRedactIt() {
        val bytes = png.copyOf()
        val copy = Image.fromBytes(bytes)
        bytes.fill(0)
        copy.toByteArray().fill(0)
        assertContentEquals(png, copy.toByteArray())
        assertEquals(ImageFormat.PNG, copy.format)
        assertEquals(ImageFormat.JPEG, jpeg.format)
        assertEquals(photo, copy)
        assertEquals(photo, Image.fromBase64(Base64.encode(png)))
        assertEquals(photo, Image.fromBase64(Base64.encode(png).chunked(4).joinToString(" \r\n\t")))
        assertEquals(photo.size, png.size)
        assertFalse(copy.toString().contains(Base64.encode(png)))
    }

    @Test
    fun detectsInvalidImageInputBeforeUpload() {
        assertFailsWith<IllegalArgumentException> { Image.fromBytes(byteArrayOf()) }
        assertFailsWith<IllegalArgumentException> { Image.fromBytes("GIF89a".encodeToByteArray()) }
        assertFailsWith<IllegalArgumentException> { Image.fromBase64("private!value") }
        assertFailsWith<IllegalArgumentException> { Image.fromBase64("data:image/jpeg;base64,/9j/2Q==") }
    }

    @Test
    fun duplicateAndOverlappingReferencesCannotSilentlyReplaceAnotherImage() {
        val builder = SystemOneRequest.builder()
            .state("photo-main")
            .putQuestion("q", question)
            .putImage("photo-main", photo)
            .putImage("photo-main", Image.fromBytes(png))
        assertFailsWith<IllegalArgumentException> { builder.putImage("photo-main", jpeg) }
        assertEquals(photo, builder.build().images.getValue("photo-main"))
        builder.putImage("photo", jpeg)
        assertFailsWith<IllegalArgumentException> { builder.build().toJson("m") }
        assertFailsWith<IllegalArgumentException> { builder.state("See photo-main here").build().toJson("m") }
        val both = builder.state("Compare photo-main and photo").build()
        assertEquals(2, both.toJson("m").getValue("assets").jsonObject.size)
    }

    @Test
    fun referencesInNestedValuesAndInstructionsShareOneUpload() = runTest {
        val messages = mutableListOf<String>()
        val engine = MockEngine {
            respond(
                """{"model":"jev-1.13.0","answers":{"match":{"type":"noul","noul":0.81}},""" +
                    """"usage":{"input_tokens":44,"output_tokens":3}}""",
            )
        }
        val request = SystemOneRequest {
            val ref = image(photo)
            assertEquals(ref, image(Image.fromBytes(png)))
            state(Entry(buildJsonObject {
                put("photos", buildJsonArray { add(JsonPrimitive(ref.value)) })
            }))
            putImage("target-42", jpeg)
            putQuestion("match", NoulQuestion { instructions("Compare target-42 with the photo") })
            putQuestion("type", ChoiceQuestion { putCriterion("mug", "Similar to target-42") })
        }
        assertEquals(2, request.images.size)
        assertEquals(request, request.toBuilder().build())
        val encoded = Base64.encode(png)
        assertFalse(request.toString().contains(encoded))
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            logLevel(LogLevel.DEBUG)
            logger { _, message -> messages += message }
        }.use { client ->
            assertFailsWith<IllegalArgumentException> { client.systemOne(request) }
            val inline = RequestOptions { images(true).imageTransport(ImageTransport.JSON) }
            val result = client.systemOne(request, inline)
            assertEquals(0.81, result.nouls.getValue("match").noul)
        }
        val sent = engine.requestHistory.single()
        assertEquals("true", sent.headers["TypeSafe-Danger-Zone-Images"])
        val json = Json.parseToJsonElement(sent.body.toByteArray().decodeToString()).jsonObject
        val assets = json.getValue("assets").jsonObject
        assertEquals(request.images.keys, assets.keys)
        val uploaded = assets.getValue(request.images.keys.first()).jsonObject
        assertEquals(JsonPrimitive(encoded), uploaded["data_base64"])
        assertEquals(JsonPrimitive("png"), uploaded["format"])
        assertEquals(JsonPrimitive("image"), uploaded["type"])
        assertEquals(JsonPrimitive("jpg"), assets.getValue("target-42").jsonObject["format"])
        assertTrue(messages.any { "Request POST" in it && "/v1/systemone" in it && "headers=" in it })
        assertTrue(messages.none { "test-key" in it })
        assertTrue(messages.none { encoded in it || "/9j/2Q==" in it })
    }

    @Test
    fun replacingStateDropsOnlyUnusedImplicitImages() {
        val original = SystemOneRequest {
            state(photo)
            putQuestion("q", question)
        }
        val reference = original.images.keys.single()
        val replaced = original.toBuilder().state(jpeg).build()
        assertEquals(listOf(jpeg), replaced.images.values.toList())
        assertTrue(original.toBuilder().state("text").build().images.isEmpty())
        assertEquals(replaced, SystemOneRequest {
            state(photo)
            state(jpeg)
            putQuestion("q", question)
        })
        val linked = original.toBuilder()
            .state(jpeg)
            .putQuestion("old", NoulQuestion { instructions("Compare $reference with the state") })
            .build()
        assertEquals(setOf(photo, jpeg), linked.images.values.toSet())
        assertEquals(2, linked.toJson("m").getValue("assets").jsonObject.size)
        val nested = original.toBuilder().state(Entry(buildJsonObject { put("prior", reference) })).build()
        assertEquals(original.images, nested.images)
        val explicit = original.toBuilder().putImage(reference, photo).state("unreferenced").build()
        assertFailsWith<IllegalArgumentException> { explicit.toJson("m") }
        val custom = SystemOneRequest {
            val key = ImageReference("picture")
            putImage(key, photo)
            state(image(Image.fromBytes(png)))
            putQuestion("q", question)
        }
        assertEquals(Entry("picture"), custom.state)
        assertEquals(1, custom.images.size)
        val edited = custom.toBuilder().putImage("other", jpeg).removeImage(ImageReference("picture"))
            .state("other").build()
        assertEquals(mapOf("other" to jpeg), edited.images)
        assertEquals(photo, custom.images["picture"])
    }

    @Test
    fun imageEntriesPlaceImagesInInstructionsAndCriteria() {
        val request = SystemOneRequest {
            state("Compare the photos")
            putQuestion("same", NoulQuestion { instructions(imageEntry(photo)) })
            putQuestion("kind", ChoiceQuestion { putCriterion("mug", imageEntry(jpeg)) })
            putQuestion("again", ScoreQuestion { addCriterion(imageEntry(Image.fromBytes(png))) })
            imageEntry(Image.fromBytes(png + 1.toByte()))
        }
        assertEquals(setOf(photo, jpeg), request.images.values.toSet())
        val json = request.toJson("m")
        val assets = json.getValue("assets").jsonObject
        val questions = json.getValue("questions").jsonObject
        assertEquals(request.images.keys, assets.keys)
        val reference = questions.getValue("same").jsonObject.getValue("instructions") as JsonPrimitive
        assertEquals(JsonPrimitive(Base64.encode(png)), assets.getValue(reference.content).jsonObject["data_base64"])
        assertEquals(JsonArray(listOf(reference)), questions.getValue("again").jsonObject["criteria"])
    }

    @Test
    fun inlineImageSizeLimitAppliesOnlyToTheTypeSafeEndpoint() {
        val large = ByteArray(13 * 1024 * 1024).also { png.copyInto(it) }
        val other = large.copyOf().also { it[20] = 1 }
        val request = SystemOneRequest {
            state(Image.fromBytes(large))
            putQuestion("q", NoulQuestion { instructions(imageEntry(Image.fromBytes(other))) })
        }
        val typeSafe = TypeSafeConfig.builder().apiKey("test-key").baseUrl(TypeSafeConfig.DEFAULT_BASE_URL).build()
        assertFailsWith<IllegalArgumentException> { request.toJson("m", typeSafe.maxRequestBytes) }
        val gateway = typeSafe.toBuilder().baseUrl("https://gateway.invalid").build()
        assertNull(gateway.maxRequestBytes)
        val oversized = SystemOneRequest {
            state(Image.fromBytes(ByteArray(16 * 1024 * 1024 + 1).also { png.copyInto(it) }))
            putQuestion("q", question)
        }
        val error = assertFailsWith<IllegalArgumentException> { oversized.toJson("m", typeSafe.maxRequestBytes) }
        assertTrue("16 MiB" in error.message.orEmpty())
        assertEquals(1, oversized.toJson("m", gateway.maxRequestBytes).getValue("assets").jsonObject.size)
    }

    @Test
    fun defaultEndpointIsRecognisedInEveryEquivalentForm() {
        for (url in listOf(
            "https://api.typesafe.ai",
            "https://api.typesafe.ai/",
            "https://api.typesafe.ai:443",
            "https://API.TypeSafe.AI",
            "https://api.typesafe.ai.:443/",
        )) {
            assertTrue(isTypeSafeEndpoint(url), url)
            assertTrue(TypeSafeConfig.builder().apiKey("test-key").baseUrl(url).build().usesTypeSafeEndpoint, url)
        }
        for (url in listOf(
            "http://api.typesafe.ai",
            "https://api.typesafe.ai:8443",
            "https://api.typesafe.ai/proxy",
            "https://api.typesafe.ai.example.com",
            "https://openrouter.ai/api",
        )) {
            assertFalse(isTypeSafeEndpoint(url), url)
        }
    }

    @Test
    fun typedOptInRespectsDefaultsAndOnlyAppliesToImageCalls() = runTest {
        val key = "TypeSafe-Danger-Zone-Images"
        val request = SystemOneRequest {
            state(photo)
            putQuestion("q", question)
        }
        val engine = MockEngine {
            if (it.url.encodedPath.endsWith("/models")) respond("""{"models":[]}""")
            else respond("""{"model":"m","answers":{},"usage":{"input_tokens":1,"output_tokens":1}}""")
        }
        val options = RequestOptions { images(true) }
        assertEquals(options, options.toBuilder().build())
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            client.models(options)
            client.systemOne(request.toBuilder().state("text").build(), options)
            assertFailsWith<IllegalArgumentException> {
                client.systemOne(request, options.toBuilder().putHeader(key.lowercase(), "false").build())
            }
            client.withOptions { config ->
                config.httpClientConfig { it.install(DefaultRequest) { headers.append(key, "true") } }
            }.use { configured ->
                configured.systemOne(request)
                assertFailsWith<IllegalArgumentException> {
                    configured.systemOne(request, RequestOptions { images(false) })
                }
            }
        }
        assertEquals(3, engine.requestHistory.size)
        assertNull(engine.requestHistory[0].headers[key])
        assertNull(engine.requestHistory[1].headers[key])
        assertEquals("true", engine.requestHistory[2].headers[key])
    }

    @Test
    fun referencesCountUtf8BytesAndOnlyMatchValues() {
        fun withRef(key: String) = SystemOneRequest {
            state("a value")
            putImage(key, jpeg)
            putQuestion(key, ChoiceQuestion { putCriterion(key, null) })
        }
        assertFailsWith<IllegalArgumentException> { withRef("  ") }
        assertFailsWith<IllegalArgumentException> { withRef("é".repeat(513)) }
        withRef("é".repeat(512))
        assertFailsWith<IllegalArgumentException> { withRef("key-only").toJson("m") }
        val tooMany = (1..65).associate { it.toString().padStart(1024, 'a') to photo }
        assertFailsWith<IllegalArgumentException> { withRef("x").toBuilder().images(tooMany).build() }
        assertFailsWith<IllegalArgumentException> {
            withRef("x").toBuilder().putAdditionalBodyProperty("assets", JsonObject(emptyMap())).build()
        }
        val fromCriteria = SystemOneRequest {
            state("a value")
            putImage("criterion", jpeg)
            putQuestion("q", ScoreQuestion { addCriterion("like criterion") })
        }
        assertTrue("assets" in fromCriteria.toJson("m"))
        val direct = SystemOneRequest {
            state(photo)
            putQuestion("q", question)
        }
        assertEquals(Entry(direct.images.keys.single()), direct.state)
    }
}
