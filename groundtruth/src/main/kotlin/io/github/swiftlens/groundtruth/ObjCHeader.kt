package io.github.swiftlens.groundtruth

import io.github.swiftlens.rules.SwiftApi
import io.github.swiftlens.rules.SwiftMember
import io.github.swiftlens.rules.SwiftMemberKind
import io.github.swiftlens.rules.SwiftParameter
import io.github.swiftlens.rules.SwiftType
import io.github.swiftlens.rules.SwiftTypeKind

/**
 * Reads a Kotlin/Native framework header (`Shared.framework/Headers/Shared.h`) into the Swift API it imports as.
 * Kotlin/Native puts `swift_name` on every declaration, so names come straight from the header; types are converted
 * the way Swift imports Objective-C.
 */
object ObjCHeader {

    /** Members every exported class has that say nothing about the module's API. */
    private val noise = setOf("isEqual(_:)", "hash()", "description()")

    fun parse(header: String, includeRuntime: Boolean = false): SwiftApi {
        val text = header.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val names = typeNames(lines)
        val converter = TypeConverter(names)

        val types = linkedMapOf<String, SwiftType>()
        var pendingSwiftName: String? = null
        var current: SwiftType? = null

        for (line in lines) {
            when {
                line.startsWith("__attribute__((swift_name(") -> pendingSwiftName = swiftName(line)
                line.startsWith("__attribute__") -> Unit
                line.startsWith("@interface ") || (line.startsWith("@protocol ") && !line.endsWith(";")) -> {
                    val isProtocol = line.startsWith("@protocol")
                    val objCName = line.removePrefix("@interface ").removePrefix("@protocol ").takeWhile { it.isLetterOrDigit() || it == '_' }
                    val swift = names[objCName]?.swift ?: pendingSwiftName
                    pendingSwiftName = null
                    // Categories on Foundation classes (NSError's kotlinException) are not part of the module.
                    if (swift == null) continue
                    current = types.getOrPut(swift) { SwiftType(swift, if (isProtocol) SwiftTypeKind.PROTOCOL else SwiftTypeKind.CLASS) }
                    pendingSwiftName = null
                }
                line.startsWith("@end") -> {
                    current?.let { types[it.name] = it }
                    current = null
                }
                current != null && (line.startsWith("-") || line.startsWith("+")) -> {
                    method(line, converter)?.let { m -> if (m.selector !in noise) current = current!!.copy(members = current!!.members + m) }
                }
                current != null && line.startsWith("@property") -> {
                    property(line, converter)?.let { p -> current = current!!.copy(members = current!!.members + p) }
                }
            }
        }
        return SwiftApi(
            types.values.filter { includeRuntime || !(it.name.startsWith("Kotlin") || it.name == "KotlinBase") }.toList(),
        )
    }

    data class TypeName(val swift: String, val isProtocol: Boolean)

    /** Objective-C class/protocol name -> its Swift name, from the `swift_name` before each declaration. */
    private fun typeNames(lines: List<String>): Map<String, TypeName> {
        val map = mutableMapOf<String, TypeName>()
        var pending: String? = null
        for (line in lines) {
            if (line.startsWith("__attribute__((swift_name(")) pending = swiftName(line)
            else if (line.startsWith("@interface ") || (line.startsWith("@protocol ") && !line.endsWith(";"))) {
                val isProtocol = line.startsWith("@protocol")
                val objCName = line.removePrefix("@interface ").removePrefix("@protocol ").takeWhile { it.isLetterOrDigit() || it == '_' }
                if (pending != null && objCName !in map) map[objCName] = TypeName(pending, isProtocol)
                pending = null
            } else if (!line.startsWith("__attribute__")) pending = null
        }
        return map
    }

    private fun swiftName(line: String): String? =
        Regex("swift_name\\(\"([^\"]*)\"\\)").find(line)?.groupValues?.get(1)

