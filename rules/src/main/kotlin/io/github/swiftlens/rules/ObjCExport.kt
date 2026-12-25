package io.github.swiftlens.rules

/** The predicted Swift API of a module exported through Objective-C, and the problems found in it. */
data class ExportResult(val api: SwiftApi, val diagnostics: List<Diagnostic>)

/**
 * Predicts what Kotlin/Native's Objective-C export produces, as Swift sees it. Mirrors the compiler's rules for the
 * cases the plugin supports; the `groundtruth` tests compare it against real headers.
 */
object ObjCExport {

    fun export(module: KModule): ExportResult {
        val exporter = Exporter()
        module.files.forEach { exporter.file(it) }
        return ExportResult(SwiftApi(exporter.types), exporter.diagnostics)
    }

    /**
     * Swift name of a class: its `@ObjCName`, or its name, nested under its outer class (`LoadState.Failed`). Swift
     * nests one level only, and neither protocols nor generic classes can hold or be nested types; there the compiler
     * joins the names: `Outer.MiddleDeep`, `PlayerEventReady` in an interface, `BoxLabel` in `Box<T>`.
     */
    fun swiftClassName(outer: OuterClass?, name: String, objCName: String? = null, isInterface: Boolean = false): String {
        val own = objCName ?: name
        if (outer == null) return own
        val nests = outer.canNest && !isInterface && '.' !in outer.swiftName
        return if (nests) "${outer.swiftName}.$own" else outer.swiftName + own.replaceFirstChar { it.uppercaseChar() }
    }

    /** The class around a nested one; [canNest] is false for interfaces and generic classes. */
    data class OuterClass(val swiftName: String, val canNest: Boolean) {
        constructor(swiftName: String, kind: KClassKind, isGeneric: Boolean) : this(swiftName, kind != KClassKind.INTERFACE && !isGeneric)
    }

    /** Container of a file's top-level declarations: `Greeter.kt` -> `GreeterKt`. */
    fun facadeName(fileName: String): String =
        fileName.replace(Regex("[^A-Za-z0-9_]"), "_").replaceFirstChar { it.uppercaseChar() } + "Kt"

    /** Enum entries become lower camel case: `NOT_ACTIVE` -> `notActive`, `Active` -> `active`. */
    fun enumEntryName(name: String): String {
        if (name.contains('_') || name.all { !it.isLetter() || it.isUpperCase() }) {
            val parts = name.split('_').filter { it.isNotEmpty() }.map { it.lowercase() }
            return parts.first() + parts.drop(1).joinToString("") { p -> p.replaceFirstChar { it.uppercaseChar() } }
        }
        return name.replaceFirstChar { it.lowercaseChar() }
    }

    private val objCMethodFamilies = listOf("alloc", "copy", "mutableCopy", "new", "init")
    private val nsObjectNames = setOf("description", "hash", "debugDescription", "superclass", "class")

    /** Kotlin/Native renames members that would collide with Objective-C conventions or NSObject. */
    fun memberName(name: String, isProperty: Boolean, parameterCount: Int = 0): String {
        if (isProperty || parameterCount == 0) {
            if (name in nsObjectNames) return name + "_"
        }
        if (!isProperty) {
            val family = objCMethodFamilies.firstOrNull {
                name.startsWith(it) && (name.length == it.length || name[it.length].isUpperCase())
            }
            if (family != null) return "do" + name.replaceFirstChar { it.uppercaseChar() }
        }
        return name
    }
}

private class Exporter {
    val types = mutableListOf<SwiftType>()
    val diagnostics = mutableListOf<Diagnostic>()

    /** Members that extensions add to the module's own classes, by Swift class name. */
    private val extensionMembers = mutableMapOf<String, MutableList<SwiftMember>>()

