package ca.phantomnomad.larderlists

import ca.phantomnomad.larderlists.domain.Plu
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluTest {
    @Test
    fun produceCodesAreTellable() {
        assertTrue(Plu.looksLikePlu("4011"))
        assertTrue(Plu.looksLikePlu("94011"))
        assertTrue(Plu.looksLikePlu("84011"))
        assertFalse(Plu.looksLikePlu("40111")) // 5 digits not starting with 8 or 9
        assertFalse(Plu.looksLikePlu("064100104326")) // a UPC
        assertFalse(Plu.looksLikePlu("40a1"))
    }

    @Test
    fun theListHasBananasAndCorn() {
        val table = File("src/main/assets/plu.tsv").readLines().filter { !it.startsWith("#") }.associate { it.substringBefore('\t') to it.split('\t') }
        assertTrue(table.size > 1400)
        assertTrue(table["4011"]!![1] == "Bananas")
        assertTrue(table["4077"]!![2].contains("White"))
        assertTrue(table.values.all { it.size == 5 })
    }
}