    private fun method(line: String, types: TypeConverter): SwiftMember? {
        if (line.contains("unavailable")) return null
        val isClassMethod = line.startsWith("+")
        val swift = swiftName(line) ?: return null
        var i = line.indexOf('(')
        val returnEnd = matchingParen(line, i)
        val objCReturn = line.substring(i + 1, returnEnd).trim()
        val signature = line.substring(returnEnd + 1).substringBefore(" __attribute__").removeSuffix(";").trim()

        // `part:(Type)name part2:(Type)name2`, or a bare selector without parameters.
        val parameterTypes = mutableListOf<Pair<String, String>>() // selector part to Objective-C type
        i = 0
        while (true) {
            val colon = signature.indexOf(':', i)
            if (colon < 0) break
            val part = signature.substring(i, colon).trim().substringAfterLast(' ')
            val open = colon + 1
            val close = matchingParen(signature, open)
            parameterTypes += part to signature.substring(open + 1, close).trim()
            i = close + 1
            while (i < signature.length && signature[i] != ' ') i++ // the argument name
        }

        val baseName = swift.substringBefore('(')
        val labels = swift.substringAfter('(').removeSuffix(")").split(':').filter { it.isNotEmpty() }
        var objCParameters = parameterTypes.map { it.second }

        var throwing = false
        if (objCParameters.size == labels.size + 1 && objCParameters.last().startsWith("NSError")) {
            throwing = true
            objCParameters = objCParameters.dropLast(1)
        }

        var async = false
        var returnType: String? = when {
            objCReturn == "instancetype" -> null
            objCReturn == "void" -> null
            throwing && objCReturn == "BOOL" -> null
            throwing -> types.swift(objCReturn.replace("_Nullable", "").trim())
            else -> types.swift(objCReturn)
        }
        var swiftLabels = labels
        if (labels.lastOrNull() == "completionHandler") {
            async = true
            throwing = true
            val block = objCParameters.last()
            objCParameters = objCParameters.dropLast(1)
            swiftLabels = labels.dropLast(1)
            val results = TypeConverter.blockParameters(block).filterNot { it.startsWith("NSError") }
            returnType = results.firstOrNull()?.let { r ->
                if (r.contains("_Nullable_result")) types.swift(r.replace("_Nullable_result", "_Nullable"))
                else types.swift(r.replace("_Nullable", "").trim())
            }
        }

        val parameters = swiftLabels.zip(objCParameters).map { (label, type) -> SwiftParameter(label, types.swift(type)) }
        return if (baseName == "init") {
            SwiftMember(SwiftMemberKind.INIT, "init", parameters, isThrowing = throwing)
        } else {
            SwiftMember(
                SwiftMemberKind.METHOD, baseName, parameters, returnType,
                isStatic = isClassMethod, isAsync = async, isThrowing = throwing,
            )
        }
    }

    private fun property(line: String, types: TypeConverter): SwiftMember? {
        if (line.contains("unavailable")) return null
        var rest = line.removePrefix("@property").trim()
        var attributes = emptyList<String>()
        if (rest.startsWith("(")) {
            val close = matchingParen(rest, 0)
            attributes = rest.substring(1, close).split(',').map { it.trim() }
            rest = rest.substring(close + 1).trim()
        }
        val declaration = rest.substringBefore(" __attribute__").removeSuffix(";").trim()
        val name = declaration.takeLastWhile { it.isLetterOrDigit() || it == '_' }
        val objCType = declaration.dropLast(name.length).trim()
        return SwiftMember(
            SwiftMemberKind.PROPERTY, swiftName(line) ?: name, type = types.swift(objCType),
            isStatic = "class" in attributes, isReadOnly = "readonly" in attributes,
        )
    }
}

internal fun matchingParen(s: String, open: Int): Int {
    var depth = 0
    for (i in open until s.length) {
        when (s[i]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return i
        }
    }
    error("Unbalanced parentheses in: $s")
}

