package io.github.swiftlens.source

import io.github.swiftlens.rules.KClass
import io.github.swiftlens.rules.KClassKind
import io.github.swiftlens.rules.KConstructor
import io.github.swiftlens.rules.KFile
import io.github.swiftlens.rules.KFunction
import io.github.swiftlens.rules.KModule
import io.github.swiftlens.rules.KParameter
import io.github.swiftlens.rules.KProperty
import io.github.swiftlens.rules.KType
import io.github.swiftlens.rules.LibraryClass
import io.github.swiftlens.rules.ObjCExport
import io.github.swiftlens.rules.OwnClass
import io.github.swiftlens.rules.SourceRef
import io.github.swiftlens.rules.withNullable
import org.jetbrains.kotlin.lexer.KtModifierKeywordToken
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotated
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassLiteralExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionType
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtModifierListOwner
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtNullableType
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtUserType

/**
 * Builds the rules model from Kotlin PSI, syntactically: types are resolved from what is written (own classes,
 * imports, Kotlin's default imports). Works on the IDE's PSI and on a standalone compiler environment alike.
 */
object KotlinSource {

    fun module(files: List<KtFile>, resolver: TypeResolver = TypeResolver.None): KModule {
        val index = OwnClassIndex(files)
        return KModule(files.map { FileConverter(it, index, resolver).convert() })
    }

    /** True for declarations that end up in the framework: public, not `actual` (its `expect` is exported). */
    fun isExported(declaration: KtModifierListOwner): Boolean =
        !declaration.has(KtTokens.PRIVATE_KEYWORD) && !declaration.has(KtTokens.INTERNAL_KEYWORD) &&
            !declaration.has(KtTokens.PROTECTED_KEYWORD) && !declaration.has(KtTokens.ACTUAL_KEYWORD)
}

private fun KtModifierListOwner.has(token: KtModifierKeywordToken) = hasModifier(token)

/** The module's own classes by simple and nested name (`Loaded`, `LoadState.Loaded`). */
private class OwnClassIndex(files: List<KtFile>) {
    val byName = mutableMapOf<String, Pair<String, OwnClass>>() // name -> (fqName, own)

    /** Names more than one class has (`Error` in two sealed classes): only a resolver can tell which is meant. */
    val ambiguous = mutableSetOf<String>()

    /** The module's own typealiases without type parameters, by name and qualified name. */
    val aliases = mutableMapOf<String, KtTypeReference>()

    init {
        files.forEach { file ->
            val pkg = file.packageFqName.asString()
            fun visit(c: KtClassOrObject, outerKotlin: String?, outerSwift: ObjCExport.OuterClass?) {
                if (!KotlinSource.isExported(c)) return
                val kotlinName = c.name ?: if (c is KtObjectDeclaration && c.isCompanion()) "Companion" else return
                val swift = ObjCExport.swiftClassName(outerSwift, kotlinName, objCName(c), kindOf(c) == KClassKind.INTERFACE)
                val nested = if (outerKotlin == null) kotlinName else "$outerKotlin.$kotlinName"
                val own = OwnClass(swift, kindOf(c), isValue(c))
                val fq = if (pkg.isEmpty()) nested else "$pkg.$nested"
                // `Outer.Middle.Deep` can be written `Deep`, `Middle.Deep` or in full.
                generateSequence(nested) { n -> n.substringAfter('.', "").ifEmpty { null } }.forEach { written ->
                    val first = byName.putIfAbsent(written, fq to own)
                    if (first != null && first.first != fq) ambiguous += written
                }
                byName[fq] = fq to own
                val self = ObjCExport.OuterClass(swift, kindOf(c), c is KtClass && c.typeParameters.isNotEmpty())
                c.declarations.filterIsInstance<KtClassOrObject>().filterNot { it is KtEnumEntry }.forEach { visit(it, nested, self) }
            }
            file.declarations.filterIsInstance<KtClassOrObject>().forEach { visit(it, null, null) }
            file.declarations.filterIsInstance<KtTypeAlias>().filter { it.typeParameters.isEmpty() }.forEach { alias ->
                val name = alias.name ?: return@forEach
                val target = alias.getTypeReference() ?: return@forEach
                aliases[if (pkg.isEmpty()) name else "$pkg.$name"] = target
            }
        }
    }
}

