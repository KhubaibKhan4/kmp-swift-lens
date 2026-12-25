package io.github.swiftlens.rules

/**
 * The parts of a Kotlin module that matter for its Objective-C/Swift export, independent of where they come from
 * (IDE PSI, the Analysis API, or a test). Types are already resolved to [KType]s.
 */
data class KModule(val files: List<KFile>)

data class KFile(
    /** File name without `.kt`, e.g. `Greeter` (top-level declarations land in `GreeterKt`). */
    val name: String,
    val classes: List<KClass> = emptyList(),
    val functions: List<KFunction> = emptyList(),
    val properties: List<KProperty> = emptyList(),
)

enum class KClassKind { CLASS, INTERFACE, OBJECT, ENUM }

data class KClass(
    val name: String,
    val kind: KClassKind = KClassKind.CLASS,
    val isSealed: Boolean = false,
    val isAbstract: Boolean = false,
    val isData: Boolean = false,
    val isValue: Boolean = false,
    val isCompanion: Boolean = false,
    val isInner: Boolean = false,
    val typeParameters: List<String> = emptyList(),
    /** Primary and secondary constructors. Empty means the implicit no-argument one (unless [hasPrivateConstructor]). */
    val constructors: List<KConstructor> = emptyList(),
    val hasPrivateConstructor: Boolean = false,
    val functions: List<KFunction> = emptyList(),
    val properties: List<KProperty> = emptyList(),
    val nested: List<KClass> = emptyList(),
    val enumEntries: List<String> = emptyList(),
    val objCName: String? = null,
    val hidden: Boolean = false,
    val source: SourceRef? = null,
)

data class KConstructor(val parameters: List<KParameter>, val source: SourceRef? = null)

data class KFunction(
    val name: String,
    val parameters: List<KParameter>,
    val returnType: KType,
    val isSuspend: Boolean = false,
    /** Exception class names from `@Throws`, empty when there is no `@Throws`. */
    val throwsAnnotation: List<String> = emptyList(),
    /** Exceptions the body visibly throws (`throw`, `error()`, `require()`...), for the missing-@Throws check. */
    val bodyThrows: List<String> = emptyList(),
    /** Extension receiver; `null` for members and plain top-level functions. */
    val receiver: KType? = null,
    val typeParameters: List<String> = emptyList(),
    val isOverride: Boolean = false,
    val objCName: String? = null,
    val hidden: Boolean = false,
    /** True when the return type was not written and could not be inferred: predictions about it are uncertain. */
    val returnTypeInferred: Boolean = false,
    val source: SourceRef? = null,
)

data class KParameter(val name: String, val type: KType, val hasDefault: Boolean = false)

data class KProperty(
    val name: String,
    val type: KType,
    val mutable: Boolean = false,
    val receiver: KType? = null,
    val objCName: String? = null,
    val hidden: Boolean = false,
    val source: SourceRef? = null,
)

/** Where a declaration is, so the IDE can put warnings on it. Opaque to the rules. */
data class SourceRef(val file: String, val offset: Int)

/** A resolved Kotlin type. */
sealed interface KType {
    val nullable: Boolean

    /** A class: `kotlin.String`, `kotlin.collections.List`, or one of the module's own (`io.example.User`). */
    data class Class(
        val fqName: String,
        val arguments: List<KType> = emptyList(),
        override val nullable: Boolean = false,
        /** Set for classes declared in the exported module; `null` for library classes. */
        val own: OwnClass? = null,
        /** What's known about a class from another module, when a resolver could tell; `null` otherwise. */
        val library: LibraryClass? = null,
    ) : KType {
        val simpleName: String get() = fqName.substringAfterLast('.')
    }

    data class Function(
        val parameters: List<KType>,
        val returnType: KType,
        val isSuspend: Boolean = false,
        override val nullable: Boolean = false,
    ) : KType

    data class TypeParameter(
        val name: String,
        override val nullable: Boolean = false,
        /** True when the parameter belongs to a class (kept as a generic in Obj-C), false for functions/interfaces. */
        val ofClass: Boolean = true,
        val hasNonNullBound: Boolean = false,
    ) : KType

    /** `*` projection or something that could not be resolved. */
    data class Unknown(val text: String, override val nullable: Boolean = false) : KType
}

/** A class from another module (a library or another Gradle module), as far as the export needs it. */
data class LibraryClass(
    /** The module's name as the compiler knows it (`io.insert-koin:koin-core`, `ui`); `null` if unknown. */
    val moduleName: String?,
    val isInterface: Boolean = false,
)

/** What the rules need to know about a class declared in the exported module. */
data class OwnClass(
    /** Swift name, e.g. `LoadState.Failed`. */
    val swiftName: String,
    val kind: KClassKind,
    val isValue: Boolean = false,
)

fun KType.withNullable(nullable: Boolean): KType = when (this) {
    is KType.Class -> copy(nullable = nullable)
    is KType.Function -> copy(nullable = nullable)
    is KType.TypeParameter -> copy(nullable = nullable)
    is KType.Unknown -> copy(nullable = nullable)
}