    fun file(file: KFile) {
        val facade = ObjCExport.facadeName(file.name)
        val facadeMembers = Members(facade)
        file.classes.forEach { clazz(it, outer = null) }
        file.functions.filterNot { it.hidden }.forEach { fn ->
            val ownReceiver = (fn.receiver as? KType.Class)?.own
            if (ownReceiver != null) {
                val members = Members(ownReceiver.swiftName)
                function(fn, members, isStatic = false, facade = null, siblings = file.functions)
                extensionMembers.getOrPut(ownReceiver.swiftName) { mutableListOf() } += members.list
                mergeExtensions(ownReceiver.swiftName)
            } else {
                function(fn, facadeMembers, isStatic = true, facade = facade, siblings = file.functions)
            }
        }
        file.properties.filterNot { it.hidden }.forEach { prop ->
            val ownReceiver = (prop.receiver as? KType.Class)?.own
            if (ownReceiver != null) {
                val members = Members(ownReceiver.swiftName)
                property(prop, members, isStatic = false)
                extensionMembers.getOrPut(ownReceiver.swiftName) { mutableListOf() } += members.list
                mergeExtensions(ownReceiver.swiftName)
            } else {
                property(prop, facadeMembers, isStatic = true, facade = facade)
            }
        }
        if (facadeMembers.list.isNotEmpty()) types += SwiftType(facade, members = facadeMembers.list, kotlinName = file.name + ".kt")
    }

    private fun mergeExtensions(swiftName: String) {
        val index = types.indexOfFirst { it.name == swiftName }
        if (index < 0) return
        val added = extensionMembers.remove(swiftName) ?: return
        types[index] = types[index].copy(members = types[index].members + added)
    }

    private fun clazz(c: KClass, outer: ObjCExport.OuterClass?, outerType: String? = null) {
        // Value classes are not exported: they appear as `Any` wherever they are used.
        if (c.hidden || c.isValue) return
        val name = ObjCExport.swiftClassName(outer, c.name, c.objCName, c.kind == KClassKind.INTERFACE)
        val self = ObjCExport.OuterClass(name, c.kind, c.typeParameters.isNotEmpty())
        val members = Members(name)
        val selfType = name
        val isProtocol = c.kind == KClassKind.INTERFACE

        when (c.kind) {
            KClassKind.OBJECT -> {
                members.add(SwiftMember(SwiftMemberKind.INIT, "init", isStatic = true, kotlinName = c.name, source = c.source))
                members.add(SwiftMember(SwiftMemberKind.PROPERTY, "shared", type = selfType, isStatic = true, source = c.source))
            }
            KClassKind.ENUM -> {
                c.enumEntries.forEach { entry ->
                    val swift = ObjCExport.enumEntryName(entry)
                    members.add(SwiftMember(SwiftMemberKind.PROPERTY, swift, type = selfType, isStatic = true, kotlinName = entry, source = c.source))
                    if (swift != entry) {
                        report(Check.RENAMED, Severity.INFO, "Enum entry `$entry` is `$name.$swift` in Swift.", "$name.$swift", c.source)
                    }
                }
                members.add(SwiftMember(SwiftMemberKind.METHOD, "values", type = "KotlinArray<$selfType>", isStatic = true, source = c.source))
                members.add(SwiftMember(SwiftMemberKind.PROPERTY, "entries", type = "[$selfType]", isStatic = true, source = c.source))
            }
            KClassKind.CLASS -> if (!c.isSealed && !c.hasPrivateConstructor) {
                val constructors = c.constructors.ifEmpty { listOf(KConstructor(emptyList(), c.source)) }
                constructors.forEach { constructor(it, members, c, outerType.takeIf { c.isInner }) }
            }
            KClassKind.INTERFACE -> {
                if (c.typeParameters.isNotEmpty()) {
                    report(
                        Check.INTERFACE_GENERICS_ERASED, Severity.WARNING,
                        "`${c.name}<${c.typeParameters.joinToString()}>` is a protocol in Swift, and protocols have no generics: " +
                            "every `${c.typeParameters.first()}` becomes `Any?`. An abstract class keeps them.",
                        null, c.source,
                    )
                }
            }
        }

        if (c.isSealed) {
            report(
                Check.SEALED_NOT_EXHAUSTIVE, Severity.INFO,
                "Swift sees `$name` as a class hierarchy, so a `switch` over it needs a `default` case. SKIE can export it as a Swift enum.",
                null, c.source,
            )
        }

        val companion = c.nested.firstOrNull { it.isCompanion }
        // A protocol has no `companion`: Swift reaches it as `PlayerEventCompanion.shared`.
        if (companion != null && !companion.hidden && !isProtocol) {
            val companionName = ObjCExport.swiftClassName(self, companion.name, companion.objCName)
            members.add(SwiftMember(SwiftMemberKind.PROPERTY, "companion", type = companionName, isStatic = true, source = companion.source))
        }

        if (c.isData && c.kind == KClassKind.CLASS) {
            val primary = c.constructors.firstOrNull()
            if (primary != null) {
                members.add(
                    SwiftMember(
                        SwiftMemberKind.METHOD, ObjCExport.memberName("copy", isProperty = false),
                        parameters = primary.parameters.map { SwiftParameter(it.name, Types.direct(it.type)) },
                        type = selfType, kotlinName = "copy", source = c.source,
                    ),
                )
            }
        }

        c.properties.filterNot { it.hidden }.forEach { property(it, members, isStatic = false) }
        c.functions.filterNot { it.hidden }.forEach { function(it, members, isStatic = false, facade = null, siblings = c.functions) }

        types += SwiftType(name, if (isProtocol) SwiftTypeKind.PROTOCOL else SwiftTypeKind.CLASS, members.list, c.name, c.source)
        mergeExtensions(name)
        val type = if (c.typeParameters.isEmpty()) name else "$name<${c.typeParameters.joinToString(", ")}>"
        c.nested.forEach { clazz(it, outer = self, outerType = type) }
    }

