package io.github.swiftlens.idea

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.kotlin.psi.KtFile

class SwiftExportInspectionTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(SwiftExportInspection())
    }

    private val greeter = """
        package sample

        class User(val id: String)

        class Greeter {
            fun greet(name: String, excited: Boolean = false): String =
                if (excited) "Hello, ${'$'}name!" else "Hello, ${'$'}name"

            fun loadUser(id: String): User {
                if (id.isBlank()) throw IllegalArgumentException("Empty id")
                return User(id)
            }
        }
    """.trimIndent()

    fun `test warns about a missing @Throws and lost default arguments`() {
        val file = myFixture.addFileToProject("shared/src/commonMain/kotlin/sample/Greeter.kt", greeter)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val messages = myFixture.doHighlighting().mapNotNull { it.description }.filter { it.startsWith("Swift:") }
        assertTrue(messages.toString(), messages.any { "loadUser" in it && "crashes" in it })
        assertTrue(messages.toString(), messages.any { "excited" in it && "default" in it })
    }

    fun `test the @Throws fix makes Swift call it with try`() {
        val file = myFixture.addFileToProject("shared/src/commonMain/kotlin/sample/Greeter.kt", greeter)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("loadUser"))
        myFixture.launchAction(myFixture.findSingleIntention("Add @Throws(IllegalArgumentException::class)"))
        assertTrue(myFixture.file.text, "    @Throws(IllegalArgumentException::class)\n    fun loadUser" in myFixture.file.text)

        val swift = SwiftLensService.getInstance(project).export(myFixture.file as KtFile)!!.api.membersByKey()
        assertEquals("func loadUser(id: String) throws -> User", swift["Greeter.loadUser(id:)"]!!.render())
    }

    fun `test the overload fix gives Swift a call without the default`() {
        val file = myFixture.addFileToProject("shared/src/commonMain/kotlin/sample/Greeter.kt", greeter)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("greet("))
        myFixture.launchAction(myFixture.findSingleIntention("Add overloads for Swift without the default arguments"))
        assertTrue(myFixture.file.text, "    fun greet(name: String): String = greet(name = name, excited = false)" in myFixture.file.text)

        val swift = SwiftLensService.getInstance(project).export(myFixture.file as KtFile)!!.api.membersByKey()
        assertEquals("func greet(name: String) -> String", swift["Greeter.greet(name:)"]!!.render())
    }

    fun `test code only on Android is not checked`() {
        val file = myFixture.addFileToProject("shared/src/androidMain/kotlin/sample/Greeter.kt", greeter)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEmpty(myFixture.doHighlighting().mapNotNull { it.description }.filter { it.startsWith("Swift:") })
    }

    fun `test @Throws goes below the comment above the function`() {
        val file = myFixture.addFileToProject(
            "shared/src/commonMain/kotlin/sample/Repo.kt",
            """
            package sample

            class Repo {
                // Loads one item.
                fun load(id: String): String {
                    require(id.isNotBlank()) { "empty id" }
                    return id
                }
            }
            """.trimIndent(),
        )
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("load"))
        myFixture.launchAction(myFixture.findSingleIntention("Add @Throws(IllegalArgumentException::class)"))
        assertTrue(myFixture.file.text, "    // Loads one item.\n    @Throws(IllegalArgumentException::class)\n    fun load" in myFixture.file.text)
        assertEmpty(myFixture.doHighlighting().mapNotNull { it.description }.filter { "crashes" in it })
    }

    fun `test an overload clash can be renamed for Swift`() {
        val file = myFixture.addFileToProject(
            "shared/src/commonMain/kotlin/sample/Repo.kt",
            """
            package sample

            class Repo {
                fun save(value: Int) {}
                fun save(value: Long) {}
            }
            """.trimIndent(),
        )
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.lastIndexOf("save"))
        myFixture.launchAction(myFixture.findSingleIntention("Add @ObjCName(\"saveLong\")"))

        val swift = SwiftLensService.getInstance(project).export(myFixture.file as KtFile)!!.api.membersByKey()
        assertEquals("func saveLong(value: Int64)", swift["Repo.saveLong(value:)"]!!.render())
        assertTrue(myFixture.file.text, "    @kotlin.native.ObjCName(\"saveLong\")\n    fun save(value: Long)" in myFixture.file.text)
        // No re-highlighting here: the test project has no Kotlin stdlib, so Kotlin cannot resolve kotlin.native.
    }
}
