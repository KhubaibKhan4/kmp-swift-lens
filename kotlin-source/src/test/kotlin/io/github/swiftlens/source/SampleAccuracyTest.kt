package io.github.swiftlens.source

import io.github.swiftlens.groundtruth.Accuracy
import io.github.swiftlens.groundtruth.ObjCHeader
import io.github.swiftlens.rules.ObjCExport
import io.github.swiftlens.rules.render
import java.io.File
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** Predicts the sample project's Swift API from its Kotlin source and compares it with the compiler's header. */
class SampleAccuracyTest {

    @Test
    fun `prediction matches the real header`() {
        val sources = File(System.getProperty("swiftlens.sampleDir"), "src").walkTopDown()
            .filter { it.extension == "kt" && "/commonMain/" in it.path }
            .map { Psi.parse(it.name, it.readText()) }
            .toList()
        val result = ObjCExport.export(KotlinSource.module(sources))
        val actual = ObjCHeader.parse(File(System.getProperty("swiftlens.header")).readText())

        println(result.api.render())
        println()
        result.diagnostics.forEach { println("${it.severity} ${it.check} ${it.swiftKey}: ${it.message}" + (it.fix?.let { f -> "  [${f.title}]" } ?: "")) }
        println()
        val report = Accuracy.compare(result.api, actual)
        println(report.describe())

        assertTrue(report.accuracy >= 0.95, report.describe())
    }
}