internal fun splitTopLevel(s: String, separator: Char = ','): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    var start = 0
    s.forEachIndexed { i, c ->
        when (c) {
            '(', '<' -> depth++
            ')', '>' -> depth--
            separator -> if (depth == 0) {
                parts += s.substring(start, i).trim()
                start = i + 1
            }
        }
    }
    parts += s.substring(start).trim()
    return parts.filter { it.isNotEmpty() }
}

/** Objective-C type text -> the Swift type Swift imports it as, written like the predictor writes it. */
internal class TypeConverter(private val names: Map<String, ObjCHeader.TypeName>) {
    private val primitives = mapOf(
        "BOOL" to "Bool", "int8_t" to "Int8", "int16_t" to "Int16", "int32_t" to "Int32", "int64_t" to "Int64",
        "uint8_t" to "UInt8", "uint16_t" to "UInt16", "uint32_t" to "UInt32", "uint64_t" to "UInt64",
        "float" to "Float", "double" to "Double", "unichar" to "UInt16", "NSUInteger" to "UInt", "NSInteger" to "Int",
    )

    fun swift(objC: String, optional: Boolean = true): String {
        val s = objC.trim()
        val caret = s.indexOf("(^")
        if (caret >= 0) return block(s, caret, optional)

        var nullable = false
        var base = s
        listOf("_Nullable_result", "_Nullable").forEach { marker ->
            if (base.endsWith(marker)) {
                nullable = true
                base = base.removeSuffix(marker).trim()
            }
        }
        base = base.removeSuffix("*").trim().removeSuffix("_Nonnull").trim()

        val swift = named(base)
        if (!nullable || !optional) return swift
        return if (swift.startsWith("any ")) "($swift)?" else "$swift?"
    }

    private fun named(base: String): String {
        primitives[base]?.let { return it }
        val name = base.substringBefore('<').trim()
        val args = if ('<' in base) splitTopLevel(base.substring(base.indexOf('<') + 1, base.lastIndexOf('>'))) else emptyList()
        fun arg(i: Int, default: String) = args.getOrNull(i)?.let { swift(it, optional = false) } ?: default
        return when (name) {
            "NSString" -> "String"
            "id" -> if (args.isEmpty()) "Any" else "any " + (names[args.first()]?.swift ?: args.first())
            "NSArray" -> "[${arg(0, "Any")}]"
            "NSMutableArray" -> "NSMutableArray"
            "NSSet" -> "Set<${arg(0, "AnyHashable")}>"
            "NSDictionary" -> "[${arg(0, "AnyHashable")}: ${arg(1, "Any")}]"
            "NSError" -> "Error"
            "void" -> "Void"
            else -> {
                val known = names[name]
                val swiftName = known?.swift ?: name
                when {
                    known?.isProtocol == true -> "any $swiftName"
                    args.isEmpty() -> swiftName
                    else -> "$swiftName<${args.indices.joinToString(", ") { arg(it, "Any") }}>"
                }
            }
        }
    }

    private fun block(s: String, caret: Int, optional: Boolean): String {
        val returnObjC = s.substring(0, caret).trim()
        val caretClose = matchingParen(s, caret)
        val nullable = s.substring(caret, caretClose).contains("_Nullable")
        val parameters = blockParameters(s)
        val swiftParameters = parameters.filter { it != "void" }.joinToString(", ") { swift(it) }
        val ret = if (returnObjC == "void") "Void" else swift(returnObjC)
        val type = "($swiftParameters) -> $ret"
        return if (nullable && optional) "($type)?" else type
    }

    companion object {
        /** The parameter types of a block type such as `void (^)(SharedUser * _Nullable, NSError * _Nullable)`. */
        fun blockParameters(block: String): List<String> {
            val caret = block.indexOf("(^")
            val open = block.indexOf('(', matchingParen(block, caret) + 1)
            return splitTopLevel(block.substring(open + 1, matchingParen(block, open)))
        }
    }
}
