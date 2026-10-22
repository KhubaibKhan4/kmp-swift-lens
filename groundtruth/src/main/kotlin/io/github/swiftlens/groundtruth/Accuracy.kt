package io.github.swiftlens.groundtruth

import io.github.swiftlens.rules.SwiftApi

/** How well a predicted Swift API matches the compiler's real one. */
data class AccuracyReport(
    val matched: List<String>,
    /** Predicted and present in the header, but declared differently: key to (predicted, actual). */
    val different: Map<String, Pair<String, String>>,
    /** Predicted but not in the header. */
    val missingFromHeader: List<String>,
    /** In the header but not predicted. */
    val notPredicted: List<String>,
) {
    val total: Int get() = matched.size + different.size + missingFromHeader.size + notPredicted.size
    val accuracy: Double get() = if (total == 0) 1.0 else matched.size.toDouble() / total

    fun describe(): String = buildString {
        appendLine("Accuracy: ${"%.1f".format(accuracy * 100)}% (${matched.size}/$total)")
        different.forEach { (key, v) -> appendLine("  ≠ $key\n      predicted: ${v.first}\n      actual:    ${v.second}") }
        missingFromHeader.forEach { appendLine("  - predicted, not in header: $it") }
        notPredicted.forEach { appendLine("  + in header, not predicted: $it") }
    }
}

object Accuracy {
    /**
     * Compares [predicted] with [actual]. With [ownOnly], header types that come from dependencies are left out
     * (unless predicted): the compiler adds every library class the module's API reaches, which source can't predict.
     */
    fun compare(predicted: SwiftApi, actual: SwiftApi, ownOnly: Boolean = false): AccuracyReport {
        val p = predicted.membersByKey()
        val predictedTypes = predicted.types.map { it.name }.toSet()
        val a = actual.membersByKey().filterKeys { key ->
            val type = key.substringBefore('.')
            !ownOnly || type in predictedTypes || !isDependencyType(type)
        }
        val matched = mutableListOf<String>()
        val different = linkedMapOf<String, Pair<String, String>>()
        val missing = mutableListOf<String>()
        p.forEach { (key, member) ->
            val real = a[key]
            when {
                real == null -> missing += key
                real.render() == member.render() -> matched += key
                else -> different[key] = member.render() to real.render()
            }
        }
        return AccuracyReport(matched, different, missing, (a.keys - p.keys).sorted())
    }

    /**
     * A type the compiler emitted for a dependency: other modules' classes carry their module name as a prefix
     * (`Koin_coreKoin`, `Kotlinx_coroutines_coreFlow`), and stdlib bridges start with `Kotlin` (`KotlinThrowable`).
     */
    fun isDependencyType(swiftName: String): Boolean =
        Regex("""^[A-Z][A-Za-z0-9]*_[a-z0-9_]+[A-Z]""").containsMatchIn(swiftName) || swiftName.startsWith("Kotlin")
}
