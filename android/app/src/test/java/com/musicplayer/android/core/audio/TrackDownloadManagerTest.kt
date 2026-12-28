package com.musicplayer.android.core.audio

import com.musicplayer.android.core.database.CachedTrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import com.musicplayer.android.core.download.TrackDownloadManager

class TrackDownloadManagerTest {

    @Test
    fun buildSafeTrackFileName_sanitizesForbiddenChars() {
        val name = TrackDownloadManager.buildSafeTrackFileName(
            artist = "Artist: A/B",
            title = "Song? *Live*",
            fallbackId = "youtube_123"
        )
        assertEquals("Artist_ A_B - Song_ _Live_.mp3", name)
    }

    @Test
    fun buildUniqueTrackFileName_distinguishesSameArtistAndTitle_andUsesDetectedExt() {
        val first = TrackDownloadManager.buildUniqueTrackFileName("Artist", "Home", "youtube_aaa", ".m4a")
        val second = TrackDownloadManager.buildUniqueTrackFileName("Artist", "Home", "soundcloud_bbb", ".mp3")
        assertFalse(first == second)
        assertTrue(first.endsWith(".m4a"))
        assertTrue(second.endsWith(".mp3"))
    }

    @Test
    fun parseAndValidateContentRange_acceptsMatchingAndRejectsMismatch() {
        assertEquals(0L..999L, TrackDownloadManager.parseAndValidateContentRange("bytes 0-999/5000", 0L, 5000L))
        assertEquals(1000L..1999L, TrackDownloadManager.parseAndValidateContentRange("bytes 1000-1999/*", 1000L, 5000L))
        assertNull(TrackDownloadManager.parseAndValidateContentRange(null, 0L, 5000L))
        assertNull(TrackDownloadManager.parseAndValidateContentRange("bytes 500-999/5000", 0L, 5000L))
        assertNull(TrackDownloadManager.parseAndValidateContentRange("bytes 0-999/9999", 0L, 5000L))
        assertNull(TrackDownloadManager.parseAndValidateContentRange("invalid", 0L, 5000L))
    }

    @Test
    fun cleanupOrphanTempFilesInDir_removesOnlyInactiveAppOwnedTempFiles() {
        val dir = java.nio.file.Files.createTempDirectory("tmp_cleanup_test").toFile()
        try {
            val orphan = File(dir, ".mp_dl_orphan.1.tmp").apply { writeText("old") }
            val active = File(dir, ".mp_dl_active.2.tmp").apply { writeText("active") }
            val foreign = File(dir, "other_app.tmp").apply { writeText("foreign") }

            val key = TrackDownloadManager.registerActiveTempFile(active)
            try {
                TrackDownloadManager.cleanupOrphanTempFilesInDir(dir)
            } finally {
                TrackDownloadManager.unregisterActiveTempFile(key)
            }

            assertFalse(orphan.exists())
            assertTrue(active.exists())
            assertTrue(foreign.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exactDisplayNameSelection_preventsWildcardCollisionInSqlite() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE audio (id INTEGER PRIMARY KEY, _display_name TEXT NOT NULL)")
                stmt.execute("INSERT INTO audio VALUES (1, 'Artist_A - Home.mp3')")
                stmt.execute("INSERT INTO audio VALUES (2, 'ArtistXA - Home.mp3')")
                stmt.execute("INSERT INTO audio VALUES (3, 'Artist_A - Home.flac')")
            }
            val (selection, args) = TrackDownloadManager.buildExactDisplayNameSelection("Artist_A - Home.mp3")
            val sqlSelection = selection.replace("_display_name", "_display_name")
            conn.prepareStatement("SELECT _display_name FROM audio WHERE $sqlSelection").use { ps ->
                args.forEachIndexed { i, arg -> ps.setString(i + 1, arg) }
                ps.executeQuery().use { rs ->
                    val matches = mutableListOf<String>()
                    while (rs.next()) matches.add(rs.getString(1))
                    assertEquals(listOf("Artist_A - Home.mp3"), matches)
                }
            }
        }
    }

