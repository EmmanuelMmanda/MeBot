package mebot.nguli.com.core

/** Editable regional discovery defaults, not a claim about nationality or precise location. */
object RegionalDefaults {
    fun isTanzania(state: FeedState): Boolean {
        val region = state.region.trim().lowercase()
        return region == "tz" || region.contains("tanzania") ||
            region in setOf("dar es salaam", "dodoma", "arusha", "mwanza", "mbeya", "tanga", "morogoro", "zanzibar") ||
            (region.isBlank() && state.timezone == "Africa/Dar_es_Salaam")
    }
    fun region(state: FeedState): String = state.region.ifBlank { if (isTanzania(state)) "Tanzania" else "" }
    fun guidance(state: FeedState, module: FeedModule): String = if (!isTanzania(state)) "" else
        "Regional discovery focus: Tanzania. This is an editable default, not proof of nationality, eligibility or exact location. " +
        "Prefer useful Tanzanian and East African developments within this topic; include global material when it has practical local relevance. " +
        "Respect explicit preferences. Verify work and study eligibility and dates at the employer, university or programme source. Never invent listings or assume qualification. " +
        "Keep a variety of relevant sources and options; do not replace personal relevance with popularity. Topic: " + module.kind

    private val technicalNews get() = ModuleCatalog.defaults.first { it.kind == "news" }.sources
    private val localNews = listOf(
        FeedSource("Daily News Tanzania", "https://dailynews.co.tz/feed/"),
        FeedSource("The Chanzo", "https://thechanzo.com/feed/"),
        FeedSource("TanzaniaInvest", "https://www.tanzaniainvest.com/feed"),
    )
    private val worldNews = listOf(
        FeedSource("The Guardian", "https://www.theguardian.com/world/rss"),
        FeedSource("Al Jazeera", "https://www.aljazeera.com/xml/rss/all.xml"),
    )
    private val unSwahili = FeedSource("Habari za UN", "https://news.un.org/feed/subscribe/sw/news/all/rss.xml")
    private val swahiliNews = FeedSource("BBC News Swahili", "https://feeds.bbci.co.uk/swahili/rss.xml")
    private val localBusiness = FeedSource("Daily News Tanzania", "https://dailynews.co.tz/category/business/feed/")
    fun isDefaultNews(module: FeedModule): Boolean =
        module.id == "news" && module.kind == "news" && module.sources == technicalNews

    fun sources(state: FeedState, module: FeedModule, language: String): List<FeedSource> {
        if (module.kind == "news") {
            // Only resolve the unchanged built-in list; retain edits, including removing every feed.
            if (!isDefaultNews(module)) return module.sources
            val sw = language.startsWith("sw", ignoreCase = true)
            return if (isTanzania(state)) {
                if (sw) listOf(swahiliNews, unSwahili) + localNews else localNews + listOf(swahiliNews, unSwahili)
            } else {
                (if (sw) listOf(swahiliNews, unSwahili) else worldNews) + technicalNews
            }
        }
        if (!isTanzania(state) || module.sources.isNotEmpty()) return module.sources
        return when (module.kind) {
            "business" -> listOf(localBusiness)
            "technology", "github" -> technicalNews
            else -> module.sources
        }
    }
    fun useTechnicalNewsAdapter(state: FeedState, module: FeedModule): Boolean =
        !isTanzania(state) || module.query.isNotBlank() &&
            RecommendationPolicy.terms(module.query).any { it in setOf("technology", "software", "programming", "ai", "teknolojia", "programu") }
}