private fun kindOf(c: KtClassOrObject): KClassKind = when {
    c is KtObjectDeclaration -> KClassKind.OBJECT
    c is KtClass && c.isInterface() -> KClassKind.INTERFACE
    c is KtClass && c.isEnum() -> KClassKind.ENUM
    else -> KClassKind.CLASS
}

private fun isValue(c: KtClassOrObject) = c.hasModifier(KtTokens.VALUE_KEYWORD) || c.hasModifier(KtTokens.INLINE_KEYWORD)

private fun annotation(owner: KtAnnotated, name: String) = owner.annotationEntries.firstOrNull { it.shortName?.asString() == name }

/** `@ObjCName("x")`, `@ObjCName(swiftName = "x")` -> the Swift name. */
private fun objCName(owner: KtAnnotated): String? {
    val entry = annotation(owner, "ObjCName") ?: return null
    val arguments = entry.valueArguments
    val named = arguments.firstOrNull { it.getArgumentName()?.asName?.asString() == "swiftName" }
        ?: arguments.firstOrNull { it.getArgumentName() == null }
        ?: arguments.firstOrNull { it.getArgumentName()?.asName?.asString() == "name" }
    return (named?.getArgumentExpression() as? KtStringTemplateExpression)?.entries?.joinToString("") { it.text }
}

private fun isHidden(owner: KtAnnotated): Boolean {
    if (annotation(owner, "HiddenFromObjC") != null) return true
    // The Compose compiler hides every @Composable function and property from Objective-C (and so Swift).
    if (annotation(owner, "Composable") != null) return true
    val deprecated = annotation(owner, "Deprecated") ?: return false
    return deprecated.valueArguments.any { it.getArgumentExpression()?.text?.endsWith("HIDDEN") == true }
}

private class FileConverter(private val file: KtFile, private val index: OwnClassIndex, private val resolver: TypeResolver) {
    private val imports: Map<String, String> = file.importDirectives.mapNotNull { directive ->
        val fq = directive.importedFqName?.asString() ?: return@mapNotNull null
        (directive.aliasName ?: fq.substringAfterLast('.')) to fq
    }.toMap()
    private val pkg = file.packageFqName.asString()

    fun convert(): KFile {
        val declarations = file.declarations.filterIsInstance<KtModifierListOwner>().filter { KotlinSource.isExported(it) }
        return KFile(
            name = file.name.removeSuffix(".kt"),
            classes = declarations.filterIsInstance<KtClassOrObject>().mapNotNull { clazz(it, Scope.EMPTY) },
            functions = declarations.filterIsInstance<KtNamedFunction>().map { function(it, Scope.EMPTY) },
            properties = declarations.filterIsInstance<KtProperty>().map { property(it, Scope.EMPTY) },
        )
    }

    /** Type parameters visible at a point; class ones stay generic in Objective-C, others are erased. */
    data class Scope(val typeParameters: Map<String, KType.TypeParameter>) {
        fun with(owner: KtTypeParameterListOwner, ofClass: Boolean) = Scope(
            typeParameters + owner.typeParameters.mapNotNull { p ->
                val name = p.name ?: return@mapNotNull null
                val bound = p.extendsBound?.text?.trim()
                name to KType.TypeParameter(name, ofClass = ofClass, hasNonNullBound = bound != null && !bound.endsWith("?"))
            },
        )

        companion object {
            val EMPTY = Scope(emptyMap())
        }
    }

    private fun source(declaration: KtDeclaration) =
        SourceRef(file.virtualFilePath(), (declaration as? org.jetbrains.kotlin.psi.KtNamedDeclaration)?.nameIdentifier?.textOffset ?: declaration.textOffset)

