package io.github.swiftlens.idea

import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Component
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JComponent

/**
 * Renders the real editor and Swift Lens panel for the README and the Marketplace:
 * `./gradlew :idea-plugin:test --tests '*ListingRender*' -Pswiftlens.listing=true` → `idea-plugin/build/listing/`.
 */
class ListingRenderTest : BasePlatformTestCase() {

    private companion object {
        /** 1040×650 points to the Marketplace's 2560×1600. */
        const val SCALE = 2560.0 / 1040
    }

    private fun render(component: JComponent, width: Int, height: Int): BufferedImage {
        component.setSize(width, height)
        repeat(3) {
            com.intellij.util.ui.UIUtil.uiTraverser(component).forEach { (it as? Component)?.doLayout() }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        }
        val image = BufferedImage((width * SCALE).toInt(), (height * SCALE).toInt(), BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.scale(SCALE, SCALE)
        component.printAll(g)
        g.dispose()
        return image
    }

    private fun shot(name: String, code: String, caret: String) {
        myFixture.enableInspections(SwiftExportInspection())
        myFixture.configureFromExistingVirtualFile(
            myFixture.addFileToProject("shared/src/commonMain/kotlin/shop/$name.kt", code.trimIndent()).virtualFile,
        )
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf(caret))
        // Nothing red in a listing picture: an error here means the fixture lacks something the code needs.
        val errors = myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.ERROR).map { it.description }
        assertEmpty(errors)
        val panel = SwiftLensPanel(project)
        Disposer.register(testRootDisposable, panel)
        val until = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < until) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
        val editor = render((myFixture.editor as EditorEx).component, 600, 650)
        val lens = render(panel, 440, 650)
        val both = BufferedImage(2560, 1600, BufferedImage.TYPE_INT_RGB)
        both.createGraphics().apply { drawImage(editor, 0, 0, null); drawImage(lens, editor.width, 0, null); dispose() }
        val out = File(System.getProperty("user.dir"), "build/listing").apply { mkdirs() }
        ImageIO.write(both, "png", File(out, "$name.png"))
    }

    fun `test render`() {
        if (System.getProperty("swiftlens.listing") != "true") return
        // The standard library the IDE itself runs on, so the code resolves.
        val stdlib = File(com.intellij.openapi.application.PathManager.getJarPathForClass(Unit::class.java)!!)
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, stdlib.path)
        com.intellij.testFramework.PsiTestUtil.addLibrary(module, stdlib.name, stdlib.parent, stdlib.name)
        // The test project has no JDK; the standard library's classes need these from it.
        val jdk = File.createTempFile("jdk", ".jar").apply { deleteOnExit() }
        java.util.zip.ZipOutputStream(jdk.outputStream()).use { zip ->
            listOf("java/io/Serializable", "java/lang/Object", "java/lang/String", "java/lang/Comparable", "java/lang/CharSequence").forEach { name ->
                zip.putNextEntry(java.util.zip.ZipEntry("$name.class"))
                ClassLoader.getSystemResourceAsStream("$name.class")!!.use { it.copyTo(zip) }
            }
        }
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, jdk.path, jdk.canonicalPath)
        com.intellij.testFramework.PsiTestUtil.addLibrary(module, jdk.name, jdk.parent, jdk.name)
        shot("CartRepository", """
            package shop

            data class Cart(val id: String, val total: Long?)

            class CartRepository {

                /** Loads a cart from the server. */
                fun load(id: String): Cart {
                    require(id.isNotBlank()) { "Empty id" }
                    return Cart(id, total = null)
                }

                fun checkout(cart: Cart, express: Boolean = false): String =
                    if (express) "express" else "standard"

                suspend fun refresh(cart: Cart): Cart = cart
            }
        """, "load(")
        shot("CheckoutState", """
            package shop

            sealed interface CheckoutState {
                data object Loading : CheckoutState
                data class Paid(val receipt: String) : CheckoutState
                data class Failed(val reason: String) : CheckoutState
            }
        """, "CheckoutState {")
    }
}