    @Test
    fun doesCachedEntityMatchLocalTrack_matchesFileNameAndCleansUpDiskFile() {
        val tempFile = File.createTempFile("Artist - Track One", ".mp3")
        try {
            tempFile.writeBytes(ByteArray(52_000))
            val entity = CachedTrackEntity(
                id = "youtube_abc123",
                title = "Track One",
                artist = "Artist",
                localFilePath = tempFile.absolutePath,
                originalUrl = "https://youtube.com/watch?v=abc123",
                artworkUrl = null,
                durationMs = 210_000L,
                cachedAtTimestamp = 1_000L
            )
            val scannedLocal = AudioTrack(
                id = "local_77",
                title = "Track One",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/77",
                artworkUrl = null,
                durationMs = 210_000L,
                isLocal = true,
                isLiveStream = false
            )
            val unrelatedLocal = AudioTrack(
                id = "local_88",
                title = "Other Track",
                artist = "Other Artist",
                audioUrl = "content://media/external/audio/media/88",
                artworkUrl = null,
                durationMs = 180_000L,
                isLocal = true,
                isLiveStream = false
            )

            assertTrue(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, scannedLocal))
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, unrelatedLocal))

            val metadataOnly = entity.copy(localFilePath = null)
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(metadataOnly, scannedLocal))

            assertTrue(TrackDownloadManager.deleteDownloadedTrack(tempFile.absolutePath))
            assertFalse(tempFile.exists())
            assertFalse(TrackDownloadManager.deleteDownloadedTrack(tempFile.absolutePath))
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    @Test
    fun embedId3MetadataAndCoverIfMp3_preservesExistingTalbFrame_andSkipsNonMp3Containers() {
        val mp3File = File.createTempFile("sample_audio", ".mp3")
        val m4aFile = File.createTempFile("sample_audio", ".m4a")
        val webmFile = File.createTempFile("sample_audio", ".webm")
        try {
            // Build an existing ID3v2.3 tag containing a TALB ("My Album") frame
            val albumText = "My Album".toByteArray(Charsets.ISO_8859_1)
            val talbPayload = byteArrayOf(0x00) + albumText
            val talbFrame = "TALB".toByteArray(Charsets.ISO_8859_1) +
                byteArrayOf(0, 0, 0, talbPayload.size.toByte(), 0, 0) + talbPayload
            val oldId3Header = byteArrayOf(
                'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
                0x03, 0x00, 0x00,
                0, 0, 0, talbFrame.size.toByte()
            )
            val mp3Payload = ByteArray(1024) { if (it == 0) 0xFF.toByte() else if (it == 1) 0xFB.toByte() else 0x11 }
            mp3File.writeBytes(oldId3Header + talbFrame + mp3Payload)

            val fakeJpeg = ByteArray(700) { idx ->
                when (idx) {
                    0 -> 0xFF.toByte()
                    1 -> 0xD8.toByte()
                    else -> (idx and 0x7F).toByte()
                }
            }
            val embedded = TrackDownloadManager.embedId3MetadataAndCoverIfMp3(
                audioFile = mp3File,
                title = "Подих вітру",
                artist = "Alena Omargalieva",
                jpegBytes = fakeJpeg
            )
            assertTrue("Expected ID3v2.3 embed to succeed for MP3", embedded)
            val resultBytes = mp3File.readBytes()
            val asAscii = String(resultBytes, Charsets.ISO_8859_1)
            assertTrue("TALB frame must be preserved", asAscii.contains("TALB"))
            assertTrue("Album value must be preserved", asAscii.contains("My Album"))
            assertTrue("TIT2 frame missing", asAscii.contains("TIT2"))
            assertTrue("TPE1 frame missing", asAscii.contains("TPE1"))
            assertTrue("APIC frame missing", asAscii.contains("APIC"))

            val m4aBytes = byteArrayOf(
                0x00, 0x00, 0x00, 0x18,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte(),
                0x00, 0x00, 0x00, 0x00
            )
            m4aFile.writeBytes(m4aBytes)
            assertFalse(TrackDownloadManager.embedId3MetadataAndCoverIfMp3(m4aFile, "T", "A", fakeJpeg))
            assertTrue(m4aFile.readBytes().contentEquals(m4aBytes))

            val webmBytes = byteArrayOf(
                0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(),
                0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02
            )
            webmFile.writeBytes(webmBytes)
            assertFalse(TrackDownloadManager.embedId3MetadataAndCoverIfMp3(webmFile, "T", "A", fakeJpeg))
            assertTrue(webmFile.readBytes().contentEquals(webmBytes))
        } finally {
            mp3File.delete()
            m4aFile.delete()
            webmFile.delete()
        }
    }

    @Test
    fun ensureJpegBytes_rejectsHtmlPayload() {
        val html = "<html><body>" + "error ".repeat(150) + "</body></html>"
        assertNull(TrackDownloadManager.ensureJpegBytes(html.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun detectAudioContainer_identifiesValidAudioAndRejectsAviAndHtml() {
        val dir = java.nio.file.Files.createTempDirectory("container_test").toFile()
        try {
            fun write(name: String, bytes: ByteArray): File =
                File(dir, name).apply { writeBytes(bytes + ByteArray(60_000)) }

            assertEquals("audio/mp4" to ".m4a", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.m4a", byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte()))
            ))
            assertEquals("audio/webm" to ".webm", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.webm", byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0, 0, 0, 0))
            ))
            assertEquals("audio/ogg" to ".ogg", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.ogg", byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0))
            ))
            assertEquals("audio/flac" to ".flac", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.flac", byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0))
            ))
            assertEquals("audio/wav" to ".wav", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.wav", byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 0, 0, 0, 0, 'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()))
            ))
            assertEquals("audio/mpeg" to ".mp3", TrackDownloadManager.detectAudioContainerOrNull(
                write("s.mp3", byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64, 0, 0, 0, 0, 0, 0, 0, 0))
            ))

            val aviFile = write("fake.avi", byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 0, 0, 0, 0, 'A'.code.toByte(), 'V'.code.toByte(), 'I'.code.toByte(), ' '.code.toByte()))
            assertNull(TrackDownloadManager.detectAudioContainerOrNull(aviFile))
            assertFalse(TrackDownloadManager.isValidAudioFile(aviFile))

            val htmlFile = write("error.html", "<html><body>not audio</body></html>".toByteArray())
            assertFalse(TrackDownloadManager.isValidAudioFile(htmlFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun enrichLocalTracksWithCachedArtwork_batchIndexMatchesProperly() {
        val tempAudio = File.createTempFile("Artist - Cover Song", ".mp3")
        val tempCover = File.createTempFile("cover_song", ".jpg")
        try {
            tempAudio.writeBytes(ByteArray(52_000))
            tempCover.writeBytes(ByteArray(1_200))
            val coverUri = tempCover.toURI().toString()

            val cached = CachedTrackEntity(
                id = "youtube_xyz789",
                title = "Cover Song",
                artist = "Artist",
                localFilePath = tempAudio.absolutePath,
                originalUrl = "https://youtube.com/watch?v=xyz789",
                artworkUrl = coverUri,
                durationMs = 195_000L,
                cachedAtTimestamp = 2_000L
            )
            val localFromMediaStore = AudioTrack(
                id = "local_42",
                title = "Cover Song",
                artist = "Artist",
                audioUrl = "content://media/external/audio/media/42",
                artworkUrl = "content://media/external/audio/media/42",
                durationMs = 195_000L,
                isLocal = true
            )

            val enrichedList = TrackDownloadManager.enrichLocalTracksWithCachedArtwork(
                listOf(localFromMediaStore),
                listOf(cached)
            )
            assertEquals(1, enrichedList.size)
            assertEquals(coverUri, enrichedList[0].artworkUrl)
            assertNotNull(TrackDownloadManager.buildCachedArtworkIndex(listOf(cached)).findMatch(localFromMediaStore))
        } finally {
            tempAudio.delete()
            tempCover.delete()
        }
    }

    @Test
    fun doesCachedEntityMatchLocalTrack_rejectsUnknownArtistCoincidence() {
        val tempFile = File.createTempFile("Artist_Song_match", ".mp3")
        try {
            tempFile.writeBytes(ByteArray(60_000))
            val entity = CachedTrackEntity(
                id = "youtube_abc123",
                title = "Song",
                artist = "Artist",
                localFilePath = tempFile.absolutePath,
                originalUrl = "https://www.youtube.com/watch?v=abc123",
                artworkUrl = null,
                durationMs = 180_000L,
                cachedAtTimestamp = 0L
            )

            val unknownArtistTrack = AudioTrack(
                id = "local_2",
                title = "Song",
                artist = "<unknown>",
                audioUrl = "content://media/external/audio/media/2",
                durationMs = 179_000L,
                isLocal = true
            )
            assertFalse(TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, unknownArtistTrack))
        } finally {
            tempFile.delete()
        }
    }
}
