package io.github.swiftlens.idea

import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import io.github.swiftlens.rules.Diagnostic
import io.github.swiftlens.rules.Fix
import io.github.swiftlens.rules.Severity
import org.jetbrains.kotlin.psi.KtClassLiteralExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction

/** Puts Swift Lens's errors and warnings on the Kotlin declarations they are about. Infos stay in the tool window. */
class SwiftExportInspection : LocalInspectionTool() {

    override fun checkFile(file: PsiFile, manager: InspectionManager, isOnTheFly: Boolean): Array<ProblemDescriptor>? {
        val ktFile = file as? KtFile ?: return null
        val path = ktFile.virtualFile?.path ?: return null
        val result = SwiftLensService.getInstance(file.project).export(ktFile) ?: return null
        return result.diagnostics
            .filter { it.source?.file == path && it.severity != Severity.INFO }
            .mapNotNull { d ->
                val anchor = anchor(ktFile, d.source!!.offset) ?: return@mapNotNull null
                // The code compiles, so never a hard error: the level is the one set in Settings | Inspections.
                manager.createProblemDescriptor(anchor, message(d), isOnTheFly, quickFixes(d, anchor), ProblemHighlightType.GENERIC_ERROR_OR_WARNING)
            }
            .toTypedArray()
    }

    private fun anchor(file: KtFile, offset: Int): PsiElement? {
        val leaf = file.findElementAt(offset) ?: return null
        val declaration = PsiTreeUtil.getParentOfType(leaf, KtNamedDeclaration::class.java, false)
        return declaration?.nameIdentifier ?: leaf
    }

    private fun message(d: Diagnostic): String =
        "Swift: ${d.message}" + (d.check.issue?.let { " ($it)" } ?: "")

    private fun quickFixes(d: Diagnostic, anchor: PsiElement): Array<LocalQuickFix> = when (val fix = d.fix) {
        is Fix.AddThrows -> arrayOf(AddThrowsFix(fix))
        is Fix.AddOverloads -> {
            val function = PsiTreeUtil.getParentOfType(anchor, KtNamedFunction::class.java, false)
            if (function != null && !AddOverloadsFix.overloads(function).isNullOrEmpty()) arrayOf(AddOverloadsFix()) else emptyArray()
        }
        is Fix.AddObjCName -> arrayOf(AddObjCNameFix(fix))
        null -> emptyArray()
    }
}

/** Adds (or extends) `@Throws(...)` on the function so Swift calls it with `try` instead of crashing. */
class AddThrowsFix(private val fix: Fix.AddThrows) : LocalQuickFix {
    override fun getFamilyName() = "Add @Throws for Swift"
    override fun getName() = fix.title

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val function = PsiTreeUtil.getParentOfType(descriptor.psiElement, KtNamedFunction::class.java, false) ?: return
        val document = PsiDocumentManager.getInstance(project).getDocument(function.containingFile) ?: return
        val existing = function.annotationEntries.firstOrNull { it.shortName?.asString() == "Throws" }
        val classes = (existing?.valueArguments.orEmpty()
            .mapNotNull { (it.getArgumentExpression() as? KtClassLiteralExpression)?.receiverExpression?.text } + fix.exceptions)
            .distinctBy { it.substringAfterLast('.') }
        val annotation = "@Throws(${classes.joinToString { "$it::class" }})"
        if (existing != null) {
            document.replaceString(existing.textRange.startOffset, existing.textRange.endOffset, annotation)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        } else {
            insertAnnotations(project, function, listOf(annotation))
        }
    }
}

/** Renames the declaration for Swift only, e.g. the `save(value: Long)` overload to `saveLong(value:)`. */
class AddObjCNameFix(private val fix: Fix.AddObjCName) : LocalQuickFix {
    override fun getFamilyName() = "Rename for Swift with @ObjCName"
    override fun getName() = fix.title

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val function = PsiTreeUtil.getParentOfType(descriptor.psiElement, KtNamedFunction::class.java, false) ?: return
        insertAnnotations(
            project, function,
            listOf("@OptIn(kotlin.experimental.ExperimentalObjCName::class)", "@kotlin.native.ObjCName(\"${fix.swiftName}\")"),
        )
    }
}

