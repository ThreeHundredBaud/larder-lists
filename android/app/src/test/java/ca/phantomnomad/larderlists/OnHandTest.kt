package ca.phantomnomad.larderlists

import ca.phantomnomad.larderlists.domain.OnHand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnHandTest {
    @Test
    fun findsTheSameThing() {
        assertTrue(OnHand.sameThing("Bacon", "Maple bacon"))
        assertTrue(OnHand.sameThing("Maple Leaf Ready Crisp Bacon 375 g", "Bacon"))
        assertTrue(OnHand.sameThing("bacon", "BACON"))
        assertTrue(OnHand.sameThing("Chicken breast", "Chicken Breasts, 2 kg"))
        assertTrue(OnHand.sameThing("Tomatoes", "Tomato"))
        assertTrue(OnHand.sameThing("Berries", "Frozen mixed berry"))
    }

    @Test
    fun leavesDifferentThingsAlone() {
        assertFalse(OnHand.sameThing("Maple syrup", "Maple bacon"))
        assertFalse(OnHand.sameThing("Milk", "Chocolate chips"))
        assertFalse(OnHand.sameThing("Bacon", ""))
        assertFalse(OnHand.sameThing("500 g", "Bacon"))
    }
}
