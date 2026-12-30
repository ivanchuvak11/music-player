package com.musicplayer.android.core.search

import com.musicplayer.android.core.audio.AudioTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LocalTrackSearchTest {
    private val search = LocalTrackSearch()
    private fun track(id: String, title: String, artist: String) =
        AudioTrack(id, title, artist, "", isLocal = true)

    private val catalog = listOf(
        track("live", "Ніч над містом (Live)", "Квітка"),
        track("original", "Ніч над містом", "Квітка"),
        track("other", "Ніч над містом", "Луна"),
        track("kyiv", "Київ", "Ґанок"),
        track("variant", "Киів", "Інший"),
        track("cafe", "Café", "Rêve"),
        track("stars", "Сузір’я", "Дощ"),
        track("sun", "Solaris", "Pulse")
    )

    private suspend fun ids(q: String, tracks: List<AudioTrack> = catalog) =
        search.search(tracks, q).map { it.id }

    @Test fun exactMatchesBeatPrefixesAndKeepVersionsAndArtists() = runBlocking {
        assertEquals(listOf("original", "live"), ids("ніч над містом квітка"))
        assertEquals(listOf("live", "original"), ids("квітка ніч").sorted())
        assertEquals(listOf("live"), ids("ніч над містом live"))
        assertEquals(listOf("original", "other", "live"), ids("ніч над містом"))
        assertEquals(emptyList<String>(), ids("ніч ніч"))
        assertEquals(emptyList<String>(), ids("!!!"))
    }

    @Test fun ukrainianLettersStayDistinctAfterCanonicalComposition() = runBlocking {
        assertEquals(listOf("kyiv"), ids("киі\u0308в"))
        assertEquals(listOf("variant"), ids("Киів"))
        val rows = listOf(track("i", "Иод", ""), track("j", "Йод", ""))
        assertEquals(listOf("j"), ids("И\u0306од", rows))
        assertEquals(listOf("i"), ids("Иод", rows))
    }

    @Test fun tolerantFormsAreSecondaryToExactOnes() = runBlocking {
        val rows = listOf(track("bare", "Мята", ""), track("apostrophe", "М’ята", ""))
        assertEquals(listOf("apostrophe", "bare"), ids("М'ята", rows))
        assertEquals(listOf("bare", "apostrophe"), ids("Мята", rows))
        assertEquals(listOf("stars"), ids("сузіря"))
        assertEquals(listOf("cafe"), ids("cafe reve"))
        val punctuation = listOf(track("slash", "AC/DC", ""), track("compact", "ACDC", ""))
        assertEquals(listOf("slash"), ids("AC/DC", punctuation))
        assertEquals(listOf("compact"), ids("ACDC", punctuation))
        assertEquals(listOf("jp"), ids("東京", listOf(track("jp", "夜の東京", ""))))
    }

    @Test fun layoutAndTransliterationSupplementTheOriginal() = runBlocking {
        assertEquals(listOf("kyiv"), ids("kyyiv"))
        assertEquals(listOf("live", "original"), ids("rdsnrf").sorted())
        val rows = listOf(
            track("latin", "Ocean", ""),
            track("native", "щсуфт", ""),
            track("uk", "Вишнева Хвиля зорі", "Сонячна Іскра саду"),
            track("ua", "Глибока Вежа степу", "Нічна Брама світла")
        )
        assertEquals(listOf("native", "latin"), ids("щсуфт", rows))
        assertEquals(listOf("uk"), ids("vyshneva khvylia zori soniachna iskra sadu", rows))
        assertEquals(listOf("ua"), ids("ukb,jrf dt;f cntge ysxyf ,hfvf cdsnkf", rows))
    }

    @Test fun typoBudgetRequiresOtherTermsAndDoesNotFuzzShortQueries() = runBlocking {
        assertEquals(listOf("sun"), ids("solariz"))
        assertEquals(listOf("sun"), ids("soalris"))
        assertEquals(emptyList<String>(), ids("solariz noise"))
        assertEquals(emptyList<String>(), ids("solariz pulsx"))
        assertEquals(emptyList<String>(), ids("doщ"))
        assertEquals(listOf("wild"), ids("wld ember ward", listOf(track("wild", "Wild Ember", "Ward"))))
    }

    @Test fun stableIdsAreCaseSensitiveAndRefreshDoesNotReturnOldItems() = runBlocking {
        val first = track("a", "Solaris", "Pulse")
        val second = first.copy(id = "A")
        assertEquals(listOf("A", "a"), ids("solaris", listOf(first, second, first)))
        val renamed = first.copy(title = "Cloud")
        assertEquals(emptyList<String>(), ids("solaris", listOf(renamed)))
        assertSame(renamed, search.search(listOf(renamed), "cloud").single())
    }
}
