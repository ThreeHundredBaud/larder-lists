package ca.phantomnomad.larderlists

import ca.phantomnomad.larderlists.domain.PackSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackSizeTest {
    @Test
    fun readsCounts() {
        assertEquals(18, PackSize.read("18 eggs", "Large eggs"))
        assertEquals(18, PackSize.read("18 large eggs", null))
        assertEquals(18, PackSize.read(null, "Gray Ridge Large White Eggs 18 pack"))
        assertEquals(12, PackSize.read("12 x 355 mL", "Coca-Cola"))
        assertEquals(6, PackSize.read("6x100g", null))
        assertEquals(24, PackSize.read("24ct", null))
        assertEquals(12, PackSize.read(null, "Free range eggs, carton of 12"))
        assertEquals(18, PackSize.read("18", "Eggs"))
        assertEquals(12, PackSize.read(null, "12 Free Run Brown Eggs"))
    }

    @Test
    fun weightsAreOneThing() {
        assertNull(PackSize.read("500 g", "Bacon"))
        assertNull(PackSize.read("2 L", "Milk"))
        assertNull(PackSize.read(null, "Ground beef"))
        assertNull(PackSize.read("1", null))
        assertNull(PackSize.read(null, "7up"))
    }
}
