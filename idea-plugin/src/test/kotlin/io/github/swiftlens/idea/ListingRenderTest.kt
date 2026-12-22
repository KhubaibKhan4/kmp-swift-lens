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
        const val SCALE = 3.0
    }

    private val out = File(System.getProperty("user.dir"), "build/listing").apply { mkdirs() }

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

    /** Writes `<name>-editor.png` and `<name>-lens.png`; [fix] is applied first, by its quick fix name. */
    private fun shot(name: String, code: String, caret: String, editorWidth: Int, lensWidth: Int, height: Int, fix: String? = null) {
        myFixture.configureFromExistingVirtualFile(
            myFixture.addFileToProject("$name/src/commonMain/kotlin/shop/$name.kt", code.trimIndent()).virtualFile,
        )
        fun toCaret() = myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf(caret))
        toCaret()
        if (fix != null) {
            myFixture.launchAction(myFixture.findSingleIntention(fix))
            toCaret()
        }
        // Nothing red in a listing picture: an error here means the fixture lacks something the code needs.
        assertEmpty(myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.ERROR).map { it.description })
        val panel = SwiftLensPanel(project)
        Disposer.register(testRootDisposable, panel)
        val until = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < until) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
        myFixture.editor.scrollingModel.disableAnimation()
        myFixture.editor.scrollingModel.scrollVertically(0)
        ImageIO.write(render((myFixture.editor as EditorEx).component, editorWidth, height), "png", File(out, "$name-editor.png"))
        ImageIO.write(render(panel, lensWidth, height), "png", File(out, "$name-lens.png"))
        // The next picture may use the same class names.
        com.intellij.openapi.application.WriteAction.run<RuntimeException> { myFixture.file.virtualFile.delete(this) }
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
            listOf("java/io/Serializable", "java/lang/Object", "java/lang/String", "java/lang/Comparable", "java/lang/CharSequence",
                "java/lang/Throwable", "java/lang/Exception", "java/lang/RuntimeException", "java/lang/IllegalArgumentException", "java/lang/Number").forEach { name ->
                zip.putNextEntry(java.util.zip.ZipEntry("$name.class"))
                ClassLoader.getSystemResourceAsStream("$name.class")!!.use { it.copyTo(zip) }
            }
        }
        com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess.allowRootAccess(testRootDisposable, jdk.path, jdk.canonicalPath)
        com.intellij.testFramework.PsiTestUtil.addLibrary(module, jdk.name, jdk.parent, jdk.name)
        myFixture.enableInspections(SwiftExportInspection())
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
        """, "load(", 590, 480, 400)
        val orders = """
            package shop

            class Orders {
                fun find(id: String): String {
                    require(id.isNotBlank()) { "No id" }
                    return "Order"
                }
            }
        """
        shot("Before", orders, "find(", 500, 470, 215)
        shot("After", orders, "find(", 500, 470, 215, fix = "Add @Throws(IllegalArgumentException::class)")
        shot("CheckoutState", """
            package shop

            sealed interface CheckoutState {
                data object Loading : CheckoutState
                data class Paid(val receipt: String) : CheckoutState
                data class Failed(val reason: String) : CheckoutState
            }
        """, "CheckoutState {", 565, 470, 470)
        shot("Product", """
            package shop

            class Product(val sku: String) {
                val description: String = "A product"

                fun copyLink(): String = "shop/item"

                fun price(amount: Int): String = "low"
                fun price(amount: Long): String = "high"

                fun stock(): Result<Int> = Result.success(3)
            }
        """, "Product(", 560, 500, 430)
    }
}
