package io.github.swiftlens.idea

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import io.github.swiftlens.rules.ExportResult
import io.github.swiftlens.rules.ObjCExport
import io.github.swiftlens.source.KotlinSource
import org.jetbrains.kotlin.psi.KtFile

/**
 * The predicted Swift API of the Gradle module a Kotlin file belongs to, from the source sets that reach the
 * iOS framework (`commonMain`, `iosMain`, `appleMain`...). Recomputed when Kotlin code changes.
 */
@Service(Service.Level.PROJECT)
class SwiftLensService(private val project: Project) {

    /** `null` when [file] is not in a source set that is exported to iOS (e.g. `androidMain`). */
    fun export(file: KtFile): ExportResult? {
        val virtualFile = file.virtualFile ?: return null
        if (exportedSourceSet(virtualFile) == null) return null
        val moduleDir = gradleModuleDir(virtualFile) ?: return null
        val psiDir = PsiManager.getInstance(project).findDirectory(moduleDir) ?: return null
        return CachedValuesManager.getCachedValue(psiDir) {
            CachedValueProvider.Result.create(compute(moduleDir), PsiModificationTracker.getInstance(project))
        }
    }

    private fun compute(moduleDir: VirtualFile): ExportResult {
        val src = moduleDir.findChild("src")
        val psiManager = PsiManager.getInstance(project)
        val files = src?.children.orEmpty()
            .filter { it.isDirectory && isExportedSourceSet(it.name) }
            .mapNotNull { it.findChild("kotlin") }
            .flatMap { root ->
                val found = mutableListOf<KtFile>()
                VfsUtilCore.iterateChildrenRecursively(root, null) { f ->
                    if (!f.isDirectory && f.extension == "kt") (psiManager.findFile(f) as? KtFile)?.let(found::add)
                    true
                }
                found
            }
        return ObjCExport.export(KotlinSource.module(files, AnalysisTypeResolver(moduleDir.path)))
    }

    companion object {
        fun getInstance(project: Project): SwiftLensService = project.getService(SwiftLensService::class.java)

        /** Source sets compiled into an Apple framework. */
        fun isExportedSourceSet(name: String): Boolean =
            name == "commonMain" || name == "nativeMain" || name == "appleMain" ||
                (name.startsWith("ios") && name.endsWith("Main"))

        fun exportedSourceSet(file: VirtualFile): String? {
            var dir = file.parent
            while (dir != null) {
                if (dir.parent?.name == "src" && isExportedSourceSet(dir.name)) return dir.name
                dir = dir.parent
            }
            return null
        }

        /** The directory holding `src/<sourceSet>/kotlin/...` for [file]. */
        fun gradleModuleDir(file: VirtualFile): VirtualFile? {
            var dir = file.parent
            while (dir != null) {
                if (dir.name == "src") return dir.parent
                dir = dir.parent
            }
            return null
        }
    }
}
