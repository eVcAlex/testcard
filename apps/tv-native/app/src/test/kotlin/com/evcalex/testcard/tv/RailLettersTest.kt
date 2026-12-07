package com.evcalex.testcard.tv

import com.evcalex.testcard.tv.ui.sections.railLetters
import org.junit.Assert.assertEquals
import org.junit.Test

/** The closed rail's two letters: a shared country code is skipped, so a provider's UK lists are not all "UK". */
class RailLettersTest {
    @Test
    fun aLeadingCountryCodeIsSkipped() {
        assertEquals("Ge", railLetters("UK General"))
        assertEquals("SP", railLetters("UK | SPORT"))
        assertEquals("NF", railLetters("USA NFL"))
    }

    @Test
    fun anythingElseKeepsItsFirstTwoLetters() {
        assertEquals("UF", railLetters("UFC PPV"))
        assertEquals("F1", railLetters("F1 and MotoGP"))
        assertEquals("Eu", railLetters("Euroleague"))
        assertEquals("UK", railLetters("UK"))
        assertEquals("Ac", railLetters("Account Information"))
    }
}
