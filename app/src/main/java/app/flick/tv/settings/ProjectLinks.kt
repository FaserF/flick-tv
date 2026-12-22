package app.flick.tv.settings

object ProjectLinks {
    const val SOURCE = "https://github.com/FaserF/smarthome-launcher"
    const val REPOSITORY_ID = 1507302213L
    val releaseRepositories = setOf("FaserF/smarthome-launcher")
    const val LICENCES = "$SOURCE/blob/main/THIRD_PARTY_NOTICES.md"
    const val DEVELOPER = "https://github.com/FaserF"
    const val DOCS = "https://faserf.github.io/smarthome-launcher/"
    const val SETUP = "$DOCS#setup"
    const val UPSTREAM_CREDIT = "https://github.com/alphasixtyfive/flick-tv"
    fun allowed(url: String) = url in setOf(SOURCE, LICENCES, DEVELOPER, DOCS, SETUP, UPSTREAM_CREDIT)
}