    private fun clazz(c: KtClassOrObject, outer: Scope): KClass? {
        val kind = kindOf(c)
        val isCompanion = c is KtObjectDeclaration && c.isCompanion()
        val name = c.name ?: if (isCompanion) "Companion" else return null
        val scope = if (c is KtClass) outer.with(c, ofClass = kind != KClassKind.INTERFACE) else outer
        val body = c.declarations.filterIsInstance<KtModifierListOwner>().filter { KotlinSource.isExported(it) }

        val primary = c.primaryConstructor
        val constructors = buildList {
            if (primary != null && KotlinSource.isExported(primary)) add(KConstructor(primary.valueParameters.map { parameter(it, scope) }, source(c)))
            c.secondaryConstructors.filter { KotlinSource.isExported(it) }.forEach { add(KConstructor(it.valueParameters.map { p -> parameter(p, scope) }, source(it))) }
        }
        val constructorProperties = c.primaryConstructorParameters
            .filter { it.hasValOrVar() && KotlinSource.isExported(it) }
            .map { p ->
                KProperty(p.name ?: "_", type(p.typeReference, scope), mutable = p.isMutable, objCName = objCName(p), hidden = isHidden(p), source = source(p))
            }

        return KClass(
            name = name,
            kind = kind,
            isSealed = c.hasModifier(KtTokens.SEALED_KEYWORD),
            isAbstract = c.hasModifier(KtTokens.ABSTRACT_KEYWORD),
            isData = c.hasModifier(KtTokens.DATA_KEYWORD),
            isValue = isValue(c),
            isCompanion = isCompanion,
            isInner = c.hasModifier(KtTokens.INNER_KEYWORD),
            typeParameters = (c as? KtClass)?.typeParameters?.mapNotNull { it.name }.orEmpty(),
            constructors = constructors,
            hasPrivateConstructor = primary != null && !KotlinSource.isExported(primary) && constructors.isEmpty(),
            functions = body.filterIsInstance<KtNamedFunction>().map { function(it, scope) },
            properties = constructorProperties + body.filterIsInstance<KtProperty>().map { property(it, scope) },
            nested = body.filterIsInstance<KtClassOrObject>().filterNot { it is KtEnumEntry }.mapNotNull { clazz(it, scope) },
            enumEntries = c.declarations.filterIsInstance<KtEnumEntry>().mapNotNull { it.name },
            objCName = objCName(c),
            hidden = isHidden(c),
            source = source(c),
        )
    }

    private fun parameter(p: KtParameter, scope: Scope) =
        KParameter(p.name ?: "_", type(p.typeReference, scope), p.hasDefaultValue())

    private fun function(f: KtNamedFunction, outer: Scope): KFunction {
        val scope = outer.with(f, ofClass = false)
        val declared = f.typeReference
        val returnType = when {
            declared != null -> type(declared, scope)
            f.hasBlockBody() -> KType.Class("kotlin.Unit")
            else -> resolver.declaredType(f)?.let { kotlinType(it, scope) } ?: infer(f.bodyExpression, scope)
        }
        return KFunction(
            name = f.name ?: "_",
            parameters = f.valueParameters.map { parameter(it, scope) },
            returnType = returnType,
            isSuspend = f.hasModifier(KtTokens.SUSPEND_KEYWORD),
            throwsAnnotation = throwsAnnotation(f),
            bodyThrows = bodyThrows(f.bodyExpression),
            receiver = f.receiverTypeReference?.let { type(it, scope) },
            typeParameters = f.typeParameters.mapNotNull { it.name },
            isOverride = f.hasModifier(KtTokens.OVERRIDE_KEYWORD),
            objCName = objCName(f),
            hidden = isHidden(f),
            returnTypeInferred = declared == null && !f.hasBlockBody() && returnType is KType.Unknown,
            source = source(f),
        )
    }

    private fun property(p: KtProperty, outer: Scope): KProperty {
        val scope = outer.with(p, ofClass = false)
        val privateSetter = p.setter?.hasModifier(KtTokens.PRIVATE_KEYWORD) == true
        return KProperty(
            name = p.name ?: "_",
            type = p.typeReference?.let { type(it, scope) }
                ?: resolver.declaredType(p)?.let { kotlinType(it, scope) }
                ?: infer(p.initializer ?: p.getter?.bodyExpression, scope),
            mutable = p.isVar && !privateSetter,
            receiver = p.receiverTypeReference?.let { type(it, scope) },
            objCName = objCName(p),
            hidden = isHidden(p),
            source = source(p),
        )
    }

