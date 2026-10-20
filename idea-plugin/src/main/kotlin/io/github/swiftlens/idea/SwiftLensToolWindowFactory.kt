package io.github.swiftlens.idea

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.Alarm
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.swiftlens.rules.Diagnostic
import io.github.swiftlens.rules.Severity
import io.github.swiftlens.rules.SwiftMember
import io.github.swiftlens.rules.SwiftType
import io.github.swiftlens.rules.SwiftTypeKind
import java.awt.BorderLayout
import javax.swing.JEditorPane
import javax.swing.JPanel
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration

class SwiftLensToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = SwiftLensPanel(project)
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
    }
}

/** What the panel shows for the caret position: Swift types with the members under the caret marked. */
private data class View(val types: List<SwiftType>, val current: Set<SwiftMember>, val diagnostics: List<Diagnostic>)

/** Follows the caret and shows the Swift version of the Kotlin declaration under it. */
class SwiftLensPanel(private val project: Project) : JPanel(BorderLayout()), com.intellij.openapi.Disposable {
    private val pane = JEditorPane("text/html", "").apply {
        isEditable = false
        border = JBUI.Borders.empty(8)
    }
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)

    init {
        add(JBScrollPane(pane), BorderLayout.CENTER)
        val multicaster = EditorFactory.getInstance().eventMulticaster
        multicaster.addCaretListener(object : CaretListener {
            override fun caretPositionChanged(event: CaretEvent) {
                if (event.editor.project == project) schedule()
            }
        }, this)
        multicaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) = schedule(400)
        }, this)
        project.messageBus.connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) = schedule()
        })
        schedule(0)
    }

    private fun schedule(delay: Int = 150) {
        alarm.cancelAllRequests()
        alarm.addRequest(::refresh, delay)
    }

    private fun refresh() {
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val offset = editor?.caretModel?.offset ?: 0
        val document = editor?.document
        ReadAction.nonBlocking<View?> {
            val file = document?.let { PsiDocumentManager.getInstance(project).getPsiFile(it) } as? KtFile ?: return@nonBlocking null
            view(file, offset)
        }
            .inSmartMode(project)
            .coalesceBy(this)
            .expireWith(this)
            .finishOnUiThread(ModalityState.any()) { show(it) }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private fun view(file: KtFile, offset: Int): View? {
        val result = SwiftLensService.getInstance(project).export(file) ?: return null
        val path = file.virtualFile?.path
        val leaf = file.findElementAt(offset)
        val declaration = PsiTreeUtil.getParentOfType(leaf, KtNamedDeclaration::class.java, false) ?: return View(emptyList(), emptySet(), emptyList())
        val topClass = generateSequence(declaration as com.intellij.psi.PsiElement?) { it.parent }
            .filterIsInstance<KtClassOrObject>().lastOrNull()

        fun offsetOf(d: KtNamedDeclaration) = d.nameIdentifier?.textOffset ?: d.textOffset
        val declarationOffset = offsetOf(declaration)

        val types = if (topClass != null) {
            val range = topClass.textRange
            result.api.types.filter { t -> t.source?.file == path && t.source!!.offset in range.startOffset..range.endOffset }
        } else {
            result.api.types.mapNotNull { t ->
                val members = t.members.filter { it.source?.file == path && it.source!!.offset == declarationOffset }
                if (members.isEmpty()) null else t.copy(members = members)
            }
        }
        // On a class name, nothing is marked: its constructors and doCopy() share the class's position.
        val current = if (declaration is KtClassOrObject) emptySet()
        else types.flatMap { it.members }.filter { it.source?.file == path && it.source!!.offset == declarationOffset }.toSet()
        val keys = types.flatMap { t -> t.members.map { "${t.name}.${it.selector}" } }.toSet()
        val typeOffsets = types.mapNotNull { it.source?.offset }.toSet()
        val diagnostics = result.diagnostics.filter { d ->
            d.swiftKey in keys || (d.swiftKey == null && d.source?.file == path && d.source!!.offset in typeOffsets)
        }
        return View(types, current, diagnostics)
    }

    private fun show(view: View?) {
        val font = EditorColorsManager.getInstance().globalScheme.editorFontName
        val fg = hex(UIUtil.getLabelForeground())
        val muted = hex(UIUtil.getContextHelpForeground())
        val body = when {
            view == null -> "<p style='color:$muted'>Open a Kotlin file from <b>commonMain</b> or <b>iosMain</b> to see how iOS sees it.</p>"
            view.types.isEmpty() -> "<p style='color:$muted'>Put the caret on a public class, function or property.</p>"
            else -> code(view, font) + problems(view.diagnostics)
        }
        pane.text = "<html><body style='color:$fg; font-family:sans-serif'>" +
            "<p style='color:$muted; margin-bottom:6px'>Swift · Objective-C export (predicted)</p>$body</body></html>"
        pane.caretPosition = 0
    }

    private fun code(view: View, font: String): String = buildString {
        append("<pre style='font-family:\"$font\", monospace; font-size:12pt'>")
        view.types.forEachIndexed { i, type ->
            if (i > 0) append("\n")
            val keyword = if (type.kind == SwiftTypeKind.PROTOCOL) "protocol" else "class"
            append(highlight("$keyword ${type.name} {")).append("\n")
            type.members.forEach { m ->
                val line = highlight(escape(m.render()))
                if (m in view.current) append("  <b style='background:${hex(CURRENT)}'>▸ ").append(line).append("</b>\n")
                else append("    ").append(line).append("\n")
            }
            append("}\n")
        }
        append("</pre>")
    }

    private fun problems(diagnostics: List<Diagnostic>): String {
        if (diagnostics.isEmpty()) return "<p style='color:${hex(OK)}'>✓ No problems for iOS.</p>"
        return diagnostics.sortedBy { it.severity }.joinToString("", "<table cellpadding='3'>", "</table>") { d ->
            val (icon, color) = when (d.severity) {
                Severity.ERROR -> "⛔" to hex(JBColor.RED)
                Severity.WARNING -> "⚠" to hex(WARNING)
                Severity.INFO -> "ℹ" to hex(UIUtil.getContextHelpForeground())
            }
            val issue = d.check.issue?.let { " <span style='color:${hex(UIUtil.getContextHelpForeground())}'>$it</span>" }.orEmpty()
            val fix = d.fix?.let { "<br><i>Quick fix: ${escape(it.title)}</i>" }.orEmpty()
            "<tr><td valign='top' style='color:$color'>$icon</td><td>${escape(d.message)}$issue$fix</td></tr>"
        }
    }

    private fun highlight(text: String): String =
        text.replace(KEYWORDS) { "<span style='color:${hex(KEYWORD)}'>${it.value}</span>" }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun hex(c: java.awt.Color) = "#%02x%02x%02x".format(c.red, c.green, c.blue)

    override fun dispose() = Unit

    private companion object {
        val KEYWORDS = Regex("\\b(class|protocol|func|var|init|async|throws|get|any)\\b")
        val KEYWORD = JBColor(0x9B2393, 0xFC5FA3)
        val WARNING = JBColor(0xB57A00, 0xE5C07B)
        val OK = JBColor(0x2E7D32, 0x81C784)
        val CURRENT = JBColor(0xFFF3C4, 0x3A3A20)
    }
}
