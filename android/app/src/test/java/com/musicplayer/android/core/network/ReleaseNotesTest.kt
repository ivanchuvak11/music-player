package com.musicplayer.android.core.network

import org.junit.Assert.*
import org.junit.Test

class ReleaseNotesTest {
    @Test
    fun prefersLocalizedUserSectionAndExcludesUpgradeDirections() {
        val body = """
            ## Що нового
            - Шапка більше не перекриває текст.
            - Підготовлено рейтинги за країнами.
            ## What's new
            - The header no longer covers text.
            - Regional charts are prepared.
            ## Як оновити
            Check version and install the file.
        """.trimIndent()
        assertEquals(listOf("Шапка більше не перекриває текст.", "Підготовлено рейтинги за країнами."), ReleaseNotes.parse(body, "uk-UA"))
        assertEquals(listOf("The header no longer covers text.", "Regional charts are prepared."), ReleaseNotes.parse(body, "en-US"))
        assertEquals(2, ReleaseNotes.parse(body, "pl").size)
    }

    @Test
    fun removesDeveloperSectionsAndCodeWithoutDiscardingUsefulBullets() {
        val body = """
            ## Що нового
            - **Простіший пошук** пісень.
            - fix(search): refactor backend
            - See [readable details](https://example.invalid/news).
            ```kotlin
            - This must never be rendered
            ```
            <details>
            hidden developer content
            </details>
            - Покращено навігацію.
            ## Technical
            - SHA256: abc
            - private code
        """.trimIndent()
        assertEquals(
            listOf("Простіший пошук пісень.", "See readable details.", "Покращено навігацію."),
            ReleaseNotes.parse(body, "uk")
        )
    }

    @Test
    fun legacyNotesArePlainAndUntrustedUrlsAreNotRendered() {
        val body = """
            ## Changes
            - Better browsing on small screens.
            - [Read news](https://example.invalid) about faster navigation.
            - **New playlists**.
            - ![image](https://example.invalid/image.png)
            - https://example.invalid/file
            - `run this`
            - `malformed code
            - gh release create fixture
            - Improved library <b>view</b>.
            ## Installation
            - Download the apk
            - hidden internal instructions
        """.trimIndent()
        assertEquals(listOf(
            "Better browsing on small screens.",
            "Read news about faster navigation.",
            "New playlists.",
            "Improved library view."
        ), ReleaseNotes.parse(body, "en"))
    }

    @Test
    fun technicalOnlyBodyProducesNoNotesRatherThanFakeClaims() {
        assertTrue(ReleaseNotes.parse("", "uk").isEmpty())
        assertTrue(ReleaseNotes.parse("null", "uk").isEmpty())
        assertTrue(ReleaseNotes.parse("## Build\n- gh release create\n## Assets\n- app.apk", "en").isEmpty())
        assertTrue(ReleaseNotes.parse("## What's new\n## How to update\n- Click install", "en").isEmpty())
    }

    @Test
    fun boundedAndDeduplicatedEvenWhenNotesAreHuge() {
        val longDescription = "Readable text " + "more details ".repeat(2000)
        val body = "- " + longDescription + "\n" + (1..80).joinToString("\n") { "- Unique improvement $it" }
        val notes = ReleaseNotes.parse(body, "en")
        assertTrue(notes.size <= ReleaseNotes.MAX_ITEMS)
        assertTrue(notes.all { it.length <= ReleaseNotes.MAX_ITEM_LENGTH })
        assertTrue(notes.first().endsWith("…"))
        assertEquals(listOf("Same improvement."), ReleaseNotes.parse("- Same improvement.\n- Same improvement.", "en"))
    }

    @Test
    fun stripInvisibleControlCharactersAndMarkup() {
        val body = "- **Music** \u202Eplayback improved.\n- Keep navigation clean. <!-- private -->\n- `code`"
        val notes = ReleaseNotes.parse(body, "en")
        assertEquals(listOf("Music playback improved.", "Keep navigation clean."), notes)
        assertTrue(notes.none { it.contains('\u202E') })
    }
}
