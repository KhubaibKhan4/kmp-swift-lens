package io.github.swiftlens.rules

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class BoxedNumbersTest {
    private val long = KType.Class("kotlin.Long")
    private val nullableLong = KType.Class("kotlin.Long", nullable = true)

    /** A data class like a Room entity: `val creditLimitPaisa: Long?` is both a constructor parameter and a property. */
    @Test
    fun `each nullable number is reported once, on its property, with the right accessor`() {
        val entity = KClass(
            "CustomerEntity", isData = true,
            constructors = listOf(
                KConstructor(listOf(KParameter("creditLimitPaisa", nullableLong), KParameter("balancePaisa", long), KParameter("lastEntryAtMs", nullableLong))),
            ),
            properties = listOf(KProperty("creditLimitPaisa", nullableLong), KProperty("balancePaisa", long), KProperty("lastEntryAtMs", nullableLong)),
        )
        val diagnostics = ObjCExport.export(KModule(listOf(KFile("Customer", classes = listOf(entity))))).diagnostics
            .filter { it.check == Check.BOXED_PRIMITIVE }

        assertEquals(listOf("CustomerEntity.creditLimitPaisa", "CustomerEntity.lastEntryAtMs"), diagnostics.map { it.swiftKey })
        assertEquals(
            "`creditLimitPaisa` is `Long?`, which Swift sees as `KotlinLong?`: read it with `?.int64Value`, create one with `KotlinLong(value: ...)`.",
            diagnostics.first().message,
        )
    }
}
