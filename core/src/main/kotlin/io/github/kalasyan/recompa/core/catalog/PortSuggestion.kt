package io.github.kalasyan.recompa.core.catalog

/** Checks for the "Sugerir un port" form before it sends the request. */
object PortSuggestion {
    private val url = Regex("""^(?:https?://)?(?:www\.)?github\.com/([\w.-]+)/([\w.-]+)""", RegexOption.IGNORE_CASE)
    private val short = Regex("""^([\w-]+)/([\w.-]+)$""")
    private val forgeUrl = Regex(
        """^(?:https?://)?((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,})/([\w.-]+(?:/[\w.-]+)+)$""",
        RegexOption.IGNORE_CASE,
    )

    /** GitLab hosts, where a project can sit in subgroups (`group/sub/project`). Same list as the feedback Worker. */
    private val gitLabHosts = setOf("gitlab.com")

    /**
     * The catalog's name for a repository link: `owner/repo` on GitHub (or `owner/repo` itself),
     * `host/owner/repo` on another forge (Codeberg, Forgejo, Gitea), `host/group/.../project` on
     * GitLab. Null when it is not a repository link.
     */
    fun repoFromUrl(text: String): String? {
        val clean = text.trim().removeSuffix("/").removeSuffix(".git")
        url.find(clean)?.let { val (owner, repo) = it.destructured; return "$owner/${repo.removeSuffix(".git")}" }
        short.matchEntire(clean)?.let { val (owner, repo) = it.destructured; return "$owner/$repo" }
        val stripped = clean.substringBefore('?').substringBefore('#').substringBefore("/-/")
            .trimEnd('/').removeSuffix(".git")
        val match = forgeUrl.matchEntire(stripped) ?: return null
        val host = match.groupValues[1].lowercase()
        val parts = match.groupValues[2].split('/')
        if (host == "github.com" || host == "www.github.com") return null
        if (host !in gitLabHosts && parts.size > 2) return null
        return "$host/${parts.joinToString("/")}"
    }

    /** The port that already lists [repo] as one of its forks, if any. */
    fun portWithRepo(repo: String, ports: List<Port>): Port? =
        ports.firstOrNull { port -> port.forks.any { it.repo.equals(repo, ignoreCase = true) } }
}
