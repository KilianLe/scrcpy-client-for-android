package com.scrcpy.remote.watch

/**
 * Finds the conversations in Claude's app, which has no address for their list: they are behind the
 * button of its menu, beside other pages of the app. The names are those of the app in French and in
 * English; a button without a name is known by its place.
 */
object ClaudeList {
    /** Something that reacts to a touch, with its place in hundredths of the window. */
    data class Spot(val name: String, val left: Int, val top: Int, val width: Int, val height: Int) {
        internal val isAtTop get() = top < 16 && height < 16
        internal val isInCorner get() = isAtTop && left < 18 && width < 26
    }

    private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val chats = words(
        "(tou(te)?s )?(les |vos |mes )?(chats?|discussions|conversations)( r\u00E9cent(e)?s)?|" +
            "(all |your |recent )?(chats?|conversations)|" +
            "r\u00E9cents|recents|historique|history",
    )
    private val sessions = words("(claude )?code|(toutes )?(les |vos |mes )?sessions|(all |your |recent )?sessions")
    private val menu = words(".*\\b(menu|sidebar|side bar|barre lat\u00E9rale|volet|tiroir|drawer|navigation|historique|history)\\b.*")
    private val back = words("(retour|back|revenir|go back|navigate up|pr\u00E9c\u00E9dent)\\b.*")

    /** What starts something new instead of leading to what there is. */
    private val new = words(".*\\b(new|nouve(au|lle)|temporary|temporaire|incognito)\\b.*")
    private val newPage = words("(new|nouve(au|lle)) (chat|discussion|conversation|session|t\u00E2che|task|proje(c)?t)\\b.*")
    private val others = words(
        "projects?|projets?|artifacts?|art[e\u00E9]facts?|cowork|settings|param\u00E8tres|r\u00E9glages|search|rechercher?|customi[sz]e|" +
            "personnaliser|dispatch|help|aide|voir tout|tout voir|(view|see) all|connectors?|connecteurs?|skills?|comp\u00E9tences|" +
            "routines?|download.*|t\u00E9l\u00E9charge.*|upgrade.*|get help",
    )

    /** Whether a row of the menu leads to a page of the app, and not to a conversation. */
    private fun isPage(text: String): Boolean {
        val name = PhonePages.partsOf(text).first().trim()
        return name.length < MAX_NAME && listOf(chats, sessions, others, newPage).any { it.matches(name) }
    }

    /** The conversations or the sessions of a page, or nothing when it is no list of them. */
    fun conversationsIn(rows: List<PageRow>): List<PageRow> = PhonePages.choicesIn(rows).filterNot { isPage(it.text) }

    /** Whether there is something to choose from on the page that was asked for. */
    fun isList(rows: List<PageRow>, page: ClaudePage): Boolean {
        val title = rows.takeWhile { it.place == RowPlace.OUTSIDE }.firstOrNull { it.kind == PageRowKind.TEXT }?.text.orEmpty()
        // The app comes back on the page it was left on.
        val isOther = page == ClaudePage.CHAT && sessions.matches(title.trim())
        return !isOther && conversationsIn(rows).size > 1
    }

    /** The one of [spots] to press to get nearer to the list of [page], or null when none is left to be [tried]. */
    fun wayIn(spots: List<Spot>, page: ClaudePage, tried: Set<Spot>): Spot? {
        val left = spots.filter { it !in tried && !new.matches(it.name) }
        val names = if (page == ClaudePage.CHAT) chats else sessions
        return left.firstOrNull { names.matches(it.name.trim()) }
            ?: left.firstOrNull { it.isAtTop && it.name.length < MAX_NAME && menu.matches(it.name) }
            ?: left.firstOrNull { it.isInCorner && back.matches(it.name) }
            ?: left.firstOrNull { it.isInCorner && it.name.isBlank() }
    }

    private const val MAX_NAME = 40
}