    private fun constructor(k: KConstructor, members: Members, c: KClass, outerType: String?) {
        val member = SwiftMember(
            SwiftMemberKind.INIT, "init",
            // An inner class's constructor takes the outer instance first.
            parameters = listOfNotNull(outerType?.let { SwiftParameter("_", it) }) + k.parameters.map { SwiftParameter(it.name, Types.direct(it.type)) },
            kotlinName = c.name, source = k.source ?: c.source,
        )
        val added = members.add(member)
        val key = "${members.container}.${added.selector}"
        defaults(k.parameters, "${c.name}(...)", key, k.source ?: c.source, fix = null)
        // Boxed numbers are reported on the properties; a constructor repeating them is noise.
        k.parameters.forEach { typeChecks(it.type, "parameter `${it.name}`", key, k.source ?: c.source, reportBoxed = false) }
    }

    private fun function(f: KFunction, members: Members, isStatic: Boolean, facade: String?, siblings: List<KFunction>) {
        val receiverParameter = if (isStatic && f.receiver != null) listOf(SwiftParameter("_", Types.direct(f.receiver))) else emptyList()
        val parameters = receiverParameter + f.parameters.map { SwiftParameter(it.name, Types.direct(it.type)) }
        val name = f.objCName ?: ObjCExport.memberName(f.name, isProperty = false, parameterCount = parameters.size)
        val throwing = f.throwsAnnotation.isNotEmpty()
        val returns = if (f.isSuspend) Types.asyncResult(f.returnType) else Types.returnType(f.returnType)
        val member = members.add(
            SwiftMember(
                SwiftMemberKind.METHOD, name, parameters, returns,
                isStatic = isStatic, isAsync = f.isSuspend, isThrowing = throwing || f.isSuspend,
                kotlinName = f.name, source = f.source,
            ),
            alternative = f.name + ((f.parameters.lastOrNull()?.type as? KType.Class)?.simpleName ?: "2"),
        )
        val key = "${members.container}.${member.selector}"

        if (member.name != f.name && f.objCName == null) {
            report(Check.RENAMED, Severity.WARNING, "`${f.name}` is `${member.selector}` in Swift.", key, f.source)
        }
        if (facade != null) {
            report(Check.TOP_LEVEL_FACADE, Severity.INFO, "Swift calls this as `$facade.${member.selector}`.", key, f.source)
        }
        if (!hasOverloadWithoutDefaults(f, siblings)) defaults(f.parameters, f.name, key, f.source, Fix.AddOverloads(f.name))

        val uncaught = f.bodyThrows.filterNot { thrown -> f.throwsAnnotation.any { covers(it, thrown) } }.distinct()
        when {
            uncaught.isNotEmpty() -> report(
                Check.MISSING_THROWS, Severity.ERROR,
                "`${f.name}` throws ${uncaught.joinToString { "`$it`" }}, which Swift cannot catch: the iOS app crashes. " +
                    "With @Throws, Swift calls it with `try`.",
                key, f.source, Fix.AddThrows((f.throwsAnnotation + uncaught).distinct()),
            )
            f.isSuspend && !throwing -> report(
                Check.SUSPEND_ERRORS, Severity.INFO,
                "Swift gets `async throws`, but only CancellationException becomes a Swift error; any other exception crashes the app.",
                key, f.source,
            )
        }

        f.receiver?.let { typeChecks(it, "the receiver of `${f.name}`", key, f.source) }
        f.parameters.forEach { typeChecks(it.type, "parameter `${it.name}`", key, f.source) }
        typeChecks(f.returnType, "the return type of `${f.name}`", key, f.source)
    }

