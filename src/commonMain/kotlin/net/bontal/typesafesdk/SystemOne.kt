package net.bontal.typesafesdk

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.bontal.typesafesdk.internal.toJson
import net.bontal.typesafesdk.internal.unusedImageReferences
import net.bontal.typesafesdk.internal.validateReferenceNames
import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSynthetic

public class SystemOneRequest private constructor(
    public val state: Entry,
    questions: Map<String, Question>,
    public val model: String?,
    additionalBodyProperties: Map<String, JsonElement>,
    images: Map<String, Image>,
    implicitReferences: Set<String>,
) {
    init {
        require(questions.isNotEmpty()) { "questions must not be empty" }
        require(model == null || model.isNotBlank()) { "model must not be blank" }
    }

    public val questions: Map<String, Question> = buildMap { putAll(questions) }

    public val additionalBodyProperties: Map<String, JsonElement> = buildMap { putAll(additionalBodyProperties) }

    public val images: Map<String, Image>
    private val implicitReferences: Set<String>

    init {
        val unused = if (implicitReferences.isEmpty()) {
            emptySet()
        } else {
            unusedImageReferences(
                additionalBodyProperties["state"] ?: state.toJson(),
                additionalBodyProperties["questions"] ?: JsonObject(questions.mapValues { it.value.toJson() }),
                images.keys,
            )
        }
        this.implicitReferences = implicitReferences - unused
        this.images = buildMap {
            for ((name, image) in images) {
                if (name !in implicitReferences || name !in unused) put(name, image)
            }
        }
        require(this.images.isEmpty() || "assets" !in additionalBodyProperties) {
            "Choose either typed images or a raw assets map"
        }
        validateReferenceNames(this.images.keys)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SystemOneRequest) return false
        return state == other.state &&
            questions == other.questions &&
            model == other.model &&
            additionalBodyProperties == other.additionalBodyProperties &&
            images == other.images
    }

    override fun hashCode(): Int {
        var result = state.hashCode()
        result = 31 * result + questions.hashCode()
        result = 31 * result + (model?.hashCode() ?: 0)
        result = 31 * result + additionalBodyProperties.hashCode()
        result = 31 * result + images.hashCode()
        return result
    }

    override fun toString(): String = "SystemOneRequest(state=$state, questions=$questions, model=$model, " +
        "additionalBodyProperties=${additionalBodyProperties.keys}, images=${images.size})"

    public fun toBuilder(): Builder = Builder(images, implicitReferences)
        .state(state)
        .questions(questions)
        .model(model)
        .additionalBodyProperties(additionalBodyProperties)

    public class Builder internal constructor(
        images: Map<String, Image> = emptyMap(),
        implicitReferences: Set<String> = emptySet(),
    ) {
        private var state: Entry? = null
        private val questions = LinkedHashMap<String, Question>()
        private var model: String? = null
        private val additionalBodyProperties = LinkedHashMap<String, JsonElement>()
        private val images = LinkedHashMap(images)
        private val implicitReferences = implicitReferences.toMutableSet()

        public fun state(state: Entry): Builder = apply { this.state = state }

        public fun state(text: String): Builder = state(Entry.Text(text))

        public fun state(photo: Image): Builder = state(registerImage(photo))

        public fun state(reference: ImageReference): Builder = state(reference.value)

        public fun images(images: Map<String, Image>): Builder = apply {
            this.images.clear()
            this.images.putAll(images)
            implicitReferences.clear()
        }

        public fun putImage(reference: ImageReference, image: Image): Builder = putImage(reference.value, image)

        public fun putImage(reference: String, image: Image): Builder = apply {
            val previous = images[reference]
            require(previous == null || previous == image) { "Image reference already belongs to a different image" }
            images[reference] = image
            implicitReferences.remove(reference)
        }

        public fun removeImage(reference: ImageReference): Builder = removeImage(reference.value)

        public fun removeImage(reference: String): Builder = apply {
            images.remove(reference)
            implicitReferences.remove(reference)
        }

        public fun image(image: Image): ImageReference = registerImage(image).also {
            implicitReferences.remove(it.value)
        }

        public fun imageEntry(image: Image): Entry = Entry.Text(registerImage(image).value)

        private fun registerImage(image: Image): ImageReference {
            val existing = images.entries.firstOrNull { it.value == image }
            if (existing != null) return ImageReference(existing.key)
            val reference = image.reference
            putImage(reference, image)
            implicitReferences.add(reference.value)
            return reference
        }

        public fun questions(questions: Map<String, Question>): Builder = apply {
            this.questions.clear()
            this.questions.putAll(questions)
        }

        public fun putQuestion(name: String, question: Question): Builder = apply { questions[name] = question }

        public fun model(model: String?): Builder = apply { this.model = model }

        public fun additionalBodyProperties(properties: Map<String, JsonElement>): Builder = apply {
            additionalBodyProperties.clear()
            additionalBodyProperties.putAll(properties)
        }

        public fun putAdditionalBodyProperty(name: String, value: JsonElement): Builder = apply {
            additionalBodyProperties[name] = value
        }

        public fun build(): SystemOneRequest = SystemOneRequest(
            state = checkNotNull(state) { "state is required" },
            questions = questions,
            model = model,
            additionalBodyProperties = additionalBodyProperties,
            images = images,
            implicitReferences = implicitReferences,
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

public class SystemOneResult private constructor(
    public val model: String,
    answers: Map<String, Answer>,
    public val usage: TokenUsage,
    public val requestId: String?,
) {
    public val answers: Map<String, Answer> = answers.toMap()

    public val choices: Map<String, ChoiceAnswer> by lazy { answersOf() }

    public val scores: Map<String, ScoreAnswer> by lazy { answersOf() }

    public val nouls: Map<String, NoulAnswer> by lazy { answersOf() }

    public val boxes: Map<String, BoxAnswer> by lazy { answersOf() }

    private inline fun <reified T : Answer> answersOf(): Map<String, T> = buildMap {
        for ((name, answer) in answers) {
            if (answer is T) put(name, answer)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SystemOneResult) return false
        return model == other.model && answers == other.answers && usage == other.usage && requestId == other.requestId
    }

    override fun hashCode(): Int {
        var result = model.hashCode()
        result = 31 * result + answers.hashCode()
        result = 31 * result + usage.hashCode()
        result = 31 * result + (requestId?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "SystemOneResult(model=$model, answers=$answers, usage=$usage, requestId=$requestId)"

    public fun toBuilder(): Builder = Builder()
        .model(model)
        .answers(answers)
        .usage(usage)
        .requestId(requestId)

    public class Builder internal constructor() {
        private var model: String? = null
        private val answers = LinkedHashMap<String, Answer>()
        private var usage: TokenUsage? = null
        private var requestId: String? = null

        public fun model(model: String): Builder = apply { this.model = model }

        public fun answers(answers: Map<String, Answer>): Builder = apply {
            this.answers.clear()
            this.answers.putAll(answers)
        }

        public fun putAnswer(name: String, answer: Answer): Builder = apply { answers[name] = answer }

        public fun usage(usage: TokenUsage): Builder = apply { this.usage = usage }

        public fun requestId(requestId: String?): Builder = apply { this.requestId = requestId }

        public fun build(): SystemOneResult = SystemOneResult(
            model = checkNotNull(model) { "model is required" },
            answers = answers,
            usage = checkNotNull(usage) { "usage is required" },
            requestId = requestId,
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

public class TokenUsage private constructor(public val inputTokensOrNull: Long?, public val outputTokensOrNull: Long?) {
    public val inputTokens: Long
        get() = checkNotNull(inputTokensOrNull) { "Input token count was not reported. Use inputTokensOrNull." }

    public val outputTokens: Long
        get() = checkNotNull(outputTokensOrNull) { "Output token count was not reported. Use outputTokensOrNull." }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TokenUsage) return false
        return inputTokensOrNull == other.inputTokensOrNull && outputTokensOrNull == other.outputTokensOrNull
    }

    override fun hashCode(): Int = 31 * inputTokensOrNull.hashCode() + outputTokensOrNull.hashCode()

    override fun toString(): String = "TokenUsage(inputTokens=$inputTokensOrNull, outputTokens=$outputTokensOrNull)"

    public fun toBuilder(): Builder = Builder().apply {
        inputTokensOrNull?.let { inputTokens(it) } ?: noInputTokens()
        outputTokensOrNull?.let { outputTokens(it) } ?: noOutputTokens()
    }

    public class Builder internal constructor() {
        private var inputTokens: Long? = null
        private var outputTokens: Long? = null
        private var inputSet = false
        private var outputSet = false

        public fun inputTokens(inputTokens: Long): Builder = apply {
            this.inputTokens = inputTokens
            inputSet = true
        }

        public fun outputTokens(outputTokens: Long): Builder = apply {
            this.outputTokens = outputTokens
            outputSet = true
        }

        public fun noInputTokens(): Builder = apply {
            inputTokens = null
            inputSet = true
        }

        public fun noOutputTokens(): Builder = apply {
            outputTokens = null
            outputSet = true
        }

        public fun build(): TokenUsage {
            check(inputSet) { "Call inputTokens or noInputTokens" }
            check(outputSet) { "Call outputTokens or noOutputTokens" }
            return TokenUsage(inputTokens, outputTokens)
        }
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

@JvmSynthetic
public fun SystemOneRequest(configure: SystemOneRequest.Builder.() -> Unit): SystemOneRequest =
    SystemOneRequest.builder().apply(configure).build()