    private fun throwsAnnotation(f: KtNamedFunction): List<String> {
        val entry = annotation(f, "Throws") ?: return emptyList()
        return entry.valueArguments.mapNotNull { (it.getArgumentExpression() as? KtClassLiteralExpression)?.receiverExpression?.text?.substringAfterLast('.') }
    }

    /** Exceptions thrown directly in a body, outside lambdas, local functions and try/catch. */
    private fun bodyThrows(body: KtExpression?): List<String> {
        body ?: return emptyList()
        val thrown = mutableListOf<String>()
        body.accept(object : KtTreeVisitorVoid() {
            override fun visitLambdaExpression(lambdaExpression: KtLambdaExpression) = Unit
            override fun visitNamedFunction(function: KtNamedFunction) = Unit
            override fun visitTryExpression(expression: KtTryExpression) {
                if (expression.catchClauses.isEmpty()) super.visitTryExpression(expression)
                else {
                    expression.catchClauses.forEach { it.catchBody?.accept(this) }
                    expression.finallyBlock?.accept(this)
                }
            }

            override fun visitThrowExpression(expression: KtThrowExpression) {
                val e = expression.thrownExpression
                thrown += ((e as? KtCallExpression)?.calleeExpression?.text ?: e?.text?.substringBefore('(')?.substringAfterLast('.'))
                    ?.takeIf { it.firstOrNull()?.isUpperCase() == true } ?: "Throwable"
                super.visitThrowExpression(expression)
            }

            override fun visitCallExpression(expression: KtCallExpression) {
                when (expression.calleeExpression?.text) {
                    "error", "check", "checkNotNull" -> thrown += "IllegalStateException"
                    "require", "requireNotNull" -> thrown += "IllegalArgumentException"
                    "TODO" -> thrown += "NotImplementedError"
                }
                super.visitCallExpression(expression)
            }
        })
        return thrown.distinct()
    }

    /** Return types that are not written: the obvious cases only, otherwise unknown. */
    private fun infer(e: KtExpression?, scope: Scope): KType = when (e) {
        null -> KType.Unknown("?")
        is KtStringTemplateExpression -> KType.Class("kotlin.String")
        is KtParenthesizedExpression -> infer(e.expression, scope)
        is KtIfExpression -> infer(e.then, scope)
        is KtConstantExpression -> when {
            e.text == "true" || e.text == "false" -> KType.Class("kotlin.Boolean")
            e.text == "null" -> KType.Unknown("Nothing?", nullable = true)
            e.text.endsWith("L") -> KType.Class("kotlin.Long")
            e.text.endsWith("f") || e.text.endsWith("F") -> KType.Class("kotlin.Float")
            e.text.contains('.') -> KType.Class("kotlin.Double")
            e.text.startsWith("'") -> KType.Class("kotlin.Char")
            else -> KType.Class("kotlin.Int")
        }
        is KtCallExpression -> {
            val callee = e.calleeExpression?.text.orEmpty()
            if (callee.firstOrNull()?.isUpperCase() == true) resolve(callee, emptyList(), nullable = false, scope)
            else KType.Unknown("?")
        }
        is KtNameReferenceExpression -> if (e.text == "Unit") KType.Class("kotlin.Unit") else KType.Unknown("?")
        else -> KType.Unknown("?")
    }

