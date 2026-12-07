package com.evcalex.testcard.core

import com.evcalex.testcard.core.text.plainTitle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Programme titles on the TV carry no emoji or pictograms, as on the desktop. */
class PlainTitleTest {
    @Test fun dividerArrowsAndStarsGoAndSpacesAreTidied() {
        assertEquals("", plainTitle("⬇️ ⬇️ ⬇️"))
        assertEquals("National Networks", plainTitle("⬇️ National Networks ⬇️"))
        assertEquals("Match of the Day", plainTitle("⚽ Match of the Day 🏆"))
        assertEquals("News at Ten", plainTitle("★ News  at   Ten ★"))
    }

    @Test fun anEpisodeNamedOnlyByItsCodeIsCalledByItsNumber() {
        assertEquals("Episode 1", com.evcalex.testcard.core.text.episodeLabel("S01E01", 1))
        assertEquals("Episode 3", com.evcalex.testcard.core.text.episodeLabel("Hey A.J.! - S01E03", 3))
        assertEquals("Episode 4", com.evcalex.testcard.core.text.episodeLabel("Ep. 4", 4))
        assertEquals("Episode 2", com.evcalex.testcard.core.text.episodeLabel("  ", 2))
        assertEquals("Little Black Dress", com.evcalex.testcard.core.text.episodeLabel("4K-OSN+ - Show (2021) (US) - S01E02 - Little Black Dress", 2))
        assertEquals("The Pilot", com.evcalex.testcard.core.text.episodeLabel("The Pilot", 1))
        assertEquals("Episode 7: The Return", com.evcalex.testcard.core.text.episodeLabel("Episode 7: The Return", 7))
    }

    @Test fun ordinaryTitlesAreUntouched() {
        assertEquals("Shrek the Third", plainTitle("Shrek the Third"))
        assertEquals("Naruto: Shippuden (S2 E4) - épisode", plainTitle("Naruto: Shippuden (S2 E4) - épisode"))
        assertEquals("NFL on 5 - London Game", plainTitle("NFL on 5 - London Game"))
    }
}
