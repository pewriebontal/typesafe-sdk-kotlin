package net.bontal.typesafesdk

import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSynthetic

public class BoxQuestion private constructor(override val instructions: Entry?) : Question {
    override fun equals(other: Any?): Boolean = other is BoxQuestion && instructions == other.instructions

    override fun hashCode(): Int = instructions.hashCode()

    override fun toString(): String = "BoxQuestion(instructions=$instructions)"

    public fun toBuilder(): Builder = Builder().instructions(instructions)

    public class Builder internal constructor() {
        private var instructions: Entry? = null

        public fun instructions(instructions: Entry?): Builder = apply { this.instructions = instructions }

        public fun instructions(text: String): Builder = instructions(Entry.Text(text))

        public fun build(): BoxQuestion = BoxQuestion(instructions)
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

@JvmSynthetic
public fun BoxQuestion(configure: BoxQuestion.Builder.() -> Unit): BoxQuestion =
    BoxQuestion.builder().apply(configure).build()

public class BoxCoordinates private constructor(
    public val top: Double,
    public val bottom: Double,
    public val left: Double,
    public val right: Double,
) {
    init {
        require(top.isFinite() && bottom.isFinite() && left.isFinite() && right.isFinite()) {
            "Box coordinates must be finite"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BoxCoordinates) return false
        return top.compareTo(other.top) == 0 && bottom.compareTo(other.bottom) == 0 &&
            left.compareTo(other.left) == 0 && right.compareTo(other.right) == 0
    }

    override fun hashCode(): Int {
        var result = top.hashCode()
        result = 31 * result + bottom.hashCode()
        result = 31 * result + left.hashCode()
        return 31 * result + right.hashCode()
    }

    override fun toString(): String = "BoxCoordinates(top=$top, bottom=$bottom, left=$left, right=$right)"

    public fun toBuilder(): Builder = Builder().top(top).bottom(bottom).left(left).right(right)

    public class Builder internal constructor() {
        private var top: Double? = null
        private var bottom: Double? = null
        private var left: Double? = null
        private var right: Double? = null

        public fun top(top: Double): Builder = apply { this.top = top }

        public fun bottom(bottom: Double): Builder = apply { this.bottom = bottom }

        public fun left(left: Double): Builder = apply { this.left = left }

        public fun right(right: Double): Builder = apply { this.right = right }

        public fun build(): BoxCoordinates = BoxCoordinates(
            top = checkNotNull(top) { "top is required" },
            bottom = checkNotNull(bottom) { "bottom is required" },
            left = checkNotNull(left) { "left is required" },
            right = checkNotNull(right) { "right is required" },
        )
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

public class BoxAnswer private constructor(public val box: BoxCoordinates, public val confidence: Double?) : Answer {
    init {
        require(confidence == null || confidence.isFinite()) { "confidence must be finite or null" }
    }

    override fun equals(other: Any?): Boolean =
        other is BoxAnswer && box == other.box && compareValues(confidence, other.confidence) == 0

    override fun hashCode(): Int = 31 * box.hashCode() + confidence.hashCode()

    override fun toString(): String = "BoxAnswer(box=$box, confidence=$confidence)"

    public fun toBuilder(): Builder = Builder().box(box).also { builder -> confidence?.let { builder.confidence(it) } }

    public class Builder internal constructor() {
        private var box: BoxCoordinates? = null
        private var confidence: Double? = null

        public fun box(box: BoxCoordinates): Builder = apply { this.box = box }

        public fun confidence(confidence: Double): Builder = apply { this.confidence = confidence }

        public fun noConfidence(): Builder = apply { confidence = null }

        public fun build(): BoxAnswer = BoxAnswer(checkNotNull(box) { "box is required" }, confidence)
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}
