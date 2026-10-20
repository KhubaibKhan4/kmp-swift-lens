package io.github.swiftlens.sample

import kotlin.experimental.ExperimentalObjCName
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlin.native.ObjCName

class Box<T>(val value: T) {
    fun map(transform: (T) -> T): Box<T> = Box(transform(value))
}

class NonNullBox<T : Any>(val value: T)

abstract class Shape(val name: String) {
    abstract fun area(): Double
    open fun describe(): String = name
}

class Circle(val radius: Double) : Shape("circle") {
    override fun area(): Double = 3.14 * radius * radius
}

interface Named {
    val displayName: String
    fun rename(to: String)
}

class Counter {
    var count: Int = 0
    var label: String? = null
        private set
    val tags: MutableList<String> = mutableListOf()
    val names: List<String?> = emptyList()

    fun add(amount: Int) {}
    fun add(amount: Long) {}

    fun onChange(listener: (Int, String?) -> Boolean) {}
    fun maybe(listener: ((String) -> Unit)?) {}
    fun nullableInt(value: Int?): Long? = null
    fun newSession(): Session = Session()
    fun initialize() {}
    fun hash(): Int = 0

    constructor()
    constructor(start: Int) {
        count = start
    }
}

fun Counter.reset() {}
fun String.shout(): String = uppercase()
val Counter.isEmpty: Boolean get() = count == 0

val appName: String = "sample"
var debugMode: Boolean = false

@OptIn(ExperimentalObjCName::class)
@ObjCName("Account")
class UserAccount(val email: String)

@OptIn(ExperimentalObjCName::class)
class Renamed {
    @ObjCName("make")
    fun create(): Renamed = Renamed()
}

@OptIn(ExperimentalObjCRefinement::class)
class Partly {
    fun visible(): Int = 1

    @HiddenFromObjC
    fun hidden(): Int = 2
}

class AppException(message: String) : Exception(message)

@Throws(AppException::class)
fun risky(): Unit = throw AppException("nope")

enum class Level(val weight: Int) {
    LOW(1), HIGH(10);

    fun isHigh(): Boolean = this == HIGH
}

data class Point(val x: Int = 0, val y: Int = 0)

suspend fun refresh() {}

suspend fun maybeUser(): User? = null

fun <T> identity(value: T): T = value

fun pairs(): Pair<String, Int> = "a" to 1

fun chars(c: Char, n: Char?): String = ""