    private fun property(p: KProperty, members: Members, isStatic: Boolean, facade: String? = null) {
        val name = p.objCName ?: ObjCExport.memberName(p.name, isProperty = true)
        val member = members.add(
            SwiftMember(
                SwiftMemberKind.PROPERTY, name, type = Types.direct(p.type),
                isStatic = isStatic, isReadOnly = !p.mutable, kotlinName = p.name, source = p.source,
            ),
        )
        val key = "${members.container}.${member.selector}"
        if (member.name != p.name && p.objCName == null) {
            report(Check.RENAMED, Severity.WARNING, "`${p.name}` is `${member.name}` in Swift.", key, p.source)
        }
        if (facade != null) {
            report(Check.TOP_LEVEL_FACADE, Severity.INFO, "Swift reads this as `$facade.${member.name}`.", key, p.source)
        }
        typeChecks(p.type, "`${p.name}`", key, p.source)
    }

    /** Swift can already leave the defaults out: an overload takes only the parameters before them. */
    private fun hasOverloadWithoutDefaults(f: KFunction, siblings: List<KFunction>): Boolean {
        val required = f.parameters.takeWhile { !it.hasDefault }
        if (f.parameters.drop(required.size).any { !it.hasDefault }) return false
        return siblings.any { other ->
            other !== f && !other.hidden && other.name == f.name && other.receiver == f.receiver &&
                other.parameters.map { it.name to it.type } == required.map { it.name to it.type }
        }
    }

    private fun defaults(parameters: List<KParameter>, what: String, key: String, source: SourceRef?, fix: Fix?) {
        val defaulted = parameters.filter { it.hasDefault }
        if (defaulted.isEmpty()) return
        report(
            Check.DEFAULT_ARGUMENTS_LOST, Severity.WARNING,
            "Swift must pass ${defaulted.joinToString { "`${it.name}`" }} to `$what`: default values don't exist in Swift.",
            key, source, fix,
        )
    }

