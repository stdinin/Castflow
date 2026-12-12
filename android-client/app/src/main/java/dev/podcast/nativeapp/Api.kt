package dev.podcast.nativeapp
import androidx.core.graphics.toColorInt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Base64

private val numericId = Regex("\\d+")

internal fun isAppleCatalogId(id: String): Boolean = id.matches(numericId)

data class PodcastItem(
    val id: String,
    val type: String,
    val title: String,
    val author: String,
    val artwork: String,
    val audio: String,
    val description: String,
    val duration: Long,
    val url: String = "",
    val showId: String = "",
    val feedUrl: String = "",
    val guid: String = "",
    val pubDateMs: Long = 0L,
    val chaptersUrl: String = "",
    val fileSizeBytes: Long = 0L
)
data class EditorialSection(val id: String, val title: String, val items: List<PodcastItem>)
data class BrowseCategory(val id: String, val title: String, val artwork: String, val route: String, val color: Long = 0xFFE9EDF4)
data class PageResult<T>(val items: List<T>, val cursors: List<String> = emptyList())
internal fun parseBrowseCategories(payload: JSONObject, storefront: String, language: String): List<BrowseCategory> {
    val result = linkedMapOf<String, BrowseCategory>()
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                val attributes = value.optJSONObject("attributes")
                val link = attributes?.optJSONObject("link")
                if (link != null && link.optString("label").isNotBlank()) {
                    val uri = runCatching { URI(link.optString("url")) }.getOrNull()
                    val query = uri?.rawQuery.orEmpty().split('&').filter { it.isNotBlank() }
                        .associate { part ->
                            val name = part.substringBefore('=')
                            name to java.net.URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
                        }
                    val id = query["id"] ?: query["fcId"]
                    val route = when {
                        uri?.path?.contains("top-charts") == true -> "charts:26"
                        uri?.path?.contains("viewGenre") == true && id != null -> "charts:$id"
                        uri?.path?.contains("viewGrouping") == true && id != null ->
                            withEditorialWebContext("/v1/editorial/$storefront/groupings/$id", language)
                        uri?.path?.contains("viewMultiRoom") == true && id != null ->
                            withEditorialWebContext("/v1/editorial/$storefront/multirooms/$id", language)
                        else -> null
                    }
                    if (route != null) {
                        val artwork = attributes.optJSONObject("artwork")
                        val art = artwork?.optString("url")
                            ?.replace("{w}", "800")
                            ?.replace("{h}", "200")
                            ?.replace("{c}", "bb")
                            ?.replace("{f}", "png")
                            .orEmpty()
                        fun color(key: String, fallback: Long) = runCatching {
                            ("#" + artwork?.optString(key)).toColorInt().toLong() and 0xffffffffL
                        }.getOrDefault(fallback)
                        result[route] = BrowseCategory(
                            value.optString("id"),
                            link.optString("label"),
                            art,
                            route,
                            color("bgColor", 0xFFE9EDF4)
                        )
                    }
                }
                value.keys().forEach { walk(value.opt(it)) }
            }
            is JSONArray -> (0 until value.length()).forEach { walk(value.opt(it)) }
        }
    }
    walk(payload)
    return result.values.toList()
}

