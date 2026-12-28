package com.musicplayer.android.core.download

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Writes ID3v2.3 UTF-16LE text frames (TIT2, TPE1) and front-cover APIC JPEG frames
 * into MP3 files while preserving all other existing ID3v2.3/v2.4 frames.
 */
object Mp3Id3Tagger {
    private const val TAG = "Mp3Id3Tagger"
    private val REPLACED_ID3_FRAMES = setOf("TIT2", "TPE1", "APIC")

    /**
     * Parses existing ID3v2.3 / ID3v2.4 frames (such as TALB, TYER, TCON, TRCK) so updating
     * TIT2/TPE1/APIC never destroys existing metadata.
     */
    private fun copyPreservedId3Frames(
        audioFile: File,
        majorVersion: Int,
        tagBodySize: Int,
        out: ByteArrayOutputStream
    ) {
        if (majorVersion != 3 && majorVersion != 4) return
        if (tagBodySize <= 0 || tagBodySize > 20 * 1024 * 1024) return
        val tagBody = try {
            audioFile.inputStream().use { input ->
                var skipped = 0L
                while (skipped < 10L) {
                    val s = input.skip(10L - skipped)
                    if (s <= 0L) {
                        if (input.read() == -1) return
                        skipped++
                    } else {
                        skipped += s
                    }
                }
                val buf = ByteArray(tagBodySize)
                var offset = 0
                while (offset < tagBodySize) {
                    val read = input.read(buf, offset, tagBodySize - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset < tagBodySize) buf.copyOf(offset) else buf
            }
        } catch (_: Exception) {
            return
        }

        var pos = 0
        while (pos + 10 <= tagBody.size) {
            // Zero padding reached
            if (tagBody[pos].toInt() == 0 && tagBody[pos + 1].toInt() == 0 &&
                tagBody[pos + 2].toInt() == 0 && tagBody[pos + 3].toInt() == 0
            ) {
                break
            }
            val frameId = String(tagBody, pos, 4, Charsets.ISO_8859_1)
            val validId = frameId.all { it in 'A'..'Z' || it in '0'..'9' }
            if (!validId) break

            val frameSize = if (majorVersion == 4) {
                ((tagBody[pos + 4].toInt() and 0x7F) shl 21) or
                    ((tagBody[pos + 5].toInt() and 0x7F) shl 14) or
                    ((tagBody[pos + 6].toInt() and 0x7F) shl 7) or
                    (tagBody[pos + 7].toInt() and 0x7F)
            } else {
                ((tagBody[pos + 4].toInt() and 0xFF) shl 24) or
                    ((tagBody[pos + 5].toInt() and 0xFF) shl 16) or
                    ((tagBody[pos + 6].toInt() and 0xFF) shl 8) or
                    (tagBody[pos + 7].toInt() and 0xFF)
            }
            if (frameSize < 0 || pos + 10 + frameSize > tagBody.size) break

            if (frameId !in REPLACED_ID3_FRAMES) {
                out.write(tagBody, pos, 4)
                writeBigEndianInt(out, frameSize)
                out.write(tagBody[pos + 8].toInt() and 0xFF)
                out.write(tagBody[pos + 9].toInt() and 0xFF)
                out.write(tagBody, pos + 10, frameSize)
            }
            pos += 10 + frameSize
        }
    }

    /**
     * Embeds ID3v2.3 UTF-16LE TIT2, TPE1, and optional JPEG APIC cover art ONLY into real MP3 files,
     * preserving existing ID3 frames such as TALB, TYER, TCON, etc.
     */
    internal fun embedId3MetadataAndCoverIfMp3(
        audioFile: File,
        title: String,
        artist: String,
        jpegBytes: ByteArray?
    ): Boolean {
        if (!audioFile.exists() || audioFile.length() < 12L) return false
        val header = ByteArray(12)
        val readCount = try {
            audioFile.inputStream().use { it.read(header) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading audio header for ID3 check: ${e.message}")
            return false
        }
        if (readCount < 12) return false

        val isM4a = header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        val isWebm = (header[0].toInt() and 0xFF) == 0x1A &&
            (header[1].toInt() and 0xFF) == 0x45 &&
            (header[2].toInt() and 0xFF) == 0xDF &&
            (header[3].toInt() and 0xFF) == 0xA3
        val isOgg = header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
        val isFlac = header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
        val isRiff = header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()
        if (isM4a || isWebm || isOgg || isFlac || isRiff) return false

        val hasId3 = header[0] == 'I'.code.toByte() &&
            header[1] == 'D'.code.toByte() &&
            header[2] == '3'.code.toByte()
        val hasMpegSync = (header[0].toInt() and 0xFF) == 0xFF &&
            (header[1].toInt() and 0xE0) == 0xE0
        if (!hasId3 && !hasMpegSync) return false

        val oldMajorVersion = if (hasId3) header[3].toInt() and 0xFF else 0
        val oldTagBodySize = if (hasId3) {
            ((header[6].toInt() and 0x7F) shl 21) or
                ((header[7].toInt() and 0x7F) shl 14) or
                ((header[8].toInt() and 0x7F) shl 7) or
                (header[9].toInt() and 0x7F)
        } else 0
        val audioOffset = if (hasId3) {
            val hasFooter = (header[5].toInt() and 0x10) != 0
            val totalTagSize = 10L + oldTagBodySize.toLong() + (if (hasFooter) 10L else 0L)
            if (totalTagSize >= audioFile.length()) return false
            totalTagSize
        } else {
            0L
        }

        val framesStream = ByteArrayOutputStream()
        if (hasId3 && oldTagBodySize > 0) {
            copyPreservedId3Frames(audioFile, oldMajorVersion, oldTagBodySize, framesStream)
        }
        if (title.isNotBlank()) {
            writeId3TextFrame(framesStream, "TIT2", title.trim())
        }
        if (artist.isNotBlank()) {
            writeId3TextFrame(framesStream, "TPE1", artist.trim())
        }
        if (jpegBytes != null && jpegBytes.size > 500) {
            writeId3ApicFrame(framesStream, jpegBytes)
        }
        val framesBytes = framesStream.toByteArray()
        if (framesBytes.isEmpty()) return false

        val id3Header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            0x03, 0x00, // ID3v2.3
            0x00,       // flags
            ((framesBytes.size ushr 21) and 0x7F).toByte(),
            ((framesBytes.size ushr 14) and 0x7F).toByte(),
            ((framesBytes.size ushr 7) and 0x7F).toByte(),
            (framesBytes.size and 0x7F).toByte()
        )

        val tmpFile = File(audioFile.parentFile ?: return false, "${audioFile.name}.id3tmp")
        return try {
            FileOutputStream(tmpFile).use { out ->
                out.write(id3Header)
                out.write(framesBytes)
                audioFile.inputStream().use { input ->
                    var skipped = 0L
                    while (skipped < audioOffset) {
                        val s = input.skip(audioOffset - skipped)
                        if (s <= 0L) {
                            if (input.read() == -1) break
                            skipped++
                        } else {
                            skipped += s
                        }
                    }
                    val buf = ByteArray(65536)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                    }
                }
                out.flush()
            }
            if (tmpFile.length() <= id3Header.size + framesBytes.size) {
                tmpFile.delete()
                return false
            }
            val replaced = if (tmpFile.renameTo(audioFile)) {
                true
            } else {
                val backup = File(audioFile.parentFile, "${audioFile.name}.id3bak")
                if (backup.exists()) backup.delete()
                if (audioFile.renameTo(backup)) {
                    if (tmpFile.renameTo(audioFile)) {
                        backup.delete()
                        true
                    } else {
                        backup.renameTo(audioFile)
                        tmpFile.delete()
                        false
                    }
                } else {
                    tmpFile.delete()
                    false
                }
            }
            replaced
        } catch (e: Exception) {
            Log.w(TAG, "Failed embedding ID3v2.3 metadata into ${audioFile.name}: ${e.message}")
            if (tmpFile.exists()) tmpFile.delete()
            false
        }
    }

    private fun writeId3TextFrame(out: ByteArrayOutputStream, frameId: String, text: String) {
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        val payloadSize = 1 + 2 + textBytes.size
        out.write(frameId.toByteArray(Charsets.ISO_8859_1), 0, 4)
        writeBigEndianInt(out, payloadSize)
        out.write(0)
        out.write(0)
        out.write(0x01) // UTF-16 with BOM
        out.write(0xFF) // BOM LE
        out.write(0xFE)
        out.write(textBytes)
    }

    private fun writeId3ApicFrame(out: ByteArrayOutputStream, jpegBytes: ByteArray) {
        val mimeBytes = "image/jpeg".toByteArray(Charsets.ISO_8859_1)
        val payloadSize = 1 + mimeBytes.size + 1 + 1 + 1 + jpegBytes.size
        out.write("APIC".toByteArray(Charsets.ISO_8859_1), 0, 4)
        writeBigEndianInt(out, payloadSize)
        out.write(0)
        out.write(0)
        out.write(0x00) // ISO-8859-1
        out.write(mimeBytes)
        out.write(0x00) // MIME terminator
        out.write(0x03) // Cover (front)
        out.write(0x00) // Empty description terminator
        out.write(jpegBytes)
    }

    private fun writeBigEndianInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
