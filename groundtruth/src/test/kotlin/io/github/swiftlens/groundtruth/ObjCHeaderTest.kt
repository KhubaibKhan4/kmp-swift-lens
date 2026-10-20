package io.github.swiftlens.groundtruth

import io.github.swiftlens.rules.render
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class ObjCHeaderTest {
    private val api = ObjCHeader.parse(javaClass.getResource("/Shared.h")!!.readText())
    private val members = api.membersByKey().mapValues { it.value.render() }

    @Test
    fun `prints the parsed API`() {
        println(api.render())
    }

    @Test
    fun `methods keep labels, lose default values, and map types`() {
        assertEquals("func greet(name: String, excited: Bool) -> String", members["Greeter.greet(name:excited:)"])
        assertEquals("func count(items: [String], limit: Int32) -> Int32", members["Greeter.count(items:limit:)"])
    }

    @Test
    fun `@Throws becomes throws, and suspend becomes async throws`() {
        assertEquals("func loadUserSafely(id: String) throws -> User", members["Greeter.loadUserSafely(id:)"])
        assertEquals("func fetchUser(id: String) async throws -> User", members["Greeter.fetchUser(id:)"])
        assertEquals("func loadUser(id: String) -> User", members["Greeter.loadUser(id:)"])
    }

    @Test
    fun `renamed members, objects, companions and enums`() {
        assertEquals("var description_: String { get }", members["Greeter.description_"])
        assertEquals("func doCopy() -> Greeter", members["Greeter.doCopy()"])
        assertEquals("class var shared: Config { get }", members["Config.shared"])
        assertEquals("class var companion: Session.Companion { get }", members["Session.companion"])
        assertEquals("class var notActive: Status { get }", members["Status.notActive"])
    }

    @Test
    fun `top-level functions, erased types and blocks`() {
        assertEquals("class func findUser(id: Any) -> User?", members["GreeterKt.findUser(id:)"])
        assertEquals("class func parse(text: String) -> Any?", members["GreeterKt.parse(text:)"])
        assertEquals("class func maps(map: [String: KotlinInt], set: Set<KotlinLong>) -> [Any]", members["GreeterKt.maps(map:set:)"])
        assertEquals("class func callback(block: (String) -> Void)", members["GreeterKt.callback(block:)"])
        assertEquals("class func longValue(value: Int64, ratio: Float, flag: KotlinBoolean?) -> Double", members["GreeterKt.longValue(value:ratio:flag:)"])
        assertEquals("func get(id: String) -> Any?", members["Repository.get(id:)"])
    }
}