internal fun parseEditorialSections(payload: JSONObject): List<EditorialSection> {
    val found = linkedMapOf<String, PodcastItem>()
    val sections = linkedMapOf<String, EditorialSection>()
    fun walk(value: Any?) {
        when (value) {
            is JSONObject -> {
                val contents = value.optJSONObject("relationships")?.optJSONObject("contents")
                    ?.optJSONArray("data")?.items()
                    ?.filter { it.optString("type") in setOf("podcasts", "podcast-episodes") && it.optJSONObject("attributes")?.has("name") == true }
                    ?.map { it.item() }
                    .orEmpty()
                val title = value.optJSONObject("attributes")?.optString("name") ?: ""
                if (title.isNotBlank() && contents.isNotEmpty()) {
                    sections[value.optString("id")] = EditorialSection(value.optString("id"), title, contents)
                }
                if (value.optString("type") == "podcasts" && value.optJSONObject("attributes")?.has("name") == true) {
                    val item = value.item()
                    found.putIfAbsent(item.id, item)
                }
                value.keys().forEach { walk(value.opt(it)) }
            }
            is JSONArray -> (0 until value.length()).forEach { walk(value.opt(it)) }
        }
    }
    walk(payload)
    return uniqueEditorialSections(sections.values.toList()).ifEmpty {
        if (found.isEmpty()) emptyList() else listOf(EditorialSection("editorial", "编辑精选", found.values.toList()))
    }
}
internal fun withEditorialWebContext(path: String, language: String): String {
    if (!path.startsWith("/v1/editorial/")) return path
    val query = path.substringAfter('?', "")
    val names = query.split('&').filter { it.isNotBlank() }.map { it.substringBefore('=') }.toSet()
    val additions = buildList {
        if ("platform" !in names) add("platform=web")
        if ("l" !in names) add("l=${URLEncoder.encode(language, "UTF-8")}")
    }
    if (additions.isEmpty()) return path
    val separator = if ('?' in path) "&" else "?"
    return path + separator + additions.joinToString("&")
}
fun JSONArray.items(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject.relationshipId(name: String): String {
    val related = optJSONObject("relationships")?.optJSONObject(name)?.opt("data")
    return when (related) {
        is JSONArray -> related.optJSONObject(0)?.optString("id").orEmpty()
        is JSONObject -> related.optString("id")
        else -> ""
    }
}
fun JSONObject.item(): PodcastItem {
    val a = optJSONObject("attributes") ?: JSONObject()
    val url = a.optString("url")
    val showId = relationshipId("podcasts").ifBlank { relationshipId("podcast") }.ifBlank {
        a.optString("podcastId")
    }.ifBlank {
        Regex("/id(\\d+)").find(url)?.groupValues?.getOrNull(1).orEmpty()
    }
    val pubDateMs = RssFeedParser.parseRssDateMs(a.optString("releaseDateTime"))
    return PodcastItem(
        optString("id"),
        optString("type"),
        a.optString("name"),
        a.optString("artistName"),
        a.optJSONObject("artwork")?.optString("url")?.replace("{w}", "600")?.replace("{h}", "600")?.replace("{f}", "jpg") ?: "",
        a.optString("assetUrl"),
        a.optJSONObject("description")?.optString("standard") ?: "",
        a.optLong("durationInMilliseconds"),
        url,
        showId,
        a.optString("feedUrl"),
        a.optString("guid"),
        pubDateMs
    )
}
class Api(
    private val userToken: () -> String?,
    private val bearerLoader: (() -> String)? = null
) {
    private val publicCache = object : LinkedHashMap<String,Pair<Long,JSONObject>>(8,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Pair<Long,JSONObject>>?) = size > 8
    }
    private var regionCheckedAt = 0L
    private var regionUser: String? = null
    private class HttpFailure(val code: Int) : java.io.IOException(if (code == 403) "登录会话不可用，请重新登录" else "请求失败（$code）")
    @Volatile private var bearer = ""
    private val bearerRefreshLock = kotlinx.coroutines.sync.Mutex()
    var homeFailures = emptyList<String>()
        private set
    suspend fun home(signedIn: Boolean): List<EditorialSection> = coroutineScope {
        val failures = java.util.concurrent.CopyOnWriteArrayList<String>()
        val jobs = mutableListOf<kotlinx.coroutines.Deferred<EditorialSection?>>()
        if(signedIn) listOf("新单集" to "library/new-episodes", "继续播放" to "continue-playing/podcast-episodes", "最近播放" to "recent/played/podcast-episodes").forEach { (title,path) ->
            jobs += async { try { val data = request("/v1/me/$path?limit=12",true).optJSONArray("data")?.items()?.map { it.item() } ?: emptyList(); EditorialSection(path,title,data) } catch(e: Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; failures += title; null } }
        }
        jobs += async { try { val r = request("/v1/catalog/$storefront/charts?chart=top&genre=26&types=podcasts&limit=12"); val items = r.optJSONObject("results")?.optJSONArray("podcasts")?.items()?.flatMap { it.optJSONArray("data")?.items() ?: emptyList() }?.map { it.item() } ?: emptyList(); EditorialSection("popular","热门节目",items) } catch(e: Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; failures += "热门节目"; null } }
        val basics = jobs.awaitAll().filterNotNull().filter { it.items.isNotEmpty() }
        val editorial = try { editorial() } catch(e: Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; failures += "编辑精选"; emptyList() }
        homeFailures = failures.toList()
        uniqueEditorialSections(basics + editorial)
    }
    @Volatile var storefront = "cn"
    private fun cursors(paths: List<String>): List<String> = paths.filter { it.isNotBlank() }.distinct()
    private fun page(data: JSONObject): PageResult<PodcastItem> {
        return PageResult(
            data.optJSONArray("data")?.items()?.map { it.item() }.orEmpty(),
            cursors(listOf(data.optString("next")))
        )
    }
    suspend fun more(cursors: List<String>): PageResult<PodcastItem> {
        val uri = URI(cursors.firstOrNull() ?: return PageResult(emptyList()))
        require(uri.host == null || (uri.scheme == "https" && uri.host == "amp-api.podcasts.apple.com"))
        require(uri.path.startsWith("/v1/"))
        val remaining = cursors.drop(1)
        val payload = request(uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: ""), uri.path.startsWith("/v1/me/"))
        val result = resultsPage(payload)
        return result.copy(cursors = cursors(result.cursors + remaining))
    }
    private fun resultsPage(payload: JSONObject): PageResult<PodcastItem> {
        val blocks = resultBlocks(payload) ?: return page(payload)
        return PageResult(resultItems(blocks), cursors(blocks.map { it.optString("next") }))
    }
    private fun resultBlocks(payload: JSONObject): List<JSONObject>? {
        val results = payload.optJSONObject("results") ?: return null
        return results.keys().asSequence().flatMap { key ->
            when(val value = results.opt(key)) { is JSONArray -> value.items().asSequence(); is JSONObject -> sequenceOf(value); else -> emptySequence() }
        }.toList()
    }
    private fun resultItems(blocks: List<JSONObject>) =
        blocks.flatMap { it.optJSONArray("data")?.items().orEmpty() }.map { it.item() }
    private fun http(url: String, method: String = "GET", account: Boolean = false, body: JSONObject? = null): String {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host in setOf("podcasts.apple.com", "amp-api.podcasts.apple.com"))
        val c = uri.toURL().openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.connectTimeout = 20000; c.readTimeout = 25000; c.requestMethod = method
        if (uri.host.startsWith("amp-api")) {
            c.setRequestProperty("Authorization", "Bearer $bearer")
            if (account) userToken()?.let { c.setRequestProperty("media-user-token", it) }
            c.setRequestProperty("Origin", "https://podcasts.apple.com")
        }
        try {
            if(body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) } }
            val code = c.responseCode
            if (code !in 200..299) {
                c.errorStream?.use { it.readBytes() }
                throw HttpFailure(code)
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
    @Synchronized private fun ensureBearer(force: Boolean = false) {
        if (!force && bearer.isNotEmpty()) {
            val expiry = runCatching {
                val payload = Base64.getUrlDecoder().decode(bearer.split('.')[1])
                JSONObject(payload.toString(Charsets.UTF_8)).optLong("exp")
            }.getOrDefault(0)
            if (expiry > System.currentTimeMillis() / 1000 + 60) return
        }
        bearerLoader?.let {
            bearer = it()
            return
        }
        val html = http("https://podcasts.apple.com/cn/new")
        val path = Regex("<script[^>]+src=\"(/assets/index[^\"]+\\.js)\"").find(html)?.groupValues?.get(1) ?: error("暂时无法获取服务配置")
        val js = http("https://podcasts.apple.com$path")
        bearer = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").find(js)?.value ?: error("暂时无法获取服务令牌")
    }
    internal suspend fun refreshBearerIfNeeded(failedBearer: String) {
        bearerRefreshLock.withLock {
            if (bearer == failedBearer) ensureBearer(force = true)
        }
    }
    suspend fun request(path: String, account: Boolean = false, method: String = "GET", body: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        val requestedPath = if (path.startsWith("/v1/editorial/")) withEditorialWebContext(path, contentLanguage()) else path
        val cacheKey = "${contentLanguage()}\u0000$storefront\u0000$requestedPath"
        val cacheable = method == "GET" && !account && requestedPath.startsWith("/v1/editorial/")
        if(cacheable) synchronized(publicCache) { publicCache[cacheKey] }?.let { (time,data) -> if(System.currentTimeMillis()-time < 180_000) return@withContext data }
        ensureBearer()
        require(requestedPath.startsWith("/v1/"))
        val usedBearer = bearer
        val text = try { http("https://amp-api.podcasts.apple.com$requestedPath", method, account, body) }
        catch (e: HttpFailure) {
            // Retry only reads; repeating a mutation after an ambiguous response
            // could accidentally duplicate an operation.
            if (e.code != 401 || method != "GET") throw e
            refreshBearerIfNeeded(usedBearer)
            http("https://amp-api.podcasts.apple.com$requestedPath", method, account)
        }
        val data = if (text.isBlank()) JSONObject() else JSONObject(text)
        if(cacheable) synchronized(publicCache) { publicCache[cacheKey] = System.currentTimeMillis() to data }
        data
    }
    fun clearPublicCache() {
        synchronized(publicCache) { publicCache.clear() }
    }
    suspend fun accountRegion() {
        val user = userToken()
        if(user == regionUser && regionCheckedAt > 0 && System.currentTimeMillis()-regionCheckedAt < 120_000) return
        val rows = request("/v1/me/storefront", true).optJSONArray("data")
        rows?.optJSONObject(0)?.optString("id")?.takeIf { it.matches(Regex("[a-z]{2}")) }?.let { storefront = it }
        regionUser = user; regionCheckedAt = System.currentTimeMillis()
    }
    suspend fun charts(episodes: Boolean = false, subscribers: Boolean = false, genre: String = "26"): PageResult<PodcastItem> {
        return resultsPage(chartPayload(episodes, subscribers, genre, 30))
    }
    private suspend fun chartPayload(episodes: Boolean, subscribers: Boolean, genre: String, limit: Int): JSONObject {
        val type = if (episodes) "podcast-episodes" else "podcasts"
        require(genre.matches(numericId))
        val chart = if (subscribers) "top-subscriber" else "top"
        return request("/v1/catalog/$storefront/charts?chart=$chart&genre=$genre&types=$type&limit=$limit")
    }

    suspend fun discovery(): List<EditorialSection> = coroutineScope {
        val previews = DiscoveryChart.entries.map { chart ->
            async {
                // Reading a preview must not change the cursor of an open chart.
                val items = try {
                    val payload = chartPayload(chart == DiscoveryChart.Episodes, chart == DiscoveryChart.Subscribers, "26", 6)
                    resultItems(resultBlocks(payload).orEmpty()).distinctBy { it.type to it.id }.take(6)
                } catch (e: java.io.IOException) {
                    emptyList()
                }
                EditorialSection(chart.shelfId, chart.title, items)
            }
        }
        val editorial = try { editorial() } catch (e: java.io.IOException) { emptyList() }
        return@coroutineScope mergeDiscovery(previews.awaitAll(), editorial)
    }
    suspend fun categories(): List<BrowseCategory> = withContext(Dispatchers.Default) {
        val payload = request("/v1/editorial/$storefront/groupings?name=search-landing&platform=web&l=${contentLanguage()}")
        parseBrowseCategories(payload, storefront, contentLanguage())
    }
    suspend fun category(category: BrowseCategory): PageResult<PodcastItem> {
        if(category.route.startsWith("charts:")) return charts(genre = category.route.substringAfter(':'))
        val payload = request(withEditorialWebContext(category.route, contentLanguage()))
        val found = linkedMapOf<String,PodcastItem>()
        fun walk(x: Any?) { when(x) {
            is JSONObject -> { if(x.optString("type") in setOf("podcasts","podcast-episodes") && x.optJSONObject("attributes")?.has("name") == true) { val item = x.item(); found[item.type+item.id] = item }; x.keys().forEach { walk(x.opt(it)) } }
            is JSONArray -> (0 until x.length()).forEach { walk(x.opt(it)) }
        } }
        withContext(Dispatchers.Default) { walk(payload) }; return PageResult(found.values.toList())
    }
    private suspend fun editorial(): List<EditorialSection> = withContext(Dispatchers.Default) {
        val payload = request("/v1/editorial/$storefront/groupings?platform=web&name=podcasts&include%5Bgroupings%5D=category&l=${contentLanguage()}")
        parseEditorialSections(payload)
    }
    suspend fun search(term: String, category: String = "节目"): PageResult<PodcastItem> {
        return resultsPage(request(searchPath(term, storefront, category)))
    }
    suspend fun library(path: String): PageResult<PodcastItem> = page(request("/v1/me/$path?limit=30", true))
    suspend fun podcast(id: String): PodcastItem {
        require(isAppleCatalogId(id))
        return request("/v1/catalog/$storefront/podcasts/$id").getJSONArray("data").getJSONObject(0).item()
    }
    suspend fun episodes(id: String): PageResult<PodcastItem> = page(request("/v1/catalog/$storefront/podcasts/$id?include=episodes").optJSONArray("data")?.optJSONObject(0)?.optJSONObject("relationships")?.optJSONObject("episodes") ?: JSONObject())
    internal suspend fun publicPodcastEpisodes(id: String, region: String): List<PodcastItem> {
        require(isAppleCatalogId(id) && region.matches(Regex("[a-z]{2}")))
        val route = "/v1/catalog/$region/podcasts/$id/episodes"
        val visited = mutableSetOf<String>()
        var cursor: String? = "$route?limit=100"
        val episodes = mutableListOf<PodcastItem>()
        while (cursor != null) {
            check(visited.add(cursor)) { "The podcast catalog returned a repeated cursor" }
            val result = page(request(cursor))
            episodes.addAll(result.items)
            cursor = result.cursors.firstOrNull()?.let {
                val uri = URI(it)
                require(uri.host == null || (uri.scheme == "https" && uri.host == "amp-api.podcasts.apple.com"))
                require(uri.rawPath == route)
                val query = uri.rawQuery.orEmpty()
                val limit = if (query.split('&').any { parameter -> parameter.startsWith("limit=") }) "" else "&limit=100"
                "$route?$query$limit"
            }
        }
        return episodes
    }
    suspend fun episode(id: String): PodcastItem = request("/v1/catalog/$storefront/podcast-episodes/$id?extend=feedUrl").getJSONArray("data").getJSONObject(0).item()
    suspend fun update(item: PodcastItem, add: Boolean) {
        require(item.id.matches(numericId))
        val kind = if (item.type == "podcasts") "podcasts" else "podcast-episodes"
        request("/v1/me/library/$kind/${item.id}", true, if (add) "POST" else "DELETE")
    }
    suspend fun playbackPosition(id: String): JSONObject? {
        require(id.matches(numericId))
        return request("/v1/me/playback/positions/podcast-episodes?ids=$id", true).optJSONArray("data")?.items()?.firstOrNull { it.optString("id") == id }?.optJSONObject("attributes")
    }
    suspend fun savePosition(id: String, position: Long, completed: Boolean, timestamp: String) {
        require(id.matches(numericId))
        request("/v1/me/playback/positions/podcast-episodes/$id", true, "PUT", JSONObject().put("type","playback-positions").put("attributes", JSONObject().put("positionInMilliseconds",position).put("completed",completed).put("recordedAtTimestamp",timestamp)))
    }
}

internal fun searchPath(term: String, storefront: String, category: String): String {
    val types = if (category == "单集") "podcast-episodes" else "podcasts"
    return "/v1/catalog/$storefront/search?term=${URLEncoder.encode(term, "UTF-8")}&types=$types&limit=20"
}
