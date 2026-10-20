package io.github.swiftlens.rules

/**
 * The Swift API iOS developers see, as Swift renders it. Produced both by the predictor ([ObjCExport]) and from a
 * real framework header (the `groundtruth` module), so the two can be compared declaration by declaration.
 */
data class SwiftApi(val types: List<SwiftType>) {
    fun type(name: String): SwiftType? = types.firstOrNull { it.name == name }

    /** Every member keyed by `Container.selector`, e.g. `Greeter.greet(name:excited:)`. */
    fun membersByKey(): Map<String, SwiftMember> =
        types.flatMap { type -> type.members.map { "${type.name}.${it.selector}" to it } }.toMap()
}

enum class SwiftTypeKind { CLASS, PROTOCOL }

data class SwiftType(
    val name: String,
    val kind: SwiftTypeKind = SwiftTypeKind.CLASS,
    val members: List<SwiftMember> = emptyList(),
    /** The Kotlin declaration this came from; `null` for header-derived types. */
    val kotlinName: String? = null,
    val source: SourceRef? = null,
)

enum class SwiftMemberKind { INIT, METHOD, PROPERTY }

data class SwiftParameter(val label: String, val type: String)

data class SwiftMember(
    val kind: SwiftMemberKind,
    val name: String,
    val parameters: List<SwiftParameter> = emptyList(),
    /** `null` for initializers and methods returning `Void`. */
    val type: String? = null,
    val isStatic: Boolean = false,
    val isAsync: Boolean = false,
    val isThrowing: Boolean = false,
    val isReadOnly: Boolean = true,
    /** The Kotlin declaration name, when it differs from [name] or for display. */
    val kotlinName: String? = null,
    val source: SourceRef? = null,
) {
    /** Swift's own way to name a member: `greet(name:excited:)`, `init(id:)`, or `version` for properties. */
    val selector: String
        get() = if (kind == SwiftMemberKind.PROPERTY) name else "$name(${parameters.joinToString("") { "${it.label}:" }})"

    /** The declaration as it would appear in Swift's generated interface. */
    fun render(): String {
        val static = if (isStatic) "class " else ""
        return when (kind) {
            SwiftMemberKind.PROPERTY -> "${static}var $name: $type" + if (isReadOnly) " { get }" else ""
            SwiftMemberKind.INIT -> "init(${renderParameters()})" + if (isThrowing) " throws" else ""
            SwiftMemberKind.METHOD -> buildString {
                append(static).append("func ").append(name).append('(').append(renderParameters()).append(')')
                if (isAsync) append(" async")
                if (isThrowing) append(" throws")
                if (type != null) append(" -> ").append(type)
            }
        }
    }

    private fun renderParameters(): String = parameters.joinToString(", ") {
        if (it.label == "_") "_ value: ${it.type}" else "${it.label}: ${it.type}"
    }
}

fun SwiftApi.render(): String = types.joinToString("\n\n") { type ->
    val keyword = if (type.kind == SwiftTypeKind.PROTOCOL) "protocol" else "class"
    buildString {
        append(keyword).append(' ').append(type.name).append(" {\n")
        type.members.forEach { append("    ").append(it.render()).append('\n') }
        append('}')
    }
}
