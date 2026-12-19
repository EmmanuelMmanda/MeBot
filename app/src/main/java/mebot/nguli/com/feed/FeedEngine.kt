package mebot.nguli.com.feed

import mebot.nguli.com.core.*
import mebot.nguli.com.feed.auth.ChatGptAuthException
import mebot.nguli.com.feed.auth.ChatGptAuthManager
import mebot.nguli.com.feed.auth.ChatGptDiagnostic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong

data class RefreshProgress(val startedAt:Long=0,val running:Boolean=false,val moduleId:String?=null,val total:Int=0,
    val completed:Set<String> = emptySet(),val failed:Set<String> = emptySet(),val newItems:Int=0,val finishedAt:Long=0)

data class RefreshOutcome(val error: String? = null, val notice: String? = null, val newItems: Int = 0)

open class FeedEngine(
    private val repository: FeedRepository,
    private val vault: SecretVault,
    private val sources: SourceReader = RssSourceReader(),
    private val provider: AiProvider = OpenAiFeedProvider(),
    private val language: suspend () -> String = { "en" },
    private val chatGpt: ChatGptAuthManager? = null,
    private val discovery: PublicDiscovery? = null,
    private val enricher: FeedEnricher? = null,
) {
    private data class AnswerRequestSnapshot(
        val secret: String,
        val credentialGeneration: Long,
        val state: FeedState,
        val language: String,
    )
    private data class SuggestionRequestSnapshot(
        val secret: String,
        val credentialGeneration: Long,
        val state: FeedState,
        val language: String,
        val priorQuestions: List<String>,
    )

    private val _progress=MutableStateFlow(RefreshProgress())
    val progress=_progress.asStateFlow()
    private val refreshLock = Mutex()
    private val credentialsLock = Mutex()
    private val credentialGeneration = AtomicLong(0)

    private fun samePersonalization(a: FeedState, b: FeedState): Boolean =
        a.context == b.context && a.name == b.name && a.region == b.region && a.timezone == b.timezone && a.relevanceSignals == b.relevanceSignals &&
            a.starredStories.map { it.copy(lastCheckedAtMillis = 0) } == b.starredStories.map { it.copy(lastCheckedAtMillis = 0) }

    open suspend fun connect(connection: AiConnection, secret: String) = credentialsLock.withLock {
        if (connection.mode == "chatgpt") throw FeedFailure("invalid_input")
        FeedLogic.validate(FeedState(connection = connection))
        if (secret.length !in 8..4096 || secret.any { it == '\n' || it == '\r' }) throw FeedFailure("invalid_input")
        if (connection.mode == "compatible" && connection.serviceUrl.startsWith("http://") && secret != "local-no-key") throw FeedFailure("invalid_input")
        reserveRequest() // An explicit model check is inference in every AI connection mode.
        provider.check(connection, secret)
        val previous = vault.read()
        credentialGeneration.incrementAndGet()
        // Verify first. Roll back the secret if durable configuration cannot be committed.
        withContext(NonCancellable) {
            try {
                vault.write(secret)
                repository.update { state -> state.copy(connection = connection, aiPauseCode = "",
                    suggestionSets097 = emptyList(), personalDailySelection098 = null,
                    items = state.items.map { item -> AiSuggestedInteractions095.clear(
                        if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) }) }
            } catch (error: Exception) {
                if (previous == null) vault.clear() else vault.write(previous)
                throw error
            }
        }
    }

    open suspend fun connectChatGpt(accountId: String, model: String? = null) = credentialsLock.withLock {
        val manager = chatGpt ?: throw FeedFailure("chatgpt_reauth")
        credentialGeneration.incrementAndGet()
        try {
            val choices = manager.models(accountId, refresh = true)
            val preferred = repository.current().connection.model
            val selected = if (model == null) choices.find { it.slug == preferred } ?: choices.firstOrNull()
                else choices.find { it.slug == model }
            if (selected == null) throw FeedFailure("chatgpt_models")
            val connection = AiConnection(mode = "chatgpt", model = selected.slug, accountId = accountId)
            FeedLogic.validate(FeedState(connection = connection))
            val token = manager.accessToken(accountId)
            reserveRequest() // A connection check is a real, small request and counts toward the local cap.
            try { provider.check(connection, token) }
            catch (failure: FeedFailure) {
                currentCoroutineContext().ensureActive()
                manager.recordInferenceDiagnostic(accountId, token, failure.diagnostic ?: ChatGptDiagnostic("inference"))
                throw failure
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                repository.update { state -> state.copy(connection = connection, aiPauseCode = "",
                    suggestionSets097 = emptyList(), personalDailySelection098 = null,
                    items = state.items.map { item -> AiSuggestedInteractions095.clear(
                        if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) }) }
            }
        } catch (error: ChatGptAuthException) { throw FeedFailure(error.code) }
    }

    /** Invalidates in-flight results before changing any credential or selected connection. */
    open suspend fun disconnect() = credentialsLock.withLock {
        credentialGeneration.incrementAndGet()
        val connection = repository.current().connection
        if (connection.mode == "chatgpt" && connection.accountId.isNotBlank()) chatGpt?.signOut(connection.accountId)
        else vault.clear()
        repository.update { state -> state.copy(aiPauseCode = "", suggestionSets097 = emptyList(), personalDailySelection098 = null, items = state.items.map { item -> AiSuggestedInteractions095.clear(
            if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) }) }
        Unit
    }

    open suspend fun disconnectChatGpt(accountId: String): Boolean = credentialsLock.withLock {
        if (repository.current().connection.accountId == accountId) credentialGeneration.incrementAndGet()
        val revoked = chatGpt?.signOut(accountId) ?: true
        repository.update { state -> if (state.connection.accountId == accountId)
            state.copy(aiPauseCode = "", suggestionSets097 = emptyList(), personalDailySelection098 = null, items = state.items.map { item -> AiSuggestedInteractions095.clear(
                if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) }) else state }
        revoked
    }

    /** Local saved-account removal is intentionally distinct from provider revocation/sign-out. */
    open suspend fun removeSavedChatGptAccount(accountId: String) = credentialsLock.withLock {
        if (repository.current().connection.mode == "chatgpt" && repository.current().connection.accountId == accountId)
            credentialGeneration.incrementAndGet()
        val manager = chatGpt ?: throw FeedFailure("chatgpt_reauth")
        manager.removeSavedAccount(accountId)
        repository.update { state ->
            if (state.connection.mode == "chatgpt" && state.connection.accountId == accountId)
                state.copy(connection = state.connection.copy(accountId = ""), aiPauseCode = "",
                    suggestionSets097 = emptyList(), personalDailySelection098 = null,
                    items = state.items.map { item -> AiSuggestedInteractions095.clear(
                        if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) })
            else state
        }
        Unit
    }

    open suspend fun clearAllCredentials() = credentialsLock.withLock {
        credentialGeneration.incrementAndGet()
        withContext(NonCancellable) {
            vault.clear()
            chatGpt?.clearAll()
            repository.update { state -> state.copy(suggestionSets097 = emptyList(), personalDailySelection098 = null, items = state.items.map { item -> AiSuggestedInteractions095.clear(
                if (item.aiRelevance == null) item else item.copy(aiRelevance = null)) }) }
        }
    }

    private suspend fun credential(connection: AiConnection): String? = try {
        if (connection.mode == "chatgpt") {
            if (connection.accountId.isBlank()) throw FeedFailure("chatgpt_reauth")
            chatGpt?.accessToken(connection.accountId) ?: throw FeedFailure("chatgpt_reauth")
        } else vault.read()
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: ChatGptAuthException) { throw FeedFailure(error.code) }

    private suspend fun recordFailure(connection: AiConnection, generation: Long, code: String, token: String, diagnostic: ChatGptDiagnostic? = null): String {
        if (connection.mode != "chatgpt") return code
        return credentialsLock.withLock {
            if (credentialGeneration.get() != generation || repository.current().connection != connection) return@withLock code
            if (diagnostic != null) chatGpt?.recordInferenceDiagnostic(connection.accountId, token, diagnostic)
            if (code !in pausedErrors) return@withLock code
            if (code == "chatgpt_reauth" && chatGpt?.invalidateSession(connection.accountId, expectedAccessToken = token) == false &&
                chatGpt.state.value.accounts.any { it.id == connection.accountId && it.connected })
                return@withLock "chatgpt_interrupted"
            repository.update { it.copy(aiPauseCode = code) }
            code
        }
    }

    private suspend fun reserveRequest(expectedState: (FeedState) -> Boolean = { true }): FeedState = repository.update { state ->
        if (!expectedState(state)) throw FeedFailure("invalid_input")
        RequestBudget.reserve(state) ?: throw FeedFailure("limit_reached")
    }

    private fun validatedCandidateFits(candidates: List<FeedItem>, fits: List<FeedCandidateFit>): Map<String, Int> {
        if (candidates.isEmpty() || fits.size != candidates.size) return emptyMap()
        val expected = candidates.map { it.id }.toSet()
        if (expected.size != candidates.size || fits.map { it.itemId }.distinct().size != fits.size ||
            fits.any { it.itemId !in expected || it.fitEstimate !in 0..100 } || fits.map { it.itemId }.toSet() != expected) return emptyMap()
        return fits.associate { it.itemId to it.fitEstimate }
    }

    private fun validatedCandidateInteractions(
        candidates: List<FeedItem>,
        interactions: List<FeedCandidateInteractions>,
    ): Map<String, List<AiSuggestedInteraction>> {
        if (candidates.isEmpty() || interactions.size != candidates.size) return emptyMap()
        val expected = candidates.map { it.id }.toSet()
        if (expected.size != candidates.size || interactions.map { it.itemId }.distinct().size != interactions.size ||
            interactions.any { it.itemId !in expected ||
                (it.interactions.isNotEmpty() && !AiSuggestedInteractions095.isCompleteSet(it.interactions)) } ||
            interactions.map { it.itemId }.toSet() != expected) return emptyMap()
        return interactions.associate { it.itemId to it.interactions }
    }

    /** Explicit searches share one request budget, regardless of the number of selected modules. */
    open suspend fun search(query: String, moduleId: String? = null): List<FeedItem> {
        if (query.isBlank() || query.length > 2000 || moduleId?.isBlank() == true) throw FeedFailure("invalid_input")
        fun selected(state: FeedState) = state.modules.filter {
            it.enabled && it.kind !in setOf("weather", "horoscope") && (moduleId == null || it.id == moduleId)
        }
        val snapshot = credentialsLock.withLock {
            val current = repository.current()
            if (selected(current).isEmpty()) throw FeedFailure("invalid_input")
            val secret = credential(current.connection) ?: throw FeedFailure("unauthorized")
            Triple(secret, credentialGeneration.get(), reserveRequest())
        }
        val secret = snapshot.first; val generation = snapshot.second; val current = snapshot.third
        val modules = selected(current)
        if (modules.isEmpty()) throw FeedFailure("invalid_input")
        val allowed = modules.associateBy { it.id }
        val items = try { AiActivityRegistry.run(moduleId ?: "search", modules.singleOrNull()?.kind ?: "general", "search") {
                AiActivityRegistry.report("preparing", contextEntries = modules.flatMap { FeedLogic.scopedContext(current, it) }.distinctBy { it.id }.size)
                provider.search(current, modules, query.trim(), secret, language())
            } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: FeedFailure) {
            throw FeedFailure(recordFailure(current.connection, generation, error.code, secret, error.diagnostic), error.diagnostic)
        }
        currentCoroutineContext().ensureActive()
        val latest = repository.current()
        if (credentialGeneration.get() != generation || latest.connection != current.connection ||
            !samePersonalization(latest, current) || selected(latest).associateBy { it.id } != allowed) throw FeedFailure("invalid_input")
        if (items.size > 8 || items.any { item ->
            val module = allowed[item.moduleId]
            module == null || item.kind != module.kind || !FeedLogic.safeUrl(item.sourceUrl) ||
                item.citations.none { FeedLogic.canonicalUrl(it.url) == FeedLogic.canonicalUrl(item.sourceUrl) } ||
                runCatching { FeedLogic.validateItem(item) }.isFailure
        }) throw FeedFailure("invalid_response")
        if (latest.aiPauseCode.isNotBlank()) repository.update { state ->
            if (credentialGeneration.get() == generation && state.connection == current.connection) state.copy(aiPauseCode = "") else state
        }
        return items.distinctBy { it.id }
    }

    open suspend fun refresh(allowPlanRetry: Boolean = false): RefreshOutcome = refreshSelected(allowPlanRetry, null)

    open suspend fun refreshModule(moduleId: String, allowPlanRetry: Boolean = false): RefreshOutcome =
        refreshSelected(allowPlanRetry, moduleId)

    private suspend fun refreshSelected(allowPlanRetry: Boolean, moduleId: String?): RefreshOutcome = refreshLock.withLock {
        val startingGeneration = credentialGeneration.get()
        val initial = repository.current()
        val now = System.currentTimeMillis()
        val beforeIds = initial.items.map { it.id }.toSet()
        val active = initial.modules.filter { it.enabled && (moduleId == null || it.id == moduleId) }
        if (moduleId != null && active.isEmpty()) return@withLock RefreshOutcome(notice = "no_results")
        _progress.value=RefreshProgress(startedAt=now,running=true,moduleId=moduleId,total=active.size)
        try {
        if (allowPlanRetry) discovery?.invalidate(active.map { it.id }.toSet())
        val languageCode = language()
        var success = 0
        var failure: String? = null
        val fetchedIds = mutableSetOf<String>()
        val publicRead = mutableSetOf<String>()


        suspend fun published(module: String, ok: Boolean) {
            val count=repository.current().items.count { it.id !in beforeIds }
            _progress.update { it.copy(completed=it.completed+module,failed=if(ok)it.failed-module else it.failed+module,newItems=count) }
        }
        suspend fun acceptPublic(items: List<FeedItem>) {
            items.forEach(FeedLogic::validateItem)
            repository.update { current ->
                if (credentialGeneration.get() != startingGeneration || !samePersonalization(current, initial)) current
                else {
                    val unchanged = current.modules.filter { it.enabled && it in initial.modules }.map { it.id }.toSet()
                    val eligible = items.filter { it.moduleId in unchanged }.map { item ->
                        val module = initial.modules.firstOrNull { it.id == item.moduleId }
                        val interests = module?.let { FeedLogic.scopedContext(initial, it) }.orEmpty()
                            .joinToString(" ") { it.text }.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
                            .filter { it.length >= 4 && it !in setOf("with", "that", "this", "from", "about", "have", "want", "interested") }.toSet()
                        val body = (item.title + " " + item.summary).lowercase()
                        item.copy(relevance = if (item.weather != null) item.relevance else
                            (item.relevance + interests.count { body.contains(it) }.times(4).coerceAtMost(20)).coerceAtMost(75))
                    }
                    fetchedIds += eligible.map { it.id }
                    FeedLogic.merge(current, eligible, now)
                }
            }
        }

        suspend fun readPublic(modules: List<FeedModule>, includeRss: Boolean) = coroutineScope {
            val semaphore = Semaphore(3)
            val calls = mutableListOf<Pair<String, suspend () -> List<FeedItem>>>()
            modules.filter { discovery != null && it.kind in PublicDiscoveryProvider.supportedKinds && publicRead.add(it.id) }.forEach { module ->
                calls += module.id to suspend { AiActivityRegistry.track(module.id, module.kind, "discovery") {
                    AiActivityRegistry.report("reading", contextEntries = FeedLogic.scopedContext(initial, module).size)
                    discovery!!.discover(initial, module, languageCode, now).onEach {
                    FeedLogic.validateItem(it)
                    require(it.moduleId == module.id && it.kind == module.kind)
                }.also { AiActivityRegistry.report("ready", count = it.size) } } }
            }
            if (includeRss) modules.flatMap { module -> RegionalDefaults.sources(initial, module, languageCode).map { module to it } }.take(24).forEach { (module, source) ->
                calls += module.id to suspend { AiActivityRegistry.track(module.id, module.kind, "discovery") {
                    AiActivityRegistry.report("reading", source = java.net.URI(source.url).host)
                    sources.read(source, module, now).onEach {
                    FeedLogic.validateItem(it)
                    require(it.moduleId == module.id && it.kind == module.kind)
                }.also { AiActivityRegistry.report("ready", count = it.size) } } }
            }
            val results = Channel<Pair<String,Result<List<FeedItem>>>>(Channel.BUFFERED)
            calls.forEach { (sourceModuleId,request) -> launch {
                val result = semaphore.withPermit {
                    try { Result.success(request()) }
                    catch (cancelled: CancellationException) { results.close(cancelled); throw cancelled }
                    catch (error: Exception) { Result.failure<List<FeedItem>>(error) }
                }
                results.send(sourceModuleId to result)
            } }
            // Consume completion order: a slow optional RSS source cannot hold back
            // a completed weather, repository or current-story result.
            repeat(calls.size) {
                val (sourceModuleId,result) = results.receive()
                val items = result.getOrNull()
                if (items != null) {
                    acceptPublic(items)
                    success++
                } else failure = failure ?: (result.exceptionOrNull() as? FeedFailure)?.code ?: "provider_error"
                published(sourceModuleId,items != null)
            }
            results.close()
        }

        // Public reading is independent of account renewal, inference and its request allowance.
        // Commit each completed source before resolving AI credentials; never hide RSS behind AI.
        readPublic(active, includeRss = true)
        if (credentialGeneration.get() != startingGeneration || !samePersonalization(repository.current(), initial))
            return@withLock RefreshOutcome(newItems = repository.current().items.count { it.id !in beforeIds })

        // Resolve AI only after public results are durably readable. A paused or
        // unavailable plan never switches to a stored API credential.
        val credential = credentialsLock.withLock {
            val latest = repository.current()
            val secret = if (latest.connection != initial.connection) null
            else if (latest.connection.mode == "chatgpt" && latest.aiPauseCode.isNotBlank() && !allowPlanRetry) {
                failure = latest.aiPauseCode; null
            } else try { credential(latest.connection) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = (error as? FeedFailure)?.code ?: "unauthorized"; null }
            secret to credentialGeneration.get()
        }
        val secret = credential.first
        val generation = credential.second

        if (secret != null) {
            // Serve least recently refreshed modules first so a local request cap cannot
            // indefinitely starve modules lower in the user's catalog.
            val ordered = active.filter { it.kind != "weather" }.sortedBy { module ->
                initial.items.filter { it.moduleId == module.id && it.aiGenerated }.maxOfOrNull { it.fetchedAtMillis } ?: 0L
            }
            val batches = (0 until initial.prefetchBatches).flatMap { ordered }
            for (module in batches) {
                if (module.kind == "horoscope" && module.zodiacSign.isBlank()) continue
                val current = repository.current()
                if (credentialGeneration.get() != generation || !samePersonalization(current, initial) || current.modules != initial.modules || current.connection != initial.connection) break
                var requestSecret = secret
                try {
                    if (initial.connection.mode == "chatgpt") requestSecret = credentialsLock.withLock {
                        if (credentialGeneration.get() != generation || repository.current().connection != initial.connection) null
                        else credential(initial.connection)
                    } ?: break
                    val reserved = reserveRequest()
                    if (credentialGeneration.get() != generation || !samePersonalization(reserved, initial) ||
                        reserved.modules != initial.modules || reserved.connection != initial.connection) break
                    val dueStars = StarredStories.due(reserved, module.id, now)
                    val discoveryModule = StarredStories.query(reserved, module, now)
                    val stateBeforeDiscovery = repository.current()
                    val candidateScope = AiRelevance094.scopeProviderDigest(reserved, module)
                    val candidateInteractionScope = AiSuggestedInteractions095.scopeProviderDigest(reserved, module, languageCode)
                    val protectedIds = stateBeforeDiscovery.savedIds + stateBeforeDiscovery.hiddenIds + stateBeforeDiscovery.starredStories.map { it.itemId }
                    val candidateItems = if (discoveryModule == module) stateBeforeDiscovery.items.asSequence()
                        .filter { item -> item.id in fetchedIds && item.moduleId == module.id && item.kind == module.kind &&
                            !item.aiGenerated && item.weather == null && item.kind !in setOf("weather", "horoscope") &&
                            item.id !in protectedIds && FeedLogic.safeUrl(item.sourceUrl) &&
                            (!AiRelevance094.isApplicable(stateBeforeDiscovery, item, now, candidateScope) ||
                                !AiSuggestedInteractions095.isApplicable(stateBeforeDiscovery, item, now, languageCode)) }
                        .sortedByDescending { it.fetchedAtMillis }.toList().let { candidates ->
                            FeedLogic.discoveryInputs(stateBeforeDiscovery, module, candidates, now, 8)
                        } else emptyList()
                    val result = AiActivityRegistry.run(module.id, module.kind, "discovery") {
                        AiActivityRegistry.report("preparing", contextEntries = FeedLogic.scopedContext(reserved, module).size)
                        val response = provider.discover(reserved, discoveryModule, requestSecret, languageCode, candidateItems)
                        AiActivityRegistry.report("validating")
                        // An optional malformed Read must not discard otherwise valid sourced items.
                        val validItems = response.items.filter { item ->
                            item.contentType != "original_read" || runCatching { FeedLogic.validateItem(item) }.isSuccess
                        }
                        validItems.forEach { FeedLogic.validateItem(it); require(it.moduleId == module.id && it.kind == module.kind) }
                        AiActivityRegistry.report("ready", count = validItems.size)
                        response.copy(items = validItems)
                    }
                    val items = result.items
                    val candidateFits = validatedCandidateFits(candidateItems, result.candidateFits)
                    val candidateInteractions = validatedCandidateInteractions(candidateItems, result.candidateInteractions)
                    repository.update { latest ->
                        if (credentialGeneration.get() != generation || !samePersonalization(latest, initial) || latest.modules != initial.modules || latest.connection != initial.connection) latest
                        else {
                            val acceptedItems = OriginalReads098.withinBudget(latest, items)
                            fetchedIds += acceptedItems.map { it.id }
                            val checked = StarredStories.checked(FeedLogic.merge(latest, acceptedItems, System.currentTimeMillis()), dueStars, System.currentTimeMillis())
                            val protectedNow = checked.savedIds + checked.hiddenIds + checked.starredStories.map { it.itemId }
                            val submitted = candidateItems.associateBy { it.id }
                            val enriched = checked.items.map { current ->
                                val fit = candidateFits[current.id]
                                val suggestions = candidateInteractions[current.id]
                                val sent = submitted[current.id]
                                if (sent == null || current.id in protectedNow || current.aiGenerated || current.weather != null ||
                                    AiRelevance094.contentDigest(sent) != AiRelevance094.contentDigest(current) ||
                                    AiSuggestedInteractions095.contentDigest(sent) != AiSuggestedInteractions095.contentDigest(current)) current
                                else {
                                    val nowCached = System.currentTimeMillis()
                                    val ranked = if (fit == null) current else current.copy(aiRelevance = AiRelevanceEstimate(fit, nowCached,
                                        AiRelevance094.contentDigest(current), candidateScope))
                                    if (suggestions == null) {
                                        if (AiSuggestedInteractions095.isApplicable(checked, current, nowCached, languageCode)) ranked
                                        else AiSuggestedInteractions095.clear(ranked)
                                    }
                                    else if (suggestions.isEmpty()) AiSuggestedInteractions095.clear(ranked)
                                    else ranked.copy(suggestedInteractions = suggestions,
                                        suggestedInteractionsContentDigest = AiSuggestedInteractions095.contentDigest(current),
                                        suggestedInteractionsScopeProviderDigest = candidateInteractionScope,
                                        suggestedInteractionsGeneratedAtMillis = nowCached)
                                }
                            }
                            checked.copy(items = enriched)
                                .copy(lastAiRefreshMillis = System.currentTimeMillis(), aiPauseCode = "")
                        }
                    }
                    published(module.id,true)
                    success++
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    published(module.id,false)
                    failure = (error as? FeedFailure)?.code ?: "invalid_response"
                    failure = recordFailure(initial.connection, generation, failure!!, requestSecret, (error as? FeedFailure)?.diagnostic)
                    operationDiagnostic("discovery", error, module.id)
                    if (failure in stopErrors) break
                }
            }
        }

        // Show text as soon as it is confirmed, then enrich only the current edition.
        // Optional publisher media never turns a usable article into a failed refresh.
        val snapshot = repository.current()
        val mediaCandidates = FeedLogic.edition(snapshot).filter { it.id in fetchedIds && it.media == null && it.contentType != "weather" }.take(8)
        if (enricher != null && mediaCandidates.isNotEmpty() && credentialGeneration.get() == generation) {
            try {
                val enriched = enricher.enrich(mediaCandidates).onEach(FeedLogic::validateItem).associateBy { it.id }
                repository.update { current ->
                    if (credentialGeneration.get() != generation || !samePersonalization(current, initial) || current.modules != initial.modules) current
                    else current.copy(items = current.items.map { item ->
                        if (mediaCandidates.any { it == item }) enriched[item.id] ?: item else item
                    })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Images are optional; retain verified source content. */ }
        }
        val current = repository.current()
        val newCount = current.items.count { it.id !in beforeIds }
        when {
            failure != null && success > 0 -> RefreshOutcome(error = failure, notice = "partial_refresh", newItems = newCount)
            failure != null -> RefreshOutcome(error = failure)
            FeedLogic.visible(current).isEmpty() -> RefreshOutcome(notice = "no_results")
            else -> RefreshOutcome(newItems = newCount)
        }
        } finally { _progress.update { it.copy(running=false,finishedAt=System.currentTimeMillis()) } }
    }

    open suspend fun ask(itemId: String?, question: String): AiAnswer = runAnswer(itemId, null, question, null)

    open suspend fun askConversation(conversationId: String, question: String, onText: (String) -> Unit): AiAnswer =
        runAnswer(null, conversationId, question, onText)

    /** Guarded overload used by explicitly selected suggestions; legacy callers keep the 3-arg path. */
    open suspend fun askConversation(
        conversationId: String,
        question: String,
        onText: (String) -> Unit,
        expectedCurrent: (FeedState) -> Boolean,
        expectedLanguage: String,
        staleFailureCode: String = "suggestion_changed",
        excludeUnusedAttachments: Boolean = false,
        onRequestDispatch: () -> Unit,
    ): AiAnswer = runAnswer(null, conversationId, question, onText, expectedCurrent, expectedLanguage,
        staleFailureCode, onRequestDispatch, excludeUnusedAttachments)

    /**
     * Explicit one-shot generation. This is never called while rendering/opening the sheet. The
     * target revision is checked atomically at request reservation and again after the provider
     * semaphore, immediately before external I/O. Incomplete output is never cached or padded.
     */
    open suspend fun generateSuggestionSet097(
        target: SuggestionTargetSnapshot097,
        expectedLanguage: String,
        expectedCurrent: (FeedState) -> Boolean = { true },
        onRequestDispatch: () -> Unit,
    ): AiSuggestionSet097 {
        if (expectedLanguage !in setOf("en", "sw")) throw FeedFailure("suggestion_changed")
        fun legacyQuestions(state: FeedState): List<String> = legacySuggestionQuestions097(
            state, target, expectedLanguage, System.currentTimeMillis())
        fun supportsSuggestions(state: FeedState): Boolean {
            val linkedConversation = if (target.kind == SuggestionTargetKind097.CONVERSATION)
                state.conversations.singleOrNull { it.id == target.targetId } else null
            val itemId = when (target.kind) {
                SuggestionTargetKind097.ITEM -> target.itemId
                SuggestionTargetKind097.CONVERSATION -> linkedConversation?.itemId
                else -> null
            }
            val linkedItem = itemId?.let { id -> state.items.singleOrNull { it.id == id } }
            val moduleId = when (target.kind) {
                SuggestionTargetKind097.MODULE -> target.moduleId
                SuggestionTargetKind097.CONVERSATION -> linkedConversation?.moduleId
                else -> null
            }
            val linkedModule = moduleId?.let { id -> state.modules.singleOrNull { it.id == id } }
            val itemAllowed = itemId == null || linkedItem?.let {
                it.kind !in setOf("weather", "horoscope") && it.weather == null
            } == true
            val moduleAllowed = moduleId == null || linkedModule?.kind !in setOf("weather", "horoscope")
            return itemAllowed && moduleAllowed
        }
        fun targetCurrent(state: FeedState): Boolean = SuggestionTargets097.current(state, target, expectedLanguage) &&
            expectedCurrent(state) && supportsSuggestions(state)
        val snapshot = credentialsLock.withLock {
            val current = repository.current()
            if (!SuggestionTargets097.current(current, target, expectedLanguage) || !expectedCurrent(current))
                throw FeedFailure("suggestion_changed")
            if (!supportsSuggestions(current)) throw FeedFailure("suggestion_unavailable")
            val targetKind = target.kind.name.lowercase(java.util.Locale.ROOT)
            val currentBatches = current.suggestionSets097.filter { record ->
                AiSuggestionCache097.isFresh(record, targetKind, target.targetId, target.revision, System.currentTimeMillis())
            }
            if (currentBatches.size >= AiSuggestionCache097.MAX_BATCHES_PER_TARGET)
                throw FeedFailure("suggestion_limit")
            val priorQuestions = (currentBatches.flatMap { it.questions } + legacyQuestions(current)).distinct()
            val secret = credential(current.connection) ?: throw FeedFailure("suggestion_unavailable")
            val requestLanguage = language()
            if (requestLanguage != expectedLanguage) throw FeedFailure("suggestion_changed")
            val reserved = reserveRequest { latest ->
                if (latest.connection != current.connection || requestLanguage != expectedLanguage || !targetCurrent(latest))
                    throw FeedFailure("suggestion_changed")
                true
            }
            SuggestionRequestSnapshot(secret, credentialGeneration.get(), reserved, requestLanguage, priorQuestions)
        }
        val current = snapshot.state
        val kind = target.kind.name.lowercase(java.util.Locale.ROOT)
        val priorQuestions = snapshot.priorQuestions
        if (priorQuestions.size >= AiSuggestionCache097.MAX_BATCHES_PER_TARGET * AiSuggestionCache097.QUESTION_COUNT)
            throw FeedFailure("suggestion_limit")
        val conversation = target.targetId.takeIf { target.kind == SuggestionTargetKind097.CONVERSATION }
            ?.let { id -> current.conversations.singleOrNull { it.id == id } ?: throw FeedFailure("suggestion_changed") }
        val selectedItem = when {
            target.kind == SuggestionTargetKind097.ITEM -> target.itemId?.let { id -> current.items.singleOrNull { it.id == id } }
            else -> conversation?.itemId?.let { id -> current.items.singleOrNull { it.id == id } }
        }
        if (target.kind == SuggestionTargetKind097.ITEM && selectedItem == null) throw FeedFailure("suggestion_changed")
        val selectedModule = when {
            target.kind == SuggestionTargetKind097.MODULE -> target.moduleId?.let { id -> current.modules.singleOrNull { it.id == id && it.enabled } }
            else -> conversation?.moduleId?.let { id -> current.modules.singleOrNull { it.id == id && it.enabled } }
                ?: selectedItem?.moduleId?.let { id -> current.modules.singleOrNull { it.id == id && it.enabled } }
        }
        if (target.moduleId != null && selectedModule == null) throw FeedFailure("suggestion_changed")
        if (selectedItem != null) {
            val itemModule = selectedModule ?: throw FeedFailure("suggestion_changed")
            if (itemModule.id != selectedItem.moduleId || itemModule.kind != selectedItem.kind)
                throw FeedFailure("suggestion_changed")
        }
        val requestConversation = conversation?.copy(
            turns = ConversationLogic.requestHistory(conversation),
            attachments = conversation.attachments.filter { it.usedAtMillis > 0L },
        )
        val providerItem = selectedItem?.let { item ->
            AiSuggestedInteractions095.clear(item.copy(aiRelevance = null, temporal = null))
        }
        val recentTopic = requestConversation?.let(ConversationLogic::requestHistory)
            ?.lastOrNull { it.role == "user" }?.text.orEmpty().take(500)
        val suggestionContext = when {
            selectedModule != null -> FeedLogic.contextForKinds(current, setOf(selectedModule.kind))
            selectedItem != null -> FeedLogic.contextForKinds(current, setOf(selectedItem.kind))
            requestConversation != null -> FeedLogic.contextForKinds(current,
                if (recentTopic.isNotBlank()) RecommendationPolicy.questionKinds(current, recentTopic) else emptySet())
            else -> current.context.filter { it.confirmed && PersonalProfile085.isGlobal(it) }.take(32)
        }
        val providerState = current.copy(
            // Suggestion generation is about one immutable selected target, not every cached item,
            // chat, or unsent draft on the device. Keep only the selected target's approved data.
            modules = current.modules.filter { it.enabled }.map { FeedModule(id = it.id, kind = it.kind) },
            context = suggestionContext,
            items = listOfNotNull(providerItem),
            conversations = listOfNotNull(requestConversation),
            suggestionSets097 = emptyList(), personalDailySelection098 = null,
            setup099 = Setup099State(), dismissedNotices = emptyMap(),
            briefs = emptyList(),
        )
        val scope = selectedModule?.kind ?: selectedItem?.kind ?: "general"
        val result = try {
            AiActivityRegistry.run(target.targetId ?: "general", scope, "suggestions") {
                val latest = repository.current()
                if (latest.connection != current.connection || credentialGeneration.get() != snapshot.credentialGeneration ||
                    language() != expectedLanguage || !targetCurrent(latest)) throw FeedFailure("suggestion_changed")
                currentCoroutineContext().ensureActive()
                onRequestDispatch()
                AiActivityRegistry.report("preparing", contextEntries = when {
                    selectedModule != null -> FeedLogic.scopedContext(current, selectedModule).size
                    else -> current.context.count { it.confirmed && PersonalProfile085.isGlobal(it) }
                })
                try {
                    provider.suggestMore(providerState, providerItem, requestConversation, selectedModule,
                        snapshot.secret, expectedLanguage, priorQuestions.takeLast(25))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: FeedFailure) {
                    throw FeedFailure(recordFailure(current.connection, snapshot.credentialGeneration,
                        error.code, snapshot.secret, error.diagnostic), error.diagnostic)
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: FeedFailure) { throw error }
        if (result.size != AiSuggestionCache097.QUESTION_COUNT ||
            !AiSuggestionCache097.areValidQuestions(result, priorQuestions))
            throw FeedFailure("suggestion_incomplete")
        currentCoroutineContext().ensureActive()
        val finalLanguage = language()
        if (credentialGeneration.get() != snapshot.credentialGeneration || finalLanguage != expectedLanguage ||
            !targetCurrent(repository.current())) throw FeedFailure("suggestion_changed")
        val record = AiSuggestionSet097(
            targetKind = target.kind.name.lowercase(java.util.Locale.ROOT), targetId = target.targetId, revision = target.revision,
            questions = result, generatedAtMillis = System.currentTimeMillis(),
        )
        if (!AiSuggestionCache097.isValid(record)) throw FeedFailure("suggestion_incomplete")
        repository.update { latest ->
            if (credentialGeneration.get() != snapshot.credentialGeneration || latest.connection != current.connection ||
                finalLanguage != expectedLanguage || !targetCurrent(latest)) throw FeedFailure("suggestion_changed")
            val latestPrior = (latest.suggestionSets097.asSequence().filter {
                AiSuggestionCache097.isFresh(it, kind, target.targetId, target.revision, System.currentTimeMillis())
            }.flatMap { it.questions.asSequence() }.toList() + legacyQuestions(latest)).distinct()
            if (latestPrior != priorQuestions ||
                !AiSuggestionCache097.areValidQuestions(result, latestPrior) ||
                latest.suggestionSets097.count { AiSuggestionCache097.isFresh(
                    it, kind, target.targetId, target.revision, System.currentTimeMillis()) } >= AiSuggestionCache097.MAX_BATCHES_PER_TARGET)
                throw FeedFailure("suggestion_changed")
            val targetKey = AiSuggestionCache097.key(record.targetKind, record.targetId)
            latest.copy(suggestionSets097 = AiSuggestionCache097.bounded(
                latest.suggestionSets097 + record, preserveTargetKey = targetKey))
        }
        return record
    }

    /** Bridge the pre-097 item-bound cache into novelty checks until its TTL expires. */
    private fun legacySuggestionQuestions097(
        state: FeedState,
        target: SuggestionTargetSnapshot097,
        appLanguage: String,
        now: Long,
    ): List<String> {
        val item = when (target.kind) {
            SuggestionTargetKind097.ITEM -> target.itemId?.let { id -> state.items.singleOrNull { it.id == id } }
            SuggestionTargetKind097.CONVERSATION -> {
                val thread = target.targetId?.let { id -> state.conversations.singleOrNull { it.id == id } }
                if (thread?.turns?.isEmpty() == true && thread.attachments.isEmpty())
                    thread.itemId?.let { id -> state.items.singleOrNull { it.id == id } }
                else null
            }
            else -> null
        } ?: return emptyList()
        if (!AiSuggestedInteractions095.isApplicable(state, item, now, appLanguage)) return emptyList()
        val kind = target.kind.name.lowercase(java.util.Locale.ROOT)
        val legacy = AiSuggestionSet097(kind, target.targetId, target.revision,
            item.suggestedInteractions.map { it.prompt }, item.suggestedInteractionsGeneratedAtMillis)
        return item.suggestedInteractions.map { it.prompt }.takeIf {
            AiSuggestionCache097.isFresh(legacy, kind, target.targetId, target.revision, now)
        }.orEmpty()
    }

    open suspend fun explain(itemId: String, onText: (String) -> Unit): AiAnswer = runAnswer(itemId, null,
        "Explain this item so I can understand it here. In about 220 words, state what happened or what this resource offers, " +
            "the useful background, and what it changes or what I can do next. Open and verify the linked source using web search where available. " +
            "Cite the sources you actually checked, distinguish reporting from interpretation, and say what remains uncertain. " +
            "If only an excerpt is available, be explicit; never pretend to have read the full article. Paraphrase rather than reproduce it. " +
            "Use my explicitly shared module context only when relevant. For horoscope content, treat it as entertainment without factual predictions.", onText)

    private suspend fun runAnswer(
        itemId: String?,
        conversationId: String?,
        question: String,
        onText: ((String) -> Unit)?,
        expectedCurrent: ((FeedState) -> Boolean)? = null,
        expectedLanguage: String? = null,
        staleFailureCode: String = "invalid_input",
        onRequestDispatch: (() -> Unit)? = null,
        excludeUnusedAttachments: Boolean = false,
    ): AiAnswer {
        if (question.isBlank() || question.length > 2000) throw FeedFailure("invalid_input")
        val snapshot = credentialsLock.withLock {
            val current = repository.current()
            if (itemId != null && current.items.none { it.id == itemId }) throw FeedFailure("invalid_input")
            if (conversationId != null && current.conversations.none { it.id == conversationId }) throw FeedFailure("invalid_input")
            if (expectedCurrent?.invoke(current) == false) throw FeedFailure(staleFailureCode)
            val secret = credential(current.connection) ?: throw FeedFailure("unauthorized")
            // Read language after credential retrieval, immediately before the atomic feed-state
            // reservation; explicit suggestion actions reject if the selected locale changed.
            val requestLanguage = language()
            if (expectedLanguage != null && requestLanguage != expectedLanguage) throw FeedFailure(staleFailureCode)
            val reserved = reserveRequest { latest ->
                if (latest.connection != current.connection || expectedCurrent?.invoke(latest) == false) throw FeedFailure(staleFailureCode)
                true
            }
            AnswerRequestSnapshot(secret, credentialGeneration.get(), reserved, requestLanguage)
        }
        val secret = snapshot.secret
        val generation = snapshot.credentialGeneration
        val current = snapshot.state
        val requestLanguage = snapshot.language
        val savedThread = conversationId?.let { id -> current.conversations.find { it.id == id } ?: throw FeedFailure("invalid_input") }
        val requestThread = savedThread?.let { thread ->
            if (excludeUnusedAttachments) thread.copy(attachments = thread.attachments.filter { it.usedAtMillis > 0L }) else thread
        }
        // The selected chat is also represented inside FeedState. Sanitize both views so a
        // provider cannot accidentally serialize an unsent attachment through either argument.
        val requestState = if (excludeUnusedAttachments && savedThread != null && requestThread != null) {
            current.copy(conversations = current.conversations.map { thread ->
                if (thread.id == savedThread.id) requestThread else thread
            })
        } else current
        val selectedItemId = savedThread?.itemId ?: itemId
        val item = selectedItemId?.let { id -> current.items.find { it.id == id } }
        val thread = savedThread ?: AiConversation(itemId = selectedItemId, moduleId = item?.moduleId)
        val module = thread.moduleId?.let { id -> current.modules.find { it.id == id } }
        val answer = try { AiActivityRegistry.run(selectedItemId ?: savedThread?.id ?: "general", module?.kind ?: item?.kind ?: "general", "answer") {
            // Semaphore wait can be long. Revalidate exact suggestion content/scope again before
            // authorizing external I/O; only then acknowledge dispatch to navigation cancellation.
            val latest = repository.current()
            if (latest.connection != current.connection || credentialGeneration.get() != generation ||
                expectedCurrent?.invoke(latest) == false || expectedLanguage != null && language() != expectedLanguage)
                throw FeedFailure(staleFailureCode)
            currentCoroutineContext().ensureActive()
            onRequestDispatch?.invoke()
            if (onText == null) provider.ask(requestState, item, question.trim(), secret, requestLanguage)
            else provider.streamConversation(requestState, item, requestThread ?: thread, question.trim(), secret, requestLanguage) { text ->
                if (credentialGeneration.get() == generation) onText(text.take(24000))
            }
        } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: FeedFailure) { throw FeedFailure(recordFailure(current.connection, generation, error.code, secret, error.diagnostic), error.diagnostic) }
        if (answer.answer.isBlank() || answer.answer.length > 24000 || answer.citations.size > 20 ||
            answer.citations.any { !FeedLogic.safeUrl(it.url) || it.title.length > 300 }) throw FeedFailure("invalid_response")
        val latest = repository.current()
        if (credentialGeneration.get() != generation || !samePersonalization(latest, current) || latest.connection != current.connection ||
            (module != null && latest.modules.find { it.id == module.id } != module) ||
            (savedThread != null && latest.conversations.find { it.id == savedThread.id } != savedThread)) throw FeedFailure("invalid_input")
        if (latest.aiPauseCode.isNotBlank()) repository.update { state ->
            if (credentialGeneration.get() == generation && state.connection == current.connection) state.copy(aiPauseCode = "") else state
        }
        return answer
    }

    companion object {
        private val pausedErrors = setOf("chatgpt_limit", "chatgpt_permission", "chatgpt_ineligible", "chatgpt_policy", "chatgpt_capability", "chatgpt_reauth")
        private val stopErrors = pausedErrors + setOf("unauthorized", "quota", "rate_limit", "limit_reached", "chatgpt_unavailable", "chatgpt_interrupted", "offline")
    }
}