    /** [what] names the declaration in messages: "`balance`", "parameter `id`", "the return type of `load`". */
    private fun typeChecks(type: KType, what: String, key: String, source: SourceRef?, reportBoxed: Boolean = true) {
        Types.walk(type) { t, insideCollection ->
            if (t !is KType.Class) return@walk
            when {
                t.own?.isValue == true -> report(
                    Check.VALUE_CLASS_ERASED, Severity.WARNING,
                    "$what: value class `${t.simpleName}` is `Any` in Swift, so iOS loses its type and has to cast.", key, source,
                )
                t.fqName == "kotlin.Result" -> report(
                    Check.VALUE_CLASS_ERASED, Severity.WARNING,
                    "$what: `Result` is a value class, so Swift gets `Any?`. Return a sealed class (Success/Failure) or use @Throws.", key, source,
                )
                t.fqName in Types.listLike && t.arguments.any { it.nullable } -> report(
                    Check.NULLABLE_ELEMENTS_ERASED, Severity.INFO,
                    "$what: Objective-C collections cannot hold nil, so a `${t.simpleName}` with nullable elements loses its element type in Swift.",
                    key, source,
                )
                reportBoxed && t.nullable && !insideCollection && t.fqName in Types.boxes -> {
                    val box = Types.boxes.getValue(t.fqName)
                    report(
                        Check.BOXED_PRIMITIVE, Severity.INFO,
                        "$what is `${t.simpleName}?`, which Swift sees as `$box?`: read it with `?.${Types.numberAccessor(t.fqName)}`, " +
                            "create one with `$box(value: ...)`.",
                        key, source,
                    )
                }
            }
        }
    }

    private fun report(check: Check, severity: Severity, message: String, key: String?, source: SourceRef?, fix: Fix? = null) {
        val diagnostic = Diagnostic(check, severity, message, key, source, fix)
        if (diagnostic !in diagnostics) diagnostics += diagnostic
    }

    private fun covers(declared: String, thrown: String): Boolean {
        val d = declared.substringAfterLast('.')
        val t = thrown.substringAfterLast('.')
        return d == t || d == "Throwable" || (d == "Exception" && t != "Error") ||
            (d == "RuntimeException" && t in Types.runtimeExceptions) ||
            (d == "IllegalStateException" && t == "IllegalStateException")
    }

    /** A container's members; a selector already taken gets a trailing underscore, as the compiler does. */
    inner class Members(val container: String) {
        val list = mutableListOf<SwiftMember>()

        /** [alternative] is the name suggested for the declaration that loses a clash, e.g. `saveLong`. */
        fun add(member: SwiftMember, alternative: String? = null): SwiftMember {
            var m = member
            if (list.any { it.selector == m.selector && it.isStatic == m.isStatic && m.kind != SwiftMemberKind.INIT }) {
                m = if (m.parameters.isEmpty()) m.copy(name = m.name + "_")
                else m.copy(parameters = m.parameters.dropLast(1) + m.parameters.last().let { it.copy(label = it.label + "_") })
                report(
                    Check.NAME_CLASH, Severity.WARNING,
                    "`${member.selector}` already exists in `$container`, so this one is `${m.selector}` in Swift.",
                    "$container.${m.selector}", m.source, Fix.AddObjCName(alternative ?: ((m.kotlinName ?: m.name) + "2")),
                )
            }
            list += m
            return m
        }
    }
}

