package mebot.nguli.com.core

import org.junit.Assert.*
import org.junit.Test

class DefaultNewsMixTest {
    private val now = 1_800_000_000_000L
    private val news = ModuleCatalog.defaults.first { it.id == "news" }.copy(enabled = true)

    private fun item(id: String, pub: String, score: Int, title: String = "Dispatch $id", age: Long = 0) =
        FeedItem(id = id, moduleId = news.id, kind = "news", title = title, summary = "",
            sourceName = pub, sourceUrl = "https://$pub.example.org/$id", publishedAtMillis = now - age,
            fetchedAtMillis = now, relevance = score)
    private fun state(items: List<FeedItem>, module: FeedModule = news) =
        FeedState(modules = listOf(module), items = items, timezone = "Africa/Dar_es_Salaam")

    @Test fun prolificPublisherDoesNotOwnTheOpeningPageAndNothingDisappears() {
        val dominant = (1..24).map { item("p$it", "alpha", 82, age = it.toLong()) }
        val others = listOf("beta", "gamma", "delta").mapIndexed { i, pub -> item(pub, pub, 80-i) }
        val rows = dominant + others
        val ranked = FeedLogic.edition(state(rows), now)
        assertEquals("p1", ranked.first().id)
        assertEquals(4, ranked.take(5).distinctBy { it.sourceName }.size)
        assertEquals(rows.map { it.id }.toSet(), ranked.map { it.id }.toSet())
        assertEquals(ranked, FeedLogic.edition(state(rows.reversed()), now))
        val otherModule = item("other", "elsewhere", 99).copy(moduleId = "watch")
        val batched = FeedLogic.discoveryInputs(state(rows), news, dominant + otherModule + others, now, 5)
        assertEquals(ranked.take(5), batched)
        assertFalse(batched.any { it.moduleId != news.id })
        assertEquals(dominant.map { it.id }, FeedLogic.edition(state(dominant), now).map { it.id })
    }

    @Test fun noPaddingWithIrrelevantOrHiddenNewsWhenOnlyOneUsefulPublisherIsAvailable() {
        val rows = (1..6).map { item("p$it", "alpha", 86, age = it.toLong()) } +
            listOf(item("weak", "beta", 15), item("hidden", "gamma", 99))
        val ranked = FeedLogic.edition(state(rows).copy(hiddenIds = setOf("hidden")), now)
        assertEquals(List(6) { "alpha" }, ranked.take(6).map { it.sourceName })
        assertEquals("weak", ranked.last().id)
        assertFalse(ranked.any { it.id == "hidden" })
    }

    @Test fun sameLinkIsShownOnceAndIndependentCoverageIsDeferredNotDeleted() {
        val original = item("a", "alpha", 84, "Port workers resume loading after safety review")
        val repeat = original.copy(id = "other-id", sourceUrl = original.sourceUrl + "?utm_source=rss#story", relevance = 80)
        val parallel = item("b", "beta", 83, "Port workers resume loading after safety review")
        val newStory = item("c", "gamma", 82, "Rains feed crops around the highlands")
        val input = state(listOf(original, repeat, parallel, newStory))
        assertEquals(listOf("a", "c", "b"), FeedLogic.edition(input, now).map { it.id })
        assertEquals(4, input.items.size) // Saved records and original links stay intact.
    }

    @Test fun customSourceSelectionsAndSeparateTodayOrderingAreNotRewritten() {
        val a = item("a", "alpha", 84, "Port workers resume loading after safety review")
        val b = item("b", "beta", 83, a.title)
        val c = item("c", "gamma", 82, "Rains feed crops around the highlands")
        val s = state(listOf(a,b,c))
        assertEquals(listOf("a","b","c"), FeedLogic.editionEligible(s, now, s.items).map { it.id })
        for (sources in listOf(news.sources.take(1), news.sources.drop(1), emptyList())) {
            val m = news.copy(sources = sources)
            assertEquals(sources, RegionalDefaults.sources(s, m, "sw"))
            assertEquals(listOf("a","b","c"), FeedLogic.edition(s.copy(modules = listOf(m)), now).map { it.id })
        }
        val regional = RegionalDefaults.sources(s, news, "sw")
        assertTrue(regional.size >= 4)
        assertTrue(regional.all { FeedLogic.safeUrl(it.url, httpsOnly = true) })
        assertEquals(regional.size, regional.distinctBy { java.net.URI(it.url).host }.size)
    }

    @Test fun onlyAnActualPublisherMixAutoRefreshesTheRestingOpeningPage() {
        val prior = (1..7).map { item("p$it", "alpha", 78) }
        val ids = prior.map { it.id }
        val anotherPublisher = item("other", "beta", 82)
        val incoming = listOf(anotherPublisher) + prior
        assertEquals(incoming.map { it.id }, FeedPaging.refreshOrder(incoming, ids, news.id, atStart = true))
        assertEquals(ids, FeedPaging.refreshOrder(incoming, ids, news.id, atStart = false, refreshingNews = true))
        assertEquals(ids, FeedPaging.refreshOrder(incoming, ids, null, atStart = true, refreshingNews = true))
        assertEquals(incoming.map { it.id }, FeedPaging.refreshOrder(incoming, emptyList(), news.id, atStart = false))

        val sameSource = item("new", "alpha", 90)
        val aliasForSamePublisher = sameSource.copy(sourceUrl = "https://alpha-mobile.example.org/new")
        val anotherLabelForSameHost = sameSource.copy(sourceName = "Alpha on the web")
        for (update in listOf(sameSource, aliasForSamePublisher, anotherLabelForSameHost)) {
            assertEquals(ids, FeedPaging.refreshOrder(listOf(update) + prior, ids, news.id,
                atStart = true, refreshingNews = true))
        }
        // No poor placement to fix: both publishers already fit. Leave the new-item action intact.
        assertEquals(ids.take(1), FeedPaging.refreshOrder(listOf(anotherPublisher, prior.first()), ids.take(1),
            news.id, atStart = true))
    }

    @Test fun sameIdsFollowNewRelevanceOnlyDuringARefreshAtTheMixedOpening() {
        val first = item("first", "alpha", 82)
        val second = item("second", "beta", 83)
        val ids = listOf(first.id, second.id)
        val reranked = listOf(second, first)
        assertEquals(ids, FeedPaging.refreshOrder(reranked, ids, news.id, atStart = true))
        assertEquals(ids, FeedPaging.refreshOrder(reranked, ids, news.id, atStart = false, refreshingNews = true))
        assertEquals(reranked.map { it.id }, FeedPaging.refreshOrder(reranked, ids, news.id, atStart = true, refreshingNews = true))
    }

    @Test fun acceptingNewResultsKeepsTheBalancedTail() {
        val articles = listOf("a","b","c","d","e").map { item(it,it,75) }
        assertEquals(listOf("b","a","c","d","e"), FeedPaging.acceptNew(articles,listOf("a","c"),mixedNews=true))
    }
}
