package io.github.kalasyan.recompa.core.update

/** One part of a version's release notes, as the app's "What's new" dialog shows it. */
sealed interface NotesBlock {
    data class Heading(val text: List<Inline>) : NotesBlock
    data class Paragraph(val text: List<Inline>) : NotesBlock
    /** A list item; [level] 0 is the outer list and [number] is set in numbered lists ("3."). */
    data class Bullet(val text: List<Inline>, val level: Int = 0, val number: String? = null) : NotesBlock
    /** A fenced code block, shown as it is. */
    data class Code(val text: String) : NotesBlock
}

/** A run of text with the little markup release notes use: **bold**, `code` and [links](url). */
data class Inline(val text: String, val bold: Boolean = false, val code: Boolean = false, val url: String? = null)

/**
 * The release notes bundled in the app, copied from `docs/release-notes`: `X.Y.Z.md` is the
 * English text (also the GitHub release's), `X.Y.Z.<language>.md` its translations. The app
 * shows them once, the first time it opens after an update.
 */
object ReleaseNotes {
    /**
     * A comment starting like this (`<!-- app-end -->`) ends what the app shows: what follows is
     * only for the GitHub release, like how to install the APK. GitHub doesn't show the comment.
     */
    const val APP_END = "<!-- app-end"

    private val fileName = Regex("""(\d+\.\d+\.\d+)(?:\.([a-z]{2}))?\.md""")

    /** The versions that have notes among [files], newest first. */
    fun versions(files: Collection<String>): List<String> =
        files.mapNotNull { fileName.matchEntire(it)?.takeIf { m -> m.groupValues[2].isEmpty() }?.groupValues?.get(1) }
            .distinct()
            .sortedWith { a, b -> if (AppReleases.isNewer(a, b)) -1 else if (AppReleases.isNewer(b, a)) 1 else 0 }

    /** The file with [version]'s notes in [language], or in English when there is no translation. */
    fun fileFor(files: Collection<String>, version: String, language: String): String? =
        "$version.$language.md".takeIf { it in files } ?: "$version.md".takeIf { it in files }

    /**
     * Whose notes this build shows: a release shows its own version's, if it has any. A nightly
     * has no version of its own, so it shows the newest notes, those of the coming release.
     */
    fun versionFor(files: Collection<String>, versionName: String, nightly: Boolean): String? {
        val all = versions(files)
        if (nightly) return all.firstOrNull()
        val own = versionName.removePrefix("v").substringBefore('-')
        return own.takeIf { it in all }
    }

    /**
     * Whether to show [version]'s notes now. [seen] is the last version whose notes were shown
     * (null before the first time) and [freshInstall] says the app was installed, not updated:
     * a new install learns about the app from the welcome dialog instead.
     */
    fun shouldShow(version: String?, seen: String?, freshInstall: Boolean): Boolean = when {
        version == null -> false
        version == seen -> false
        seen == null && freshInstall -> false
        else -> true
    }

    /**
     * Splits Markdown release notes into headings, paragraphs, list items and code blocks.
     * [keepTitle] keeps `# Title` headings, which the app's own notes drop because the dialog's
     * title already says it; ports' notes often use them for their sections.
     */
    fun parse(markdown: String, keepTitle: Boolean = false): List<NotesBlock> {
        val blocks = mutableListOf<NotesBlock>()
        var pending: StringBuilder? = null
        var pendingBullet: NotesBlock.Bullet? = null
        var code: StringBuilder? = null

        fun flush() {
            val text = pending?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                blocks += pendingBullet?.copy(text = inline(text)) ?: NotesBlock.Paragraph(inline(text))
            }
            pending = null
            pendingBullet = null
        }

        val text = markdown.replace("\r\n", "\n").substringBefore(APP_END)
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        for (raw in text.lines()) {
            val line = raw.trimEnd()
            val trimmed = line.trimStart()
            val open = code
            if (open != null) {
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    blocks += NotesBlock.Code(open.toString().trimEnd('\n'))
                    code = null
                } else {
                    open.append(raw.trimEnd()).append('\n')
                }
                continue
            }
            val indent = line.length - trimmed.length
            val numbered = numberedItem.matchEntire(trimmed)
            when {
                trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                    flush()
                    code = StringBuilder()
                }
                trimmed.isEmpty() -> flush()
                rule.matches(trimmed) -> flush()
                tableDivider.matches(trimmed) -> Unit
                trimmed.startsWith("#") -> {
                    flush()
                    val heading = trimmed.trimStart('#').trim()
                    // The top title repeats what the dialog's own title says.
                    if (heading.isNotEmpty() && (keepTitle || !trimmed.startsWith("# "))) {
                        blocks += NotesBlock.Heading(inline(heading))
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    flush()
                    pending = StringBuilder(trimmed.drop(2).trim())
                    pendingBullet = NotesBlock.Bullet(emptyList(), level = levelOf(indent))
                }
                numbered != null -> {
                    flush()
                    pending = StringBuilder(numbered.groupValues[2].trim())
                    pendingBullet = NotesBlock.Bullet(emptyList(), level = levelOf(indent), number = numbered.groupValues[1] + ".")
                }
                trimmed.startsWith(">") -> {
                    val quoted = trimmed.trimStart('>').trim()
                    // A quote is never part of the list item above it.
                    if (pendingBullet != null) flush()
                    if (quoted.isEmpty()) flush() else pending?.append(' ')?.append(quoted) ?: run { pending = StringBuilder(quoted) }
                }
                trimmed.startsWith("|") -> {
                    // A table row: its cells on one line.
                    flush()
                    val cells = trimmed.trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }
                    if (cells.isNotEmpty()) blocks += NotesBlock.Paragraph(inline(cells.joinToString("  ·  ")))
                }
                else -> pending?.append(' ')?.append(trimmed) ?: run { pending = StringBuilder(trimmed) }
            }
        }
        code?.let { blocks += NotesBlock.Code(it.toString().trimEnd('\n')) }
        flush()
        return blocks
    }

    private val numberedItem = Regex("""(\d{1,3})[.)]\s+(.*)""")
    private val rule = Regex("""(?:-{3,}|\*{3,}|_{3,})""")
    private val tableDivider = Regex("""\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?""")

    private fun levelOf(indent: Int): Int = (indent / 2).coerceAtMost(2)

    private val markup = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\[([^\]]+)]\(([^)\s]+)\)|(https?://[^\s)<>\]]+)""")

    /** The runs of [text], with its bold, code and link markup taken out. */
    fun inline(text: String): List<Inline> {
        val runs = mutableListOf<Inline>()
        var at = 0
        for (match in markup.findAll(text)) {
            if (match.range.first > at) runs += Inline(text.substring(at, match.range.first))
            val (bold, code, label, url, bare) = match.destructured
            runs += when {
                bold.isNotEmpty() -> Inline(bold, bold = true)
                code.isNotEmpty() -> Inline(code, code = true)
                bare.isNotEmpty() -> bare.trimEnd('.', ',', ';', ':').let { Inline(it, url = it) }
                else -> Inline(label, url = url)
            }
            if (bare.isNotEmpty() && bare.length > bare.trimEnd('.', ',', ';', ':').length) {
                runs += Inline(bare.substring(bare.trimEnd('.', ',', ';', ':').length))
            }
            at = match.range.last + 1
        }
        if (at < text.length) runs += Inline(text.substring(at))
        return runs
    }
}