/** Kotlin type -> Swift type text, following Kotlin/Native's Objective-C mapping. */
internal object Types {
    private val primitives = mapOf(
        "kotlin.Boolean" to "Bool", "kotlin.Byte" to "Int8", "kotlin.Short" to "Int16", "kotlin.Int" to "Int32",
        "kotlin.Long" to "Int64", "kotlin.Float" to "Float", "kotlin.Double" to "Double", "kotlin.Char" to "UInt16",
        "kotlin.UByte" to "UInt8", "kotlin.UShort" to "UInt16", "kotlin.UInt" to "UInt32", "kotlin.ULong" to "UInt64",
    )
    val boxes = mapOf(
        "kotlin.Boolean" to "KotlinBoolean", "kotlin.Byte" to "KotlinByte", "kotlin.Short" to "KotlinShort",
        "kotlin.Int" to "KotlinInt", "kotlin.Long" to "KotlinLong", "kotlin.Float" to "KotlinFloat",
        "kotlin.Double" to "KotlinDouble", "kotlin.UByte" to "KotlinUByte", "kotlin.UShort" to "KotlinUShort",
        "kotlin.UInt" to "KotlinUInt", "kotlin.ULong" to "KotlinULong",
    )
    /** The NSNumber property that reads a boxed Kotlin number in Swift. */
    fun numberAccessor(fqName: String): String = when (fqName) {
        "kotlin.Boolean" -> "boolValue"
        "kotlin.Byte" -> "int8Value"
        "kotlin.Short" -> "int16Value"
        "kotlin.Int" -> "int32Value"
        "kotlin.Long" -> "int64Value"
        "kotlin.Float" -> "floatValue"
        "kotlin.Double" -> "doubleValue"
        "kotlin.UByte" -> "uint8Value"
        "kotlin.UShort" -> "uint16Value"
        "kotlin.UInt" -> "uint32Value"
        "kotlin.ULong" -> "uint64Value"
        else -> "value"
    }

    val listLike = setOf("kotlin.collections.List", "kotlin.collections.Set", "kotlin.collections.Map")
    val runtimeExceptions = setOf(
        "RuntimeException", "IllegalArgumentException", "IllegalStateException", "IndexOutOfBoundsException",
        "NoSuchElementException", "UnsupportedOperationException", "NumberFormatException", "NullPointerException",
        "ArithmeticException", "ClassCastException", "ConcurrentModificationException",
    )

    /** A parameter, property or non-Unit return type. */
    fun direct(t: KType): String = when (t) {
        is KType.Class -> {
            val primitive = primitives[t.fqName]
            when {
                primitive != null && !t.nullable -> primitive
                t.fqName == "kotlin.Char" -> if (t.nullable) "Any?" else "UInt16"
                else -> obj(t, optional = true)
            }
        }
        else -> obj(t, optional = true)
    }

    /** A return type: `Unit` is no return value. */
    fun returnType(t: KType): String? =
        if (t is KType.Class && t.fqName == "kotlin.Unit" && !t.nullable) null else direct(t)

    /** What `async` returns: the completion handler's value, boxed and never optional unless the Kotlin type is. */
    fun asyncResult(t: KType): String? {
        if (t is KType.Class && t.fqName == "kotlin.Unit" && !t.nullable) return null
        return obj(t, optional = true)
    }

    /** An object type: generic argument, block parameter or boxed value. With [optional], nullability is kept. */
    fun obj(t: KType, optional: Boolean): String {
        val base = when (t) {
            is KType.Class -> classType(t)
            is KType.Function -> {
                if (t.isSuspend) "any KotlinSuspendFunction${t.parameters.size}"
                else {
                    val params = t.parameters.joinToString(", ") { obj(it, optional = true) }
                    val ret = if (t.returnType is KType.Class && t.returnType.fqName == "kotlin.Unit" && !t.returnType.nullable) "Void"
                    else obj(t.returnType, optional = true)
                    "($params) -> $ret"
                }
            }
            is KType.TypeParameter -> when {
                !t.ofClass -> if (t.hasNonNullBound && !t.nullable) "Any" else return if (optional) "Any?" else "Any"
                t.hasNonNullBound && !t.nullable -> t.name
                else -> return if (optional) "${t.name}?" else t.name
            }
            is KType.Unknown -> t.text.removeSuffix("?").ifEmpty { "<unknown>" }
        }
        if (t is KType.Class && t.fqName == "kotlin.Result") return if (optional) "Any?" else "Any"
        if (!t.nullable || !optional) return base
        return when {
            t is KType.Function -> "($base)?"
            base.startsWith("any ") -> "($base)?"
            else -> "$base?"
        }
    }

