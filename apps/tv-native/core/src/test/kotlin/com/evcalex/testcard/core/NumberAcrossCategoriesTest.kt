package com.evcalex.testcard.core

import com.evcalex.testcard.core.normalise.Channel
import com.evcalex.testcard.core.normalise.numberAcrossCategories
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `numberAcrossCategories.test.ts`: a panel that numbers every category from 1 again gets its full list's numbers back. */
class NumberAcrossCategoriesTest {
    private var next = 0
    private fun page(vararg numbers: Int?) = numbers.map { n ->
        Channel("c${next++}", "s", "cat", "Name", "Name", null, null, n, null, emptyList(), null)
    }
    private fun numbers(pages: List<List<Channel>>) = pages.map { p -> p.map { it.channelNumber } }

    @Test
    fun everyCategoryStartingAtOneGivesBackTheFullListsNumbers() {
        assertEquals(listOf(listOf(1), listOf(2, 3, 4), listOf(5, 6)), numbers(numberAcrossCategories(listOf(page(1), page(1, 2, 3), page(1, 2)))))
    }

    @Test
    fun numbersAlreadyUniqueAreKept() {
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(10)), numbers(numberAcrossCategories(listOf(page(1, 2), page(3, 4), page(10)))))
    }

    @Test
    fun repeatsWithOnlyOneCategoryStartingAtOneAreKept() {
        assertEquals(listOf(listOf(1, 2), listOf(2, 3)), numbers(numberAcrossCategories(listOf(page(1, 2), page(2, 3)))))
    }

    @Test
    fun channelsWithNoNumberAreSkipped() {
        assertEquals(
            listOf(listOf(1, null, 3), emptyList(), listOf(4, 5)),
            numbers(numberAcrossCategories(listOf(page(1, null, 3), page(), page(1, 2)))),
        )
    }
}
