package io.github.swiftlens.rules

enum class Severity { ERROR, WARNING, INFO }

/** A problem in the Swift API. [issue] is the Kotlin YouTrack issue behind it, when there is one. */
enum class Check(val title: String, val issue: String? = null) {
    MISSING_THROWS("Exception without @Throws crashes the iOS app", "KT-50539"),
    DEFAULT_ARGUMENTS_LOST("Default arguments are not available from Swift", "KT-38685"),
    SUSPEND_ERRORS("Only CancellationException reaches Swift from this suspend function", "KT-47610"),
    VALUE_CLASS_ERASED("Value class is exported as Any", "KT-32352"),
    RENAMED("Renamed in Swift", "KT-42249"),
    NAME_CLASH("Swift name clash: one declaration gets a trailing underscore", "KT-42249"),
    NULLABLE_ELEMENTS_ERASED("Nullable elements make the collection [Any] in Swift"),
    INTERFACE_GENERICS_ERASED("Generic interface loses its type parameters in Swift"),
    BOXED_PRIMITIVE("Nullable number becomes a Kotlin box type in Swift"),
    SEALED_NOT_EXHAUSTIVE("Swift cannot switch exhaustively over a sealed class", "KT-45204"),
    TOP_LEVEL_FACADE("Top-level declarations are reached through a Kt class"),
}

data class Diagnostic(
    val check: Check,
    val severity: Severity,
    val message: String,
    /** `Container.selector` of the Swift member it is about, when there is one. */
    val swiftKey: String?,
    val source: SourceRef?,
    val fix: Fix? = null,
)

/** Quick fixes the IDE knows how to apply. */
sealed interface Fix {
    val title: String

    data class AddThrows(val exceptions: List<String>) : Fix {
        override val title get() = "Add @Throws(${exceptions.joinToString { "$it::class" }})"
    }

    /** Overloads for the defaulted trailing parameters, e.g. `greet(name)` for `greet(name, excited = false)`. */
    data class AddOverloads(val functionName: String) : Fix {
        override val title get() = "Add overloads for Swift without the default arguments"
    }

    data class AddObjCName(val swiftName: String) : Fix {
        override val title get() = "Add @ObjCName(\"$swiftName\")"
    }
}
