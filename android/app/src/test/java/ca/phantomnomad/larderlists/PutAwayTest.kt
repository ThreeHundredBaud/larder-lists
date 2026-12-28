package ca.phantomnomad.larderlists

import ca.phantomnomad.larderlists.data.ListType
import ca.phantomnomad.larderlists.data.ShoppingList
import ca.phantomnomad.larderlists.domain.PutAway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PutAwayTest {
    private fun inv(id: String, name: String) = ShoppingList(id, name, ListType.INVENTORY, false, 0L)
    private val all = listOf(inv("p", "Pantry"), inv("f", "Freezer"), inv("v", "Fresh fruit & veg"))

    private fun guess(name: String, aisle: String? = null, alreadyIn: List<String> = emptyList(), last: String? = null) =
        PutAway.guess(name, aisle, all, alreadyIn, last)

    @Test
    fun guessesFromNameAndAisle() {
        assertEquals("f", guess("Frozen peas"))
        assertEquals("f", guess("Bacon")) // no fridge list: meat goes to the freezer
        assertEquals("v", guess("Bananas", "Produce"))
        assertEquals("p", guess("Spaghetti", "Pasta & rice"))
        assertNull(guess("Paper towels", "Household"))
    }

    @Test
    fun whereItIsOrWasComesFirst() {
        assertEquals("p", guess("Bacon", alreadyIn = listOf("p")))
        assertEquals("v", guess("Spaghetti", last = "v"))
        assertEquals("f", guess("Frozen peas", last = "gone"))
    }

    @Test
    fun readsInventoryNames() {
        assertEquals(PutAway.Place.PRODUCE, PutAway.placeOf("Fresh fruit & veg"))
        assertEquals(PutAway.Place.FREEZER, PutAway.placeOf("Chest freezer"))
        assertEquals(PutAway.Place.FRIDGE, PutAway.placeOf("Fridge"))
    }
}
