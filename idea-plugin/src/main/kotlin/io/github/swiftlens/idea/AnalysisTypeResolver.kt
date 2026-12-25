package io.github.swiftlens.idea

import com.intellij.openapi.diagnostic.logger
import io.github.swiftlens.source.ResolvedType
import io.github.swiftlens.source.TypeResolver
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassKind
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaClassLikeSymbol
import org.jetbrains.kotlin.analysis.api.types.KaClassType
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFunctionType
import org.jetbrains.kotlin.analysis.api.types.KaStarTypeProjection
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.analysis.api.types.KaTypeArgumentWithVariance
import org.jetbrains.kotlin.analysis.api.types.KaTypeParameterType
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * Real types from the Kotlin plugin's Analysis API (K1 and K2 modes): what `fun x() = Foo.bar()` returns, what a
 * library typealias stands for, and which module a library class comes from. Called under the read action the
 * Swift Lens computation already holds.
 */
class AnalysisTypeResolver(private val exportedModuleDir: String) : TypeResolver {

    override fun declaredType(declaration: KtCallableDeclaration): ResolvedType? = safely {
        KotlinAnalysis.analyze<ResolvedType?>(declaration) { session ->
            // Through the symbol: `declaration.returnType` has a different signature in 2025.x.
            with(session) { ((declaration as KtDeclaration).symbol as? KaCallableSymbol)?.let { convert(it.returnType) } }?.takeUnless { it.hasUnresolved() }
        }
    }

    override fun typeOf(reference: KtTypeReference): ResolvedType? = safely {
        KotlinAnalysis.analyze<ResolvedType?>(reference) { session ->
            with(session) { convert(reference.type) }.takeUnless { it.hasUnresolved() }
        }
    }

    private fun KaSession.convert(type: KaType): ResolvedType {
        val t = type.fullyExpandedType
        val nullable = t.isMarkedNullable
        return when (t) {
            is KaFunctionType -> ResolvedType.Function(
                parameters = listOfNotNull(t.receiverType?.let { convert(it) }) + t.parameterTypes.map { convert(it) },
                returnType = convert(t.returnType),
                isSuspend = t.isSuspend,
                nullable = nullable,
            )
            is KaClassType -> {
                val symbol: KaClassLikeSymbol = t.symbol
                ResolvedType.Class(
                    fqName = t.classId.asSingleFqName().asString(),
                    arguments = t.typeArguments.map { projection ->
                        when (projection) {
                            is KaTypeArgumentWithVariance -> convert(projection.type)
                            is KaStarTypeProjection -> ResolvedType.Unknown("*")
                        }
                    },
                    nullable = nullable,
                    isInterface = (symbol as? KaClassSymbol)?.classKind == KaClassKind.INTERFACE,
                    moduleName = moduleName(symbol),
                )
            }
            is KaTypeParameterType -> ResolvedType.TypeParameter(t.name.asString(), nullable)
            is KaErrorType -> ResolvedType.Unknown(UNRESOLVED, nullable)
            else -> ResolvedType.Unknown(t.toString(), nullable)
        }
    }

    /** Code that doesn't compile, or a library that isn't synced: the source text says more than the error type. */
    private fun ResolvedType.hasUnresolved(): Boolean = when (this) {
        is ResolvedType.Class -> arguments.any { it.hasUnresolved() }
        is ResolvedType.Function -> parameters.any { it.hasUnresolved() } || returnType.hasUnresolved()
        is ResolvedType.Unknown -> text == UNRESOLVED
        is ResolvedType.TypeParameter -> false
    }

    /** Where a class is declared, as the compiler names that module; `null` for the exported module itself. */
    private fun moduleName(symbol: KaClassLikeSymbol): String? {
        val path = symbol.psi?.containingFile?.virtualFile?.path ?: return null
        return ModuleNames.fromPath(path, exportedModuleDir)
    }

    private inline fun <T> safely(block: () -> T?): T? = try {
        block()
    } catch (e: com.intellij.openapi.progress.ProcessCanceledException) {
        throw e
    } catch (e: Exception) {
        // A type the resolver can't handle shouldn't take Swift Lens down: fall back to what the source says.
        log.debug("Swift Lens couldn't resolve a type", e)
        null
    }

    private companion object {
        const val UNRESOLVED = "<unresolved>"
        val log = logger<AnalysisTypeResolver>()
    }
}

/** The compiler's name for the module a declaration's file belongs to, from where the file is. */
object ModuleNames {

    private val platformSuffix = Regex(
        "-(iosarm64|iossimulatorarm64|iosx64|macosarm64|macosx64|watchosarm64|watchossimulatorarm64|tvosarm64|tvossimulatorarm64|" +
            "metadata|commonmain|nativemain|applemain|iosmain|jvm|android|native)$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * `…/modules-2/files-2.1/io.insert-koin/koin-core-iossimulatorarm64/4.1.0/…` → `io.insert-koin:koin-core`;
     * a klib or jar named `kotlinx-coroutines-core-1.10.2-metadata.jar` → `kotlinx-coroutines-core`; a source file
     * under another Gradle module's `src/` → that module's directory name (`ui`). `null` for [exportedModuleDir]'s
     * own files, and for the standard library and Apple's frameworks, which the rules name by package.
     */
    fun fromPath(path: String, exportedModuleDir: String): String? {
        val p = path.replace('\\', '/')
        if (p.startsWith(exportedModuleDir.trimEnd('/') + "/")) return null
        Regex("/modules-2/files-2\\.1/([^/]+)/([^/]+)/").find(p)?.let { m ->
            return "${m.groupValues[1]}:${stripPlatform(m.groupValues[2])}"
        }
        // A project module's sources: …/<module>/src/<sourceSet>/kotlin/…
        Regex("/([^/]+)/src/[^/]+/kotlin/").find(p)?.let { return it.groupValues[1] }
        // A klib or jar outside Gradle's cache, possibly with a path inside it after "!/".
        val archive = p.substringBefore("!/").substringAfterLast('/')
        if (archive.endsWith(".klib") || archive.endsWith(".jar")) {
            val base = archive.substringBeforeLast('.')
            val name = Regex("^(.+?)-\\d").find(base)?.groupValues?.get(1) ?: base
            return stripPlatform(name).takeUnless { it.startsWith("kotlin-stdlib") || it == "kotlin" }
        }
        return null
    }

    private fun stripPlatform(name: String): String {
        var n = name
        while (true) {
            val stripped = n.replace(platformSuffix, "")
            if (stripped == n) return n
            n = stripped
        }
    }
}
