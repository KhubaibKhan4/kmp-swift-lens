package io.github.swiftlens.source

import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * Types the syntax alone can't give: inferred types of expression bodies (`fun x() = Foo.bar()`), typealiases from
 * libraries, and which module a library class comes from (the compiler prefixes it with that module's name). The
 * IDE answers with the Kotlin Analysis API; headless tools use [None] and get what the source spells out.
 */
interface TypeResolver {
    /** The return type of a function, or the type of a property, as the compiler infers it; `null` if unknown. */
    fun declaredType(declaration: KtCallableDeclaration): ResolvedType? = null

    /** A written type with aliases expanded and its classes' modules known; `null` if unknown. */
    fun typeOf(reference: KtTypeReference): ResolvedType? = null

    object None : TypeResolver
}

/** A resolved type, independent of the resolver's API. */
sealed interface ResolvedType {
    val nullable: Boolean

    data class Class(
        val fqName: String,
        val arguments: List<ResolvedType> = emptyList(),
        override val nullable: Boolean = false,
        val isInterface: Boolean = false,
        /** The declaring module's name (`io.insert-koin:koin-core`, a Gradle module `ui`); `null` for the module being exported, the standard library and Apple's frameworks. */
        val moduleName: String? = null,
    ) : ResolvedType

    data class Function(
        val parameters: List<ResolvedType>,
        val returnType: ResolvedType,
        val isSuspend: Boolean = false,
        override val nullable: Boolean = false,
    ) : ResolvedType

    data class TypeParameter(val name: String, override val nullable: Boolean = false) : ResolvedType

    data class Unknown(val text: String, override val nullable: Boolean = false) : ResolvedType
}