/**
 * Puts annotations on their own lines right before the function's modifiers or `fun`, so they stay below its KDoc
 * and comments (which belong to the function's PSI and come first in its text).
 */
private fun insertAnnotations(project: Project, function: KtNamedFunction, annotations: List<String>) {
    val document = PsiDocumentManager.getInstance(project).getDocument(function.containingFile) ?: return
    val start = (function.modifierList ?: function.funKeyword)?.textRange?.startOffset ?: function.textRange.startOffset
    val lineStart = document.getLineStartOffset(document.getLineNumber(start))
    val indent = document.getText(com.intellij.openapi.util.TextRange(lineStart, start)).takeWhile { it == ' ' || it == '\t' }
    document.insertString(start, annotations.joinToString("") { "$it\n$indent" })
    PsiDocumentManager.getInstance(project).commitDocument(document)
}

/**
 * Adds an overload for each defaulted trailing parameter, so Swift can leave them out:
 * `fun greet(name: String, excited: Boolean = false)` gets `fun greet(name: String): String = greet(name = name, excited = false)`.
 */
class AddOverloadsFix : LocalQuickFix {
    override fun getFamilyName() = "Add overloads for Swift without the default arguments"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val function = PsiTreeUtil.getParentOfType(descriptor.psiElement, KtNamedFunction::class.java, false) ?: return
        val document = PsiDocumentManager.getInstance(project).getDocument(function.containingFile) ?: return
        val overloads = overloads(function) ?: return
        val end = function.textRange.endOffset
        val lineStart = document.getLineStartOffset(document.getLineNumber(function.textRange.startOffset))
        val indent = document.getText(com.intellij.openapi.util.TextRange(lineStart, function.textRange.startOffset)).takeWhile { it == ' ' || it == '\t' }
        document.insertString(end, overloads.joinToString("") { "\n\n$indent${it.replace("\n", "\n$indent")}" })
        PsiDocumentManager.getInstance(project).commitDocument(document)
    }

    companion object {
        /** The overload declarations, or `null` when they cannot be written (no declared return type). */
        fun overloads(function: KtNamedFunction): List<String>? {
            val parameters = function.valueParameters
            val firstDefault = parameters.indexOfFirst { it.hasDefaultValue() }
            if (firstDefault < 0) return emptyList()
            if (parameters.drop(firstDefault).any { !it.hasDefaultValue() || it.isVarArg }) return null
            val returnType = when {
                function.typeReference != null -> function.typeReference!!.text
                function.hasBlockBody() -> null
                else -> return null
            }
            val modifiers = listOfNotNull(
                "suspend".takeIf { function.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.SUSPEND_KEYWORD) },
            ).joinToString("") { "$it " }
            val typeParameters = function.typeParameterList?.text?.let { "$it " }.orEmpty()
            val receiver = function.receiverTypeReference?.text?.let { "$it." }.orEmpty()
            val name = function.name ?: return null
            // An overload throws what the function throws, so Swift needs the same @Throws on it.
            val throws = function.annotationEntries.firstOrNull { it.shortName?.asString() == "Throws" }?.let { "${it.text}\n" }.orEmpty()
            return (firstDefault until parameters.size).map { kept ->
                val declared = parameters.take(kept).joinToString(", ") { it.text.substringBefore("=").trim() }
                val call = parameters.joinToString(", ") { p ->
                    val value = if (parameters.indexOf(p) < kept) p.name else p.defaultValue!!.text
                    "${p.name} = $value"
                }
                val signature = "${modifiers}fun $typeParameters$receiver$name($declared)" + (returnType?.let { ": $it" } ?: "")
                "$throws$signature = $name($call)"
            }
        }
    }
}
