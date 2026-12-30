package com.musicplayer.android.core.network

import java.util.Locale

/** GitHub release bodies are untrusted text, not rendered HTML/Markdown or actionable links. */
internal object ReleaseNotes {
    const val MAX_ITEMS = 8
    const val MAX_ITEM_LENGTH = 240
    private const val MAX_BODY_LENGTH = 24_000

    private data class Section(val language: String?, val items: MutableList<String> = mutableListOf())

    fun parse(body: String, preferredLanguage: String): List<String> {
        if (body.isBlank() || body.trim().equals("null", ignoreCase = true)) return emptyList()
        val source = body.take(MAX_BODY_LENGTH)
        val sections = mutableListOf<Section>()
        val fallback = Section(language = null)
        var current: Section? = fallback
        var userHeadingSeen = false
        var fence: String? = null
        var htmlBlock: String? = null
        var comment = false
        for (raw in source.lineSequence()) {
            var line = raw.trim()
            if (comment) {
                if ("-->" !in line) continue
                line = line.substringAfter("-->").trim()
                comment = false
            }
            if ("<!--" in line) {
                val prefix = line.substringBefore("<!--")
                val rest = line.substringAfter("<!--")
                if ("-->" in rest) line = (prefix + rest.substringAfter("-->")).trim()
                else {
                    comment = true
                    line = prefix.trim()
                }
            }
            val lower = line.lowercase(Locale.ROOT)
            if (htmlBlock != null) {
                if (lower.contains("</" + htmlBlock + ">")) htmlBlock = null
                continue
            }
            val tag = listOf("details", "pre", "script", "style", "code").firstOrNull {
                lower.startsWith("<" + it)
            }
            if (tag != null) {
                if (!lower.contains("</" + tag + ">")) htmlBlock = tag
                continue
            }
            if (line.startsWith("```") || line.startsWith("~~~")) {
                val marker = line.take(3)
                if (fence == null) fence = marker
                else if (fence == marker) fence = null
                continue
            }
            if (fence != null || raw.startsWith("    ") || raw.startsWith("\t") || line.isBlank() ||
                line.startsWith(">") || line.startsWith("|")) continue

            val heading = HEADING.find(line)
            if (heading != null) {
                val label = heading.groupValues[1].trim().trim('#', '*', '_', ' ').lowercase(Locale.ROOT)
                val language = when {
                    label.startsWith("що нового") || label.startsWith("що змінилося") ||
                        label.startsWith("для користувач") -> "uk"
                    label.startsWith("what's new") || label.startsWith("what’s new") ||
                        label.startsWith("what is new") || label.startsWith("for users") -> "en"
                    else -> null
                }
                if (language != null) {
                    userHeadingSeen = true
                    current = Section(language).also(sections::add)
                } else {
                    // A subsequent heading terminates the explicit user section. Before it,
                    // only non-technical general sections are eligible fallback.
                    current = if (!userHeadingSeen && !technical(label)) fallback else null
                }
                continue
            }
            val section = current ?: continue
            if (section.items.size >= MAX_ITEMS) continue
            clean(line)?.let { if (it !in section.items) section.items.add(it) }
        }
        val preferred = preferredLanguage.lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        if (!userHeadingSeen) return fallback.items.toList()
        return sections.firstOrNull { it.language == preferred && it.items.isNotEmpty() }?.items?.toList()
            ?: sections.firstOrNull { it.items.isNotEmpty() }?.items?.toList()
            ?: emptyList()
    }

    private fun clean(raw: String): String? {
        if (technical(raw)) return null
        var text = raw.replace(BULLET, "")
        if (text.startsWith("[ ]") || text.startsWith("[x]", ignoreCase = true)) text = text.drop(3)
        text = text.replace(IMAGE, "")
            .replace(LINK, "$1")
            .replace(INLINE_CODE, "")
        if ("`" in text) return null // unmatched inline code marker: fail closed
        text = text.replace(HTML_TAG, "")
            .replace(URL, "")
            .replace(MARKUP, "")
            .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .replace(SPACES, " ")
            .trim()
            .trim('-', '–', '—', '·', '•', ' ', ':')
        if (text.length < 4 || text.none { it.isLetter() } || technical(text)) return null
        if (text.length <= MAX_ITEM_LENGTH) return text
        val prefix = text.take(MAX_ITEM_LENGTH - 1).trimEnd()
        val cut = prefix.lastIndexOf(' ').takeIf { it > MAX_ITEM_LENGTH / 2 } ?: prefix.length
        return prefix.take(cut).trimEnd() + "…"
    }

    private fun technical(raw: String): Boolean {
        val value = raw.trim().replace(BULLET, "").trim()
        return TECHNICAL_PREFIX.containsMatchIn(value) || TECHNICAL_CONTENT.containsMatchIn(value)
    }

    private val HEADING = Regex("""^#{1,6}\s+(.+)$""")
    private val BULLET = Regex("""^([-*+•]|\d+[.)])\s+""")
    private val IMAGE = Regex("""!\[[^\]]{0,300}]\([^)]{0,2048}\)""")
    private val LINK = Regex("""\[([^\]]{1,300})]\([^)]{0,2048}\)""")
    private val INLINE_CODE = Regex("""`+[^`]*`+""")
    private val HTML_TAG = Regex("""<[^>]{0,2048}>""")
    private val URL = Regex("""(?i)\b(?:https?|ftp|file|intent|javascript):\S+|\bwww\.\S+""")
    private val MARKUP = Regex("""[*_~`#]+""")
    private val SPACES = Regex("""\s+""")
    private val TECHNICAL_PREFIX = Regex(
        """(?i)^(?:(fix|feat|build|chore|ci|docs|refactor|test|perf|style|revert)(\([^)]{1,100}\))?!?:|(?:installation|install|download|assets?|checksums?|verification|technical|developer|dependencies|builds?|ci|tests?|pull requests?|commits?|full changelog|contributor|release files|sha256|apk|versioncode|git|gh|npm|pnpm|yarn|cargo|adb|gradle|gradlew|dotnet|powershell|curl|встановлення|інсталяція|завантаження|технічні|технічна|розробникам|для розробників|збірка|збірки|файли|контрольні суми|повний список змін|перевірки|як оновити|how to update)(?:[\s:—-]|$))"""
    )
    private val TECHNICAL_CONTENT = Regex("""(?i)(?:\bsha-?256\b|\bversionCode\b|\bgradlew\b|\bapksigner\b|\b[0-9a-f]{24,64}\b|\.apk\b|\.aab\b|\.yml\b|github\.com/.+/(?:pull|commit|compare)/|\(#\d+\)$)""")
}
