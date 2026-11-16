package io.github.kalasyan.recompa.core.net

/**
 * The hosts Recompa asks for its own files, as fallbacks in order. The catalog
 * publishes the same lists in `index.json`; the app keeps the last good copy and
 * puts it before these, so a dead host can be dropped without a new version.
 */
object Servers {
    const val CATALOG = "catalog"
    const val FILES = "files"
    const val FEEDBACK = "feedback"

    val KINDS = listOf(CATALOG, FILES, FEEDBACK)

    private val FACTORY: Map<String, List<String>> = mapOf(
        CATALOG to listOf(
            "https://recompa.app/index.json",
            "https://files.recompa.app/index.json",
            "https://recompa-web.joelruiztoumi.workers.dev/files/index.json",
        ),
        FILES to listOf(
            "https://files.recompa.app/",
            "https://recompa.app/files/",
            "https://recompa-web.joelruiztoumi.workers.dev/files/",
        ),
        FEEDBACK to listOf(
            "https://feedback.recompa.app",
            "https://dl.recompa.app",
            "https://recompa-feedback.joelruiztoumi.workers.dev",
        ),
    )

    fun factory(kind: String): List<String> = FACTORY[kind].orEmpty()

    /**
     * [stored] (the last good catalog lists) first, then [factory]: only https://
     * URLs, no duplicates, and without a trailing slash so callers join paths.
     */
    fun merged(stored: List<String>? = null, factory: List<String>): List<String> {
        val found = LinkedHashSet<String>()
        for (url in stored.orEmpty() + factory) {
            val clean = url.trim()
            if (HTTPS.matches(clean)) found.add(clean.trimEnd('/'))
        }
        return found.toList()
    }

    /** [name] on [base], whatever trailing slash the base came with. */
    fun url(base: String, name: String): String = "${base.trimEnd('/')}/${name.trimStart('/')}"

    private val HTTPS = Regex("^https://\\S+$")
}
