package ca.phantomnomad.larderlists

import ca.phantomnomad.larderlists.domain.NameLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameLanguageTest {
    @Test
    fun englishNamesPass() {
        for (name in listOf(
            "Old cheddar cheese", "2% Milk", "Whole wheat bread", "Kraft Dinner Original", "Peanut butter",
            "La Molisana spaghetti", "Del Monte peaches", "Cheez Whiz", "Diet Coke", "Organic baby spinach",
            "Jalapeño chips", "Café latte", "Crème brûlée yogurt", "Medium salsa", "Nature Valley granola bars",
        )) assertFalse(name, NameLanguage.looksNotEnglish(name))
    }

    @Test
    fun otherLanguagesAreCaught() {
        for (name in listOf(
            "Fromage cheddar fort", "Lait 2 %", "Pain de blé entier", "Céréales croquantes", "Jus d'orange sans pulpe",
            "Queso fresco", "Leche entera", "Salsa de tomate", "Formaggio grattugiato", "Käse mit Kräutern",
            "Молоко", "Γιαούρτι", "辛ラーメン", "김치",
        )) assertTrue(name, NameLanguage.looksNotEnglish(name))
    }

    @Test
    fun onlyEnglishIsGuessed() {
        assertTrue(NameLanguage.looksWrong("Fromage cheddar", "en"))
        assertFalse(NameLanguage.looksWrong("Fromage cheddar", "fr"))
    }

    @Test
    fun languageNames() {
        assertEquals("Spanish", NameLanguage.languageName("es"))
        assertEquals("French", NameLanguage.languageName("fr"))
        assertNull(NameLanguage.languageName(""))
        assertNull(NameLanguage.languageName("not a code"))
    }
}
