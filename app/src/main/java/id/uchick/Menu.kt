package id.uchick

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class MenuItem(
    val id: String,
    val name: String,
    val price: Long,
    val category: String,
    val active: Boolean = true,
    /** Emoji shown on the cashier tile; empty = guessed from the name (see [MenuIcons]). */
    val icon: String = "",
) {
    val shownIcon: String get() = icon.ifBlank { MenuIcons.guess(name, category) }

    /** Name on the cart, receipts, kitchen ticket and queue (see [MenuNames.display]). */
    val displayName: String get() = MenuNames.display(category, name)

    /** Price 0 = not set yet: shown as "Atur harga" and blocks checkout. */
    val hasPrice: Boolean get() = price > 0
}

/**
 * Tiles show only the flavour ("Hot Lava") under a category header ("Chickroll"), so orders use
 * "<category> <item>" ("Chickroll Hot Lava") for the kitchen. Not for generic categories
 * (Minuman, ...) or when the item name already contains the category. Pure JVM.
 */
object MenuNames {
    private val GENERIC = setOf(
        "minuman", "minum", "drink", "drinks", "beverage", "lainnya", "lain-lain", "tambahan", "extra", "ekstra",
        "topping", "snack", "makanan", "menu", "paket", "promo",
    )

    fun isGeneric(category: String): Boolean = category.trim().lowercase() in GENERIC

    fun display(category: String, name: String): String {
        val c = category.trim()
        val n = name.trim()
        return when {
            c.isEmpty() || isGeneric(c) -> n
            n.lowercase().contains(c.lowercase()) -> n
            else -> "$c $n"
        }
    }
}

/** Emoji choices for menu tiles and a keyword guess for items without one. Pure JVM. */
object MenuIcons {
    val CHOICES = listOf(
        "🌯", "🌮", "🍗", "🍔", "🍟", "🌭", "🥪", "🍱", "🍚", "🍜", "🍝", "🥗",
        "🌶️", "🌿", "🍖", "🧀", "🥚", "🍳", "🧆", "🥟", "🍰", "🍩", "🍦", "🍫",
        "🧋", "🍹", "🥤", "🍵", "☕", "🧃", "🥛", "🍊", "🍋", "💧", "⭐",
    )

    private val RULES = listOf(
        listOf("air mineral", "mineral", "aqua", "air putih") to "💧",
        listOf("pedas", "spicy", "cabe", "cabai", "sambal", "hot lava", "lava") to "🌶️",
        listOf("rumput laut", "nori", "seaweed") to "🌿",
        listOf("barbeque", "barbecue", "bbq") to "🍖",
        listOf("keju", "cheese") to "🧀",
        listOf("jeruk", "orange", "lemon") to "🍹",
        listOf("kopi", "coffee") to "☕",
        listOf("teh", "tea", "boba", "milk", "susu") to "🧋",
        listOf("jus", "juice", "soda", "es ", "minum") to "🥤",
        listOf("kentang", "fries", "potato") to "🍟",
        listOf("burger") to "🍔",
        listOf("nasi", "rice") to "🍚",
        listOf("mie", "mi ", "noodle") to "🍜",
        listOf("ayam", "chicken", "wing") to "🍗",
        listOf("roll", "wrap", "kebab", "burrito") to "🌯",
    )

    fun guess(name: String, category: String = ""): String {
        val n = " " + name.lowercase() + " "
        RULES.firstOrNull { (keys, _) -> keys.any { n.contains(it) } }?.let { return it.second }
        val c = category.lowercase()
        return when {
            c.contains("minum") || c.contains("drink") -> "🥤"
            else -> "🌯"
        }
    }

    /** Emoji in front of a category header of the menu grid. */
    fun category(name: String): String {
        val c = " " + name.lowercase() + " "
        return when {
            listOf("minum", "drink", "air").any { c.contains(it) } -> "💧"
            listOf("ayam", "chicken", "wing").any { c.contains(it) } -> "🍗"
            listOf("potato", "kentang", "fries").any { c.contains(it) } -> "🍟"
            listOf("roll", "wrap", "kebab").any { c.contains(it) } -> "🌯"
            else -> guess(name)
        }
    }
}

/** Categories (in display order) and items (in display order within their category). */
data class Menu(val categories: List<String>, val items: List<MenuItem>) {
    fun itemsIn(category: String) = items.filter { it.category == category }

    /** Active items grouped by category in display order; empty categories left out (menu grid). */
    fun sections(): List<Pair<String, List<MenuItem>>> {
        val cats = (categories + items.map { it.category }).distinct()
        return cats.mapNotNull { c -> items.filter { it.active && it.category == c }.takeIf { it.isNotEmpty() }?.let { c to it } }
    }
}