    fun type(ref: KtTypeReference?, scope: Scope): KType {
        ref ?: return KType.Unknown("?")
        val suspend = ref.modifierList?.hasModifier(KtTokens.SUSPEND_KEYWORD) == true
        var element = ref.typeElement
        var nullable = false
        while (element is KtNullableType) {
            nullable = true
            element = element.innerType
        }
        return when (element) {
            is KtFunctionType -> KType.Function(
                parameters = listOfNotNull(element.receiverTypeReference?.let { type(it, scope) }) +
                    element.parameters.map { type(it.typeReference, scope) },
                returnType = type(element.returnTypeReference, scope),
                isSuspend = suspend,
                nullable = nullable,
            )
            is KtUserType -> {
                val name = generateSequence(element) { it.qualifier }.toList().reversed().joinToString(".") { it.referencedName.orEmpty() }
                val arguments = element.typeArguments.map { a -> a.typeReference?.let { type(it, scope) } ?: KType.Unknown("*") }
                if (name in index.ambiguous) resolver.typeOf(ref)?.let { return kotlinType(it, scope) }
                val written = resolve(name, arguments, nullable, scope)
                if (written is KType.Class && written.own == null) {
                    // An own typealias is what it stands for: `OnLoaded` -> `() -> Unit`.
                    index.aliases[written.fqName]?.takeIf { it !== ref }?.let { target ->
                        val expanded = resolver.typeOf(ref)?.let { kotlinType(it, scope) } ?: type(target, Scope.EMPTY)
                        return expanded.withNullable(nullable || expanded.nullable)
                    }
                }
                // A library class or typealias: the resolver knows its module, its kind and what an alias stands for.
                if (written is KType.Class && written.own == null && !written.fqName.startsWith("kotlin.")) {
                    resolver.typeOf(ref)?.let { return kotlinType(it, scope) }
                }
                written
            }
            else -> KType.Unknown(ref.text, nullable)
        }
    }

    /** A resolver's type in the rules' terms: the module's own classes get their Swift names from the index. */
    private fun kotlinType(t: ResolvedType, scope: Scope): KType = when (t) {
        is ResolvedType.Class -> {
            val arguments = t.arguments.map { kotlinType(it, scope) }
            val own = index.byName[t.fqName]?.second
            when {
                own != null -> KType.Class(t.fqName, arguments, t.nullable, own)
                t.fqName.startsWith("kotlin.") || t.fqName.startsWith("platform.") -> KType.Class(t.fqName, arguments, t.nullable)
                else -> KType.Class(t.fqName, arguments, t.nullable, library = LibraryClass(t.moduleName, t.isInterface))
            }
        }
        is ResolvedType.Function -> KType.Function(t.parameters.map { kotlinType(it, scope) }, kotlinType(t.returnType, scope), t.isSuspend, t.nullable)
        is ResolvedType.TypeParameter -> scope.typeParameters[t.name]?.copy(nullable = t.nullable) ?: KType.TypeParameter(t.name, t.nullable, ofClass = false)
        is ResolvedType.Unknown -> KType.Unknown(t.text, t.nullable)
    }

    private fun resolve(name: String, arguments: List<KType>, nullable: Boolean, scope: Scope): KType {
        scope.typeParameters[name]?.let { return it.copy(nullable = nullable) }
        val first = name.substringBefore('.')
        // An import wins over an own class that happens to share the simple name.
        if (first !in imports) index.byName[name]?.let { (fq, own) -> return KType.Class(fq, arguments, nullable, own) }
        val fq = imports[first]?.let { it + name.removePrefix(first) }
            ?: DefaultImports.fqName(name)
            ?: if (pkg.isEmpty()) name else "$pkg.$name"
        index.byName[fq]?.let { (_, own) -> return KType.Class(fq, arguments, nullable, own) }
        return KType.Class(fq, arguments, nullable)
    }
}

private fun KtFile.virtualFilePath(): String = virtualFile?.path ?: name

/** Kotlin's default imports that matter for export. */
private object DefaultImports {
    private val kotlin = setOf(
        "Any", "Nothing", "Unit", "String", "CharSequence", "Boolean", "Char", "Byte", "Short", "Int", "Long", "Float",
        "Double", "UByte", "UShort", "UInt", "ULong", "Number", "Array", "ByteArray", "ShortArray", "IntArray",
        "LongArray", "FloatArray", "DoubleArray", "BooleanArray", "CharArray", "Result", "Pair", "Triple",
        "Throwable", "Exception", "Error", "RuntimeException", "IllegalArgumentException", "IllegalStateException",
        "IndexOutOfBoundsException", "NoSuchElementException", "UnsupportedOperationException", "NumberFormatException",
        "NullPointerException", "ArithmeticException", "ClassCastException", "Comparable", "Enum", "Lazy",
    )
    private val collections = setOf(
        "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap", "Collection", "MutableCollection",
        "Iterable", "MutableIterable", "Iterator", "ArrayList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet",
    )

    fun fqName(name: String): String? = when (name) {
        in kotlin -> "kotlin.$name"
        in collections -> "kotlin.collections.$name"
        else -> null
    }
}