    /** A generic argument of an Objective-C collection: nullable elements cannot be expressed and become `Any`. */
    private fun element(t: KType): String = if (t.nullable) "Any" else obj(t, optional = false)

    private fun classType(t: KType.Class): String {
        t.own?.let { own ->
            return when {
                own.isValue -> "Any"
                own.kind == KClassKind.INTERFACE -> "any ${own.swiftName}"
                t.arguments.isNotEmpty() -> "${own.swiftName}<${t.arguments.joinToString(", ") { obj(it, optional = false) }}>"
                else -> own.swiftName
            }
        }
        boxes[t.fqName]?.let { return it }
        val args = t.arguments
        return when (t.fqName) {
            "kotlin.String" -> "String"
            "kotlin.Any" -> "Any"
            "kotlin.Char" -> "Any"
            "kotlin.Unit" -> "KotlinUnit"
            "kotlin.Nothing" -> "KotlinNothing"
            "kotlin.collections.List", "kotlin.collections.Collection", "kotlin.collections.Iterable" ->
                "[${args.firstOrNull()?.let(::element) ?: "Any"}]"
            "kotlin.collections.Set" -> "Set<${args.firstOrNull()?.let(::element) ?: "AnyHashable"}>"
            "kotlin.collections.Map" -> "[${args.getOrNull(0)?.let(::element) ?: "AnyHashable"}: ${args.getOrNull(1)?.let(::element) ?: "Any"}]"
            "kotlin.collections.MutableList" -> "NSMutableArray"
            "kotlin.collections.MutableSet" -> "KotlinMutableSet<${args.firstOrNull()?.let(::element) ?: "AnyHashable"}>"
            "kotlin.collections.MutableMap" ->
                "KotlinMutableDictionary<${args.getOrNull(0)?.let(::element) ?: "AnyHashable"}, ${args.getOrNull(1)?.let(::element) ?: "Any"}>"
            "kotlin.Array" -> "KotlinArray<${args.firstOrNull()?.let { obj(it, optional = false) } ?: "AnyObject"}>"
            else -> {
                val simple = t.simpleName
                val library = t.library
                val prefixed = when {
                    t.fqName.startsWith("kotlin.") -> "Kotlin$simple"
                    // Apple's frameworks keep their Objective-C names: UIViewController, NSData.
                    t.fqName.startsWith("platform.") -> simple
                    library?.moduleName != null -> modulePrefix(library.moduleName) + simple
                    else -> simple
                }
                val generic = if (args.isEmpty()) prefixed else "$prefixed<${args.joinToString(", ") { obj(it, optional = false) }}>"
                if (library?.isInterface == true) "any $generic" else generic
            }
        }
    }

    /**
     * The prefix the compiler gives classes of a module that isn't exported into the framework: the module's name
     * after its group, as an identifier, capitalized. `io.insert-koin:koin-core` → `Koin_core`,
     * `org.jetbrains.kotlinx:kotlinx-coroutines-core` → `Kotlinx_coroutines_core`, a Gradle module `ui` → `Ui`.
     */
    fun modulePrefix(moduleName: String): String {
        val name = moduleName.substringAfterLast(':')
        val identifier = name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
        return identifier.replaceFirstChar { it.uppercaseChar() }
    }

    /** Visits [t] and its type arguments; the flag says whether the type sits inside a collection's arguments. */
    fun walk(t: KType, insideCollection: Boolean = false, visit: (KType, Boolean) -> Unit) {
        visit(t, insideCollection)
        when (t) {
            is KType.Class -> t.arguments.forEach { walk(it, true, visit) }
            is KType.Function -> {
                t.parameters.forEach { walk(it, true, visit) }
                walk(t.returnType, true, visit)
            }
            else -> Unit
        }
    }
}
