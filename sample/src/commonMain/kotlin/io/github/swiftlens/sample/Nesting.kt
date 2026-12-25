package io.github.swiftlens.sample

typealias OnLoaded = () -> Unit
typealias Users = List<User>

/** Protocols can't hold nested types in Swift, so classes nested in an interface get joined names. */
sealed interface PlayerEvent {
    data object Ready : PlayerEvent
    data class Error(val message: String) : PlayerEvent {
        class Detail(val code: Int)
    }
    enum class Kind { FIRST, SECOND }
    interface Listener {
        fun onEvent(event: PlayerEvent)
    }
    companion object {
        val none: PlayerEvent = Ready
    }
}

class Outer {
    interface Callback {
        fun done()
    }
    class Middle {
        class Deep(val id: Int) {
            class Deepest
        }
        object Single
    }
    companion object {
        fun create(): Outer = Outer()
        class InCompanion
    }
    fun middle(): Middle = Middle()
    fun deep(callback: Callback): Middle.Deep = Middle.Deep(1)
}

class Crate<T : Any>(val value: T) {
    class Label(val text: String)
    inner class Lid(val item: T)
}

class Page {
    fun onLoaded(block: OnLoaded) = Unit
    fun event(error: PlayerEvent.Error): PlayerEvent.Kind = PlayerEvent.Kind.FIRST
    fun users(): Users = emptyList()
}
