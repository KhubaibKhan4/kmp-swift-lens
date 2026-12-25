package io.github.swiftlens.idea

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.swiftlens.rules.SwiftMember
import java.util.concurrent.Callable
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

    private fun swiftWarnings() = myFixture.doHighlighting().mapNotNull { it.description }.filter { it.startsWith("Swift:") }

    /** Kotlin's Analysis API refuses to run on the UI thread, where tests run; the plugin only calls it in the background. */
    private fun exportInBackground(): Map<String, SwiftMember> {
        val file = myFixture.file as KtFile
        return ApplicationManager.getApplication().executeOnPooledThread(
            Callable { ReadAction.compute<_, RuntimeException> { SwiftLensService.getInstance(project).export(file)!!.api.membersByKey() } },
        ).get()
    }

    private fun open(path: String, text: String) =
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, text).virtualFile)

    fun `test a module without an Apple target is not checked`() {
        myFixture.addFileToProject("server/build.gradle.kts", "kotlin {\n    jvm()\n    // iosArm64() some day\n}")
        open("server/src/commonMain/kotlin/sample/Greeter.kt", greeter)
        assertEmpty(swiftWarnings())
    }

    fun `test a module with an iOS target, or targets set elsewhere, is checked`() {
        assertTrue(SwiftLensService.declaresAppleTarget("kotlin { androidTarget()\n iosArm64() }"))
        assertTrue(SwiftLensService.declaresAppleTarget("plugins { id(\"my.kmp.library\") }"))
        assertFalse(SwiftLensService.declaresAppleTarget("kotlin { androidTarget { }\n jvm(\"desktop\") }"))
    }

    fun `test overloads keep @Throws and settle the warning`() {
        open(
            "shared/src/commonMain/kotlin/sample/Repo.kt",
            """
            package sample

            class Repo {
                @Throws(IllegalArgumentException::class)
                fun load(id: String, fresh: Boolean = false): String {
                    require(id.isNotBlank()) { "empty id" }
                    return id
                }
            }
            """.trimIndent(),
        )
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("load"))
        myFixture.launchAction(myFixture.findSingleIntention("Add overloads for Swift without the default arguments"))
        val text = myFixture.file.text
        assertTrue(text, "    @Throws(IllegalArgumentException::class)\n    fun load(id: String): String = load(id = id, fresh = false)" in text)
        assertEmpty(swiftWarnings())
    }

    fun `test no overload fix when the return type isn't written`() {
        open("shared/src/commonMain/kotlin/sample/Repo.kt", "package sample\n\nclass Repo {\n    fun size(all: Boolean = true) = if (all) 1 else 2\n}")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("size"))
        assertTrue(swiftWarnings().any { "default" in it })
        assertEmpty(myFixture.filterAvailableIntentions("Add overloads for Swift without the default arguments"))
    }

    fun `test the type of an expression body comes from the Kotlin plugin`() {
        open(
            "shared/src/commonMain/kotlin/sample/Repo.kt",
            "package sample\n\nclass User\nclass Store { fun find(): User = User() }\nclass Repo {\n    val store = Store()\n    fun current() = store.find()\n}",
        )
        val swift = exportInBackground()
        assertEquals("func current() -> User", swift["Repo.current()"]!!.render())
    }

    fun `test module names from where a class is declared`() {
        val gradle = "/home/me/.gradle/caches/modules-2/files-2.1/"
        assertEquals("io.insert-koin:koin-core", ModuleNames.fromPath(gradle + "io.insert-koin/koin-core-iossimulatorarm64/4.1.0/abc/koin-core.klib", "/p/shared"))
        assertEquals("kotlinx-coroutines-core", ModuleNames.fromPath("/libs/kotlinx-coroutines-core-1.10.2-metadata.jar!/x", "/p/shared"))
        assertEquals("ui", ModuleNames.fromPath("/p/ui/src/commonMain/kotlin/A.kt", "/p/shared"))
        assertNull(ModuleNames.fromPath("/p/shared/src/commonMain/kotlin/A.kt", "/p/shared"))
    }

    fun `test a type that doesn't resolve is shown as written`() {
        open("shared/src/commonMain/kotlin/sample/Repo.kt", "package sample\n\nimport lib.Missing\n\nclass Repo {\n    fun get(): Missing = TODO()\n    fun other() = missing()\n}")
        val swift = exportInBackground()
        assertEquals("func get() -> Missing", swift["Repo.get()"]!!.render())
        assertEquals("func other() -> <unknown>", swift["Repo.other()"]!!.render())
    }

    fun `test the right class is meant when two share a name`() {
        open(
            "shared/src/commonMain/kotlin/sample/States.kt",
            """
            package sample

            sealed class Load { class Error : Load() }
            sealed interface Save {
                class Error : Save
                fun last(): Error
            }
            """.trimIndent(),
        )
        assertEquals("func last() -> SaveError", exportInBackground()["Save.last()"]!!.render())
    }
}
