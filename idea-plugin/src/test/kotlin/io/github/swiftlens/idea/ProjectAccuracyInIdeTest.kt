package io.github.swiftlens.idea

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.swiftlens.groundtruth.Accuracy
import io.github.swiftlens.groundtruth.ObjCHeader
import java.io.File
import java.util.concurrent.Callable
import org.jetbrains.kotlin.psi.KtFile

/**
 * What a user sees for a real module, with types resolved by the Kotlin plugin, against its framework header:
 * `./gradlew :idea-plugin:test --tests '*ProjectAccuracyInIde*' -i -Pswiftlens.accuracy.sources=<module>/src
 * -Pswiftlens.accuracy.header=<.h> -Pswiftlens.accuracy.classpath=<jar>,<jar>`. Does nothing without them.
 */
class ProjectAccuracyInIdeTest : BasePlatformTestCase() {

    fun `test prediction against the project's header`() {
        val src = File(System.getProperty("swiftlens.accuracy.sources") ?: return)
        val header = File(System.getProperty("swiftlens.accuracy.header") ?: return)
        System.getProperty("swiftlens.accuracy.classpath")?.split(',')?.filter { it.isNotBlank() }?.map(::File)?.forEach {
            com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, it.path)
            PsiTestUtil.addLibrary(module, it.name, it.parent, it.name)
        }
        val files = src.walkTopDown().filter { it.extension == "kt" && SwiftLensService.isExportedSourceSet(it.relativeTo(src).path.substringBefore('/')) }
            .map { myFixture.addFileToProject("${src.parentFile.name}/src/${it.relativeTo(src).path}", it.readText()) as KtFile }.toList()

        fun export() = ApplicationManager.getApplication().executeOnPooledThread(
            Callable { ReadAction.compute<_, RuntimeException> { SwiftLensService.getInstance(project).export(files.first())!! } },
        ).get()
        val start = System.nanoTime()
        val result = export()
        val first = (System.nanoTime() - start) / 1_000_000
        com.intellij.psi.PsiManager.getInstance(project).dropPsiCaches()
        val again = System.nanoTime().let { export(); (System.nanoTime() - it) / 1_000_000 }

        val report = Accuracy.compare(result.api, ObjCHeader.parse(header.readText()), ownOnly = true)
        println("Files: ${files.size}, first: $first ms, after a change: $again ms, diagnostics: ${result.diagnostics.groupingBy { it.check }.eachCount()}")
        println(report.describe())
        println("--- end")
    }
}
