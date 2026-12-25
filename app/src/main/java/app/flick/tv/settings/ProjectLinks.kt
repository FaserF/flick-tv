package app.flick.tv.settings

import de.faserf.updater.FaserfGithubLinks

object ProjectLinks {
    private const val REPO = "FaserF/smarthome-launcher"
    private const val UPSTREAM_REPO = "alphasixtyfive/flick-tv"
    val SOURCE = FaserfGithubLinks.repoUrl(REPO)
    const val REPOSITORY_ID = 1507302213L
    val releaseRepositories = setOf(REPO)
    val LICENCES = FaserfGithubLinks.docsUrl(REPO, "THIRD_PARTY_NOTICES.md")
    const val DEVELOPER = "${FaserfGithubLinks.DEFAULT_WEB_BASE_URL}/FaserF"
    const val DOCS = "https://faserf.github.io/smarthome-launcher/"
    const val SETUP = "$DOCS#setup"
    val UPSTREAM_CREDIT = FaserfGithubLinks.repoUrl(UPSTREAM_REPO)
    fun allowed(url: String) = url in setOf(SOURCE, LICENCES, DEVELOPER, DOCS, SETUP, UPSTREAM_CREDIT)
}
