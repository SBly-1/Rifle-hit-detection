package journal.training

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EquipmentCardsTest {
    @Test fun duplicateLegacyNamesRetainOrderAndIndependentDetailsAfterEditing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "equipment-test-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
        try {
            for (kind in EquipmentKind.entries) {
                prefs.edit().putString(kind.legacyKey, " Same \n\nSame").apply()
                val store = EquipmentCards(prefs, kind)
                val (first, second) = store.read()
                assertEquals(first.name, second.name)
                assertNotEquals(first.id, second.id)
                val values = kind.fields.associateWith {
                    when (it) {
                        EquipmentField.Name -> "Renamed"
                        EquipmentField.Year -> "2022"
                        EquipmentField.WeaponWeight, EquipmentField.PelletWeight, EquipmentField.Diameter -> "1,25"
                        EquipmentField.Notes -> "Line one\nLine two"
                        else -> "Test ${it.name}"
                    }
                }
                val edited = second.copy(values = values)
                store.save(edited, adding = false)
                val reopened = EquipmentCards(prefs, kind)
                assertEquals(listOf(first.id, second.id), reopened.read().map { it.id })
                assertEquals(edited, reopened.read()[1])
                assertEquals("Same", reopened.read()[0].name)
                reopened.delete(second.id)
                reopened.save(edited, adding = false)
                assertEquals(listOf(first.id), reopened.read().map { it.id })
                reopened.delete(first.id)
                assertTrue(EquipmentCards(prefs, kind).read().isEmpty())
            }
        } finally {
            context.deleteSharedPreferences(file)
        }
    }
}
