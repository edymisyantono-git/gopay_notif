package id.uchick

import org.junit.Assert.assertEquals
import org.junit.Test

class KioskWelcomeTest {
    private fun item(cat: String, name: String, price: Long, active: Boolean = true) =
        MenuItem(id = "$cat-$name", name = name, price = price, category = cat, active = active)

    @Test
    fun showcaseUsesLowestPricePerCategoryGenericLast() {
        val menu = Menu(
            categories = listOf("Minuman", "Chickroll", "Crispy Potato", "Kosong"),
            items = listOf(
                item("Minuman", "Air Mineral", 5_000),
                item("Chickroll", "Hot Lava", 25_000),
                item("Chickroll", "Barbeque", 27_000),
                item("Crispy Potato", "Hot Lava", 20_000),
                item("Crispy Potato", "Belum", 0),           // no price: ignored
                item("Kosong", "Nonaktif", 9_000, active = false), // inactive only: category skipped
            ),
        )
        val s = showcaseOf(menu)
        assertEquals(listOf("Chickroll", "Crispy Potato", "Minuman"), s.map { it.name })
        assertEquals(listOf(25_000L, 20_000L, 5_000L), s.map { it.fromPrice })
    }
}
