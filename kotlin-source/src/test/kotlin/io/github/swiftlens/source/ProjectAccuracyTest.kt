package io.github.swiftlens.source

import io.github.swiftlens.groundtruth.Accuracy
import io.github.swiftlens.groundtruth.ObjCHeader
import io.github.swiftlens.rules.ObjCExport
import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Compares predictions for a real module with its framework header. Runs only when given the module:
 * `./gradlew :kotlin-source:test --tests '*ProjectAccuracyTest' -Pswiftlens.accuracy.sources=... -Pswiftlens.accuracy.header=...`
 * Each source dir is a module's `src`; its `commonMain`, `iosMain`, `appleMain`... are read.
 */
class ProjectAccuracyTest {

    @Test
    fun `prediction matches the project's header`() {
        val sources = System.getProperty("swiftlens.accuracy.sources")
        val header = System.getProperty("swiftlens.accuracy.header")
        assumeTrue(sources != null && header != null, "No project given")

        val files = sources!!.split(',').map(::File).flatMap { src ->
            src.listFiles().orEmpty().filter { it.isDirectory && isExported(it.name) }
                .flatMap { it.walkTopDown().filter { f -> f.extension == "kt" }.toList() }
        }.map { Psi.parse(it.name, it.readText()) }

        val result = ObjCExport.export(KotlinSource.module(files))
        val report = Accuracy.compare(result.api, ObjCHeader.parse(File(header!!).readText()), ownOnly = true)
        println("Files: ${files.size}, diagnostics: ${result.diagnostics.size}")
        println(report.describe())
    }

    private fun isExported(name: String) =
        name == "commonMain" || name == "nativeMain" || name == "appleMain" || (name.startsWith("ios") && name.endsWith("Main"))
}
