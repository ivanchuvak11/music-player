package com.musicplayer.android.core.audio

import java.net.URI

/**
 * Pure RFC 8216 HLS manifest validator and strict URL classifier.
 *
 * Guarantees:
 * - Relative segment/init/variant URIs are resolved against the playlist base URL
 * - `#EXT-X-KEY:METHOD=NONE` is accepted as unencrypted (RFC 8216 §6.3.6)
 * - Master playlists are recursively validated against their child media playlists
 * - URL classification inspects URI path/host only (never substring matches in query params)
 */
object HlsManifestValidator {

    enum class HlsValidationResult {
        VALID_UNENCRYPTED,
        ENCRYPTED_DRM,
        INVALID
    }

    private val KEY_METHOD_REGEX = Regex("""METHOD\s*=\s*([A-Z0-9-]+)""", RegexOption.IGNORE_CASE)
    private val URI_ATTR_REGEX = Regex("""URI\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)

    fun isHlsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val trimmed = url.trim()
            val parsed = URI(trimmed)
            val path = parsed.rawPath.orEmpty()
            path.endsWith(".m3u8", ignoreCase = true)
        } catch (_: Exception) {
            url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)
        }
    }

    fun isDirectGoogleVideoUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val host = URI(url.trim()).host ?: return false
            host.equals("googlevideo.com", ignoreCase = true) ||
                host.endsWith(".googlevideo.com", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun resolveUri(rawEntry: String, baseUrl: String): String? {
        val clean = rawEntry.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true)
        ) {
            return clean
        }
        return try {
            val resolved = URI(baseUrl.trim()).resolve(clean).toString()
            if (resolved.startsWith("http://", ignoreCase = true) ||
                resolved.startsWith("https://", ignoreCase = true)
            ) {
                resolved
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun extractReferencedUris(playlistText: String, baseUrl: String): List<String> {
        val result = mutableListOf<String>()
        for (rawLine in playlistText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith('#')) {
                if (line.startsWith("#EXT-X-MAP", ignoreCase = true) ||
                    line.startsWith("#EXT-X-MEDIA", ignoreCase = true) ||
                    line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)
                ) {
                    URI_ATTR_REGEX.findAll(line).forEach { match ->
                        resolveUri(match.groupValues[1], baseUrl)?.let(result::add)
                    }
                }
            } else {
                resolveUri(line, baseUrl)?.let(result::add)
            }
        }
        return result
    }

    fun extractMediaSegmentUris(playlistText: String, baseUrl: String): List<String> {
        val result = mutableListOf<String>()
        for (rawLine in playlistText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            resolveUri(line, baseUrl)?.let(result::add)
        }
        return result
    }

    fun hasUnsupportedEncryption(playlistText: String): Boolean {
        for (rawLine in playlistText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.contains("skd://", ignoreCase = true)) {
                return true
            }
            if (line.startsWith("#EXT-X-KEY", ignoreCase = true) ||
                line.startsWith("#EXT-X-SESSION-KEY", ignoreCase = true)
            ) {
                val method = KEY_METHOD_REGEX.find(line)?.groupValues?.getOrNull(1) ?: return true
                if (!method.equals("NONE", ignoreCase = true)) {
                    return true
                }
            }
        }
        return false
    }

    fun isMasterPlaylist(playlistText: String): Boolean {
        return playlistText.lineSequence().any { raw ->
            val line = raw.trim()
            line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) ||
                (line.startsWith("#EXT-X-MEDIA", ignoreCase = true) &&
                    line.contains("TYPE=AUDIO", ignoreCase = true))
        }
    }

    fun validateManifest(
        playlistText: String,
        baseUrl: String,
        fetchVariant: (String) -> String? = { null },
        maxDepth: Int = 2
    ): HlsValidationResult {
        val trimmed = playlistText.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!trimmed.startsWith("#EXTM3U", ignoreCase = true)) {
            return HlsValidationResult.INVALID
        }
        if (hasUnsupportedEncryption(trimmed)) {
            return HlsValidationResult.ENCRYPTED_DRM
        }
        if (isMasterPlaylist(trimmed)) {
            if (maxDepth <= 0) return HlsValidationResult.INVALID
            val variantUris = extractReferencedUris(trimmed, baseUrl).distinct()
            if (variantUris.isEmpty()) return HlsValidationResult.INVALID

            var sawEncrypted = false
            for (variantUrl in variantUris) {
                val childText = fetchVariant(variantUrl) ?: continue
                when (validateManifest(childText, variantUrl, fetchVariant, maxDepth - 1)) {
                    HlsValidationResult.VALID_UNENCRYPTED -> return HlsValidationResult.VALID_UNENCRYPTED
                    HlsValidationResult.ENCRYPTED_DRM -> sawEncrypted = true
                    HlsValidationResult.INVALID -> Unit
                }
            }
            return if (sawEncrypted) HlsValidationResult.ENCRYPTED_DRM else HlsValidationResult.INVALID
        }

        val segments = extractMediaSegmentUris(trimmed, baseUrl)
        return if (segments.isNotEmpty()) {
            HlsValidationResult.VALID_UNENCRYPTED
        } else {
            HlsValidationResult.INVALID
        }
    }
}