/** Shop menu kept in menu.json in app storage and edited in the "Menu" screen. */
object MenuStore {
    /** Menu of a fresh install (owner's real structure); owner can change prices in "Atur menu". */
    val SEED = Menu(
        categories = listOf("Chickroll", "Ayam Gunting", "Crispy Potato", "Minuman"),
        items = listOf(
            MenuItem("seed-cr-lava", "Hot Lava", 25_000, "Chickroll", icon = "🌶️"),
            MenuItem("seed-cr-nori", "Rumput Laut", 25_000, "Chickroll", icon = "🌿"),
            MenuItem("seed-cr-bbq", "Barbeque", 25_000, "Chickroll", icon = "🍖"),
            MenuItem("seed-ag-lava", "Hot Lava", 25_000, "Ayam Gunting", icon = "🌶️"),
            MenuItem("seed-ag-nori", "Rumput Laut", 25_000, "Ayam Gunting", icon = "🌿"),
            MenuItem("seed-ag-bbq", "Barbeque", 25_000, "Ayam Gunting", icon = "🍖"),
            MenuItem("seed-cp-lava", "Hot Lava", 20_000, "Crispy Potato", icon = "🌶️"),
            MenuItem("seed-cp-nori", "Rumput Laut", 20_000, "Crispy Potato", icon = "🌿"),
            MenuItem("seed-cp-bbq", "Barbeque", 20_000, "Crispy Potato", icon = "🍖"),
            MenuItem("seed-air", "Air Mineral", 5_000, "Minuman", icon = "💧"),
        ),
    )

    private val writer = Executors.newSingleThreadExecutor()
    private lateinit var file: File
    private val _menu = MutableStateFlow(SEED)
    val menu: StateFlow<Menu> = _menu

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "menu.json")
        _menu.value = load() ?: SEED.also { save(it) }
    }

    @Synchronized
    private fun update(f: (Menu) -> Menu) {
        val m = f(_menu.value)
        // Every item's category must exist.
        val cats = (m.categories + m.items.map { it.category }).distinct()
        val fixed = m.copy(categories = cats)
        if (fixed == _menu.value) return
        _menu.value = fixed
        writer.execute { save(fixed) }
        Sync.onLocalMenuEdit()
    }

    /** Menu received from the shop database: replaces the local one without marking it edited. */
    @Synchronized
    fun replaceFromServer(m: Menu) {
        val cats = (m.categories + m.items.map { it.category }).distinct()
        val fixed = m.copy(categories = cats)
        if (fixed == _menu.value) return
        _menu.value = fixed
        writer.execute { save(fixed) }
    }

    fun newId(): String = UUID.randomUUID().toString()

    fun upsertItem(item: MenuItem) = update { m ->
        val i = m.items.indexOfFirst { it.id == item.id }
        m.copy(items = if (i < 0) m.items + item else m.items.toMutableList().also { it[i] = item })
    }

    fun deleteItem(id: String) = update { m -> m.copy(items = m.items.filterNot { it.id == id }) }

    fun setActive(id: String, active: Boolean) = update { m ->
        m.copy(items = m.items.map { if (it.id == id) it.copy(active = active) else it })
    }

    /** Moves an item up (-1) or down (+1) within its category. */
    fun moveItem(id: String, delta: Int) = update { m ->
        val item = m.items.firstOrNull { it.id == id } ?: return@update m
        val same = m.items.filter { it.category == item.category }
        val pos = same.indexOf(item)
        val target = same.getOrNull(pos + delta) ?: return@update m
        val list = m.items.toMutableList()
        val a = list.indexOf(item)
        val b = list.indexOf(target)
        list[a] = target; list[b] = item
        m.copy(items = list)
    }

    fun addCategory(name: String) = update { m ->
        val n = name.trim()
        if (n.isEmpty() || m.categories.any { it.equals(n, ignoreCase = true) }) m else m.copy(categories = m.categories + n)
    }

    fun renameCategory(old: String, new: String) = update { m ->
        val n = new.trim()
        if (n.isEmpty() || m.categories.any { it != old && it.equals(n, ignoreCase = true) }) m
        else m.copy(
            categories = m.categories.map { if (it == old) n else it },
            items = m.items.map { if (it.category == old) it.copy(category = n) else it },
        )
    }

    /** Deletes a category only when it has no items. */
    fun deleteCategory(name: String) = update { m ->
        if (m.items.any { it.category == name }) m else m.copy(categories = m.categories - name)
    }

    fun moveCategory(name: String, delta: Int) = update { m ->
        val i = m.categories.indexOf(name)
        val j = i + delta
        if (i < 0 || j !in m.categories.indices) m
        else m.copy(categories = m.categories.toMutableList().also { it[i] = it[j]; it[j] = name })
    }

    private fun load(): Menu? = try {
        if (!file.exists()) null else {
            val o = JSONObject(file.readText())
            val cats = o.getJSONArray("categories").let { a -> List(a.length()) { a.getString(it) } }
            val items = o.getJSONArray("items").let { a ->
                List(a.length()) { i ->
                    val x = a.getJSONObject(i)
                    MenuItem(
                        id = x.getString("id"),
                        name = x.getString("name"),
                        price = x.getLong("price"),
                        category = x.getString("category"),
                        active = x.optBoolean("active", true),
                        icon = x.optString("icon"),
                    )
                }
            }
            Menu(cats, items)
        }
    } catch (e: Exception) {
        null
    }

    private fun save(m: Menu) {
        val o = JSONObject()
            .put("categories", JSONArray(m.categories))
            .put(
                "items",
                JSONArray().apply {
                    m.items.forEach {
                        put(
                            JSONObject().put("id", it.id).put("name", it.name).put("price", it.price)
                                .put("category", it.category).put("active", it.active).put("icon", it.icon),
                        )
                    }
                },
            )
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}
