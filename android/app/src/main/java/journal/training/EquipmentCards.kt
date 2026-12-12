package journal.training

import android.content.SharedPreferences
import androidx.compose.ui.text.input.KeyboardType
import org.json.JSONArray
import org.json.JSONObject

internal enum class EquipmentField(val label: Int, val keyboard: KeyboardType = KeyboardType.Text) {
    Name(R.string.profile_item_name),
    Manufacturer(R.string.equipment_maker),
    Year(R.string.equipment_year, KeyboardType.Number),
    WeaponWeight(R.string.equipment_weapon_weight, KeyboardType.Decimal),
    Material(R.string.equipment_material),
    Type(R.string.equipment_pellet_type),
    Diameter(R.string.equipment_diameter, KeyboardType.Decimal),
    PelletWeight(R.string.equipment_pellet_weight, KeyboardType.Decimal),
    Lot(R.string.equipment_lot),
    Notes(R.string.equipment_notes),
}

internal enum class EquipmentKind(
    val legacyKey: String, val title: Int, val addLabel: Int, val cardLabel: Int, val deleteLabel: Int,
    val fields: List<EquipmentField>,
) {
    Weapon("rifles", R.string.profile_rifles, R.string.profile_add_weapon, R.string.equipment_weapon_card,
        R.string.equipment_delete_weapon, listOf(EquipmentField.Name, EquipmentField.Manufacturer, EquipmentField.Year,
            EquipmentField.WeaponWeight, EquipmentField.Material, EquipmentField.Notes)),
    Pellets("pellets", R.string.profile_pellets, R.string.profile_add_pellets, R.string.equipment_pellet_card,
        R.string.equipment_delete_pellets, listOf(EquipmentField.Name, EquipmentField.Manufacturer, EquipmentField.Type,
            EquipmentField.Diameter, EquipmentField.PelletWeight, EquipmentField.Lot, EquipmentField.Notes));

    val cardsKey = "${legacyKey}.cards"
}

internal data class EquipmentCard(val id: String, val values: Map<EquipmentField, String>) {
    val name get() = values[EquipmentField.Name].orEmpty()
}

internal class EquipmentCards(private val prefs: SharedPreferences, private val kind: EquipmentKind) {
    fun read(): List<EquipmentCard> = synchronized(prefs) {
        val json = prefs.getString(kind.cardsKey, null)
        if (json == null) {
            return@synchronized prefs.getString(kind.legacyKey, "").orEmpty().lineSequence().map(String::trim)
                .filter(String::isNotEmpty).mapIndexed { index, name ->
                    EquipmentCard("legacy-$index", mapOf(EquipmentField.Name to name))
                }.toList()
        }
        val rows = JSONArray(json)
        List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            EquipmentCard(row.getString("id"), kind.fields.associateWith { row.optString(it.name) })
        }
    }

    fun save(card: EquipmentCard, adding: Boolean) = update { cards ->
        val index = cards.indexOfFirst { it.id == card.id }
        if (index >= 0) cards[index] = card
        else if (adding) cards.add(card)
    }

    fun delete(id: String) = update { cards -> cards.removeAll { it.id == id } }

    private fun update(change: (MutableList<EquipmentCard>) -> Unit) = synchronized(prefs) {
        val cards = read().toMutableList()
        change(cards)
        val rows = JSONArray()
        for (card in cards) {
            val row = JSONObject().put("id", card.id)
            for ((field, value) in card.values) if (value.isNotEmpty()) row.put(field.name, value)
            rows.put(row)
        }
        // Replace the old list in the same preference edit, including when its last card is deleted.
        prefs.edit().putString(kind.cardsKey, rows.toString()).remove(kind.legacyKey).apply()
    }
}
