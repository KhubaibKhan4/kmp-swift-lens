package io.github.swiftlens.sample

class User(val id: String, val name: String? = null)

class Greeter {
    fun greet(name: String, excited: Boolean = false): String =
        if (excited) "Hello, $name!" else "Hello, $name"

    fun loadUser(id: String): User {
        if (id.isBlank()) throw IllegalArgumentException("Empty id")
        return User(id)
    }

    @Throws(IllegalArgumentException::class)
    fun loadUserSafely(id: String): User = loadUser(id)

    suspend fun fetchUser(id: String): User = User(id)

    fun count(items: List<String>, limit: Int = 10): Int = minOf(items.size, limit)

    val description: String = "greeter"

    fun copy(): Greeter = Greeter()
}

@kotlin.jvm.JvmInline
value class UserId(val value: String)

fun findUser(id: UserId): User? = null

fun topLevelHello(): String = "hi"

object Config {
    val version: Int = 1
}

class Session {
    companion object {
        fun create(): Session = Session()
    }
}

enum class Status { Active, NOT_ACTIVE, pending }

sealed class LoadState {
    data object Loading : LoadState()
    data class Loaded(val user: User) : LoadState()
    data class Failed(val message: String) : LoadState()
}

interface Repository<T> {
    fun get(id: String): T?
}

fun parse(text: String): Result<Int> = runCatching { text.toInt() }

fun bytes(): ByteArray = byteArrayOf(1)

fun numbers(): Array<Int> = arrayOf(1)

fun longValue(value: Long, ratio: Float, flag: Boolean?): Double = 0.0

fun maps(map: Map<String, Int>, set: Set<Long>): List<User?> = emptyList()

fun callback(block: (String) -> Unit) {}
