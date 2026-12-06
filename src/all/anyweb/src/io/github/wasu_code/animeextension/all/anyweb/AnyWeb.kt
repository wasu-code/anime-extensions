package io.github.wasu_code.animeextension.all.anyweb

import android.app.Application
import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import main.java.eu.kanade.tachiyomi.lib.playlistutils.PlaylistUtils
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.getValue
import kotlin.text.endsWith
import kotlin.text.startsWith

/**
 * Defines the strategy used to locate and extract playable video sources
 * from a given URL or page.
 *
 * One of: [AUTO], [DIRECT_LINK], [EPISODE_PAGE], [EPISODE_INDEX], [SEASON_INDEX]
 */
enum class ParsingStrategy {
    /** Tries to automatically determine the best parsing strategy based on the URL or content. */
    AUTO,

    /** Treats the URL as a direct link to a video file or playlist. */
    DIRECT_LINK,

    /** Parses a single episode page to extract the actual video URL(s). */
    EPISODE_PAGE,

    /** Parses a page containing multiple episode links, then processes each episode page. */
    EPISODE_INDEX,

    /** Parses a page listing multiple episode indexes, then processes each episode index. */
    SEASON_INDEX,
}

const val EXCLUDE_SELECTOR_DEFAULTS = "nav, footer, header, aside, .comments"

val REGEX = "http://(.*)\\.(.*)\\.aniyomi\\.invalid/(.*)".toRegex()

class AnyWeb : AnimeHttpSource(), ConfigurableAnimeSource {
    override val name = "AnyWeb"
    override val baseUrl = ""
    override val lang = "all"
    override val supportsLatest = false

    private val preferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000)
    }

    private fun wrapUrl(url: String, parsingStrategy: ParsingStrategy, indexDepth: Int = 3) =
        "http://$parsingStrategy.$indexDepth.aniyomi.invalid/$url"

    /** Extracts the parsing strategy and URL from anime URL. */
    fun unwrapUrl(url: String): Triple<ParsingStrategy?, String, Int> {
        val matchResult = REGEX.find(url) ?: return Triple(null, url, 0)
        val (parsingStrategyString, indexDepth, url) = matchResult.destructured
        val parsingStrategyEnum = ParsingStrategy.valueOf(parsingStrategyString)
        return Triple(parsingStrategyEnum, url, indexDepth.toInt())
    }

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage {
        if (!query.startsWith("http")) throw UnsupportedOperationException("URL expected")

        val parsingStrategyIndex = filters.find { it is ParsingStrategyFilter }?.state
        val parsingStrategy = ParsingStrategy.entries[parsingStrategyIndex as Int]

        val indexDepth = (filters.find { it is IndexDepthFilter }?.state as String).toIntOrNull()

        val entry = SAnime.create().apply {
            url = if (indexDepth == null) {
                wrapUrl(query, parsingStrategy)
            } else {
                wrapUrl(query, parsingStrategy, indexDepth)
            }
        }

        if (parsingStrategy == ParsingStrategy.SEASON_INDEX) {
            entry.apply { fetch_type = FetchType.Seasons }
        }

        return AnimesPage(listOf(entry), false)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        ParsingStrategyFilter(),
        IndexDepthFilter(),
    )

    class ParsingStrategyFilter : AnimeFilter.Select<String>(
        "Parsing strategy",
        ParsingStrategy.entries.map { it.toString() }.toTypedArray(),
        0,
    )

    class IndexDepthFilter : AnimeFilter.Text("Index depth")

    /**
     * Tries to automatically determine the best [ParsingStrategy] based on the headers or content.
     * Uses [ParsingStrategy.EPISODE_PAGE] as fallback.
     */
    fun guessParsingStrategy(response: Response, document: Document): ParsingStrategy {
        // mimeType suggest video or playlist
        val isDirectLink = response.headers["Content-Type"]?.let {
            it.startsWith("video/") || it.endsWith("vnd.apple.mpegurl")
        } ?: false

        // is webpage and contains no video elements -> assume it contains links to episode pages
        val isEpisodeIndex = !isDirectLink && document.selectFirst("video") == null

        return when {
            isDirectLink -> ParsingStrategy.DIRECT_LINK
            isEpisodeIndex -> ParsingStrategy.EPISODE_INDEX
            else -> ParsingStrategy.EPISODE_PAGE
        }
    }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        var (parsingStrategy, url) = unwrapUrl(anime.url)

        val response = network.client.newCall(GET(url))
            .awaitSuccess()

        val document = response.asJsoup()

        if (parsingStrategy == ParsingStrategy.AUTO) {
            parsingStrategy = guessParsingStrategy(response, document)
        }

        val anime = SAnime.create().apply {
            this.url = url
        }

        when (parsingStrategy) {
            ParsingStrategy.DIRECT_LINK -> {
                anime.apply {
                    title = "Direct"
                    status = SAnime.COMPLETED
                }
            }
            ParsingStrategy.EPISODE_PAGE -> anime.apply {
                title = findTitle(document)
                description = findDescription(document)
                thumbnail_url = findCover(document)
                author = findAuthor(document)
                status = SAnime.COMPLETED
            }
            else -> anime.apply {
                title = findTitle(document)
                description = findDescription(document)
                thumbnail_url = findCover(document)
                author = findAuthor(document)
            }
        }

        return anime
    }

    override fun getAnimeUrl(anime: SAnime): String {
        val (_, url) = unwrapUrl(anime.url)
        return url
    }

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> {
        val (_, url, indexDepth) = unwrapUrl(anime.url)

        return animeFromIndex(url, indexDepth)
    }

    private fun <T> entriesFromIndex(
        url: String,
        maxDepth: Int,
        createEntry: (Element, Int) -> T,
    ): List<T> {
        val document = network.client.newCall(GET(url, headers)).execute().asJsoup()
        //TODO if URL contains fragment (like #someId) use it when searching

        // Ignore links in footer/header
        val excludeSelector =
            preferences.getString("INDEX_EXCLUDE_SELECTOR", null)
                ?: EXCLUDE_SELECTOR_DEFAULTS

        document.select(excludeSelector).forEach { it.remove() }

        val selectors = mutableListOf<String>()
        val weights = mutableListOf<Int>()

        for (d in 1..maxDepth) {
            val path = List(d) { "> *" }.joinToString(" ")
            val selector = ("$path > a")
                .replace("> * > a", "> a") // fix for depth=1
            selectors += selector
            weights += maxOf(1, maxDepth - (d - 1)) // e.g. depth 1 = 3, depth 2 = 2, etc.
        }

        val candidates = document.select("*").filter { element ->
            selectors.any { sel -> element.select(sel).isNotEmpty() }
        }

        var bestScore = 0
        var bestContainer: Element? = null

        for (container in candidates) {
            var score = 0

            for ((i, sel) in selectors.withIndex()) {
                val count = container.select(sel).size
                score += count * weights[i]
            }

            if (score > bestScore) {
                bestScore = score
                bestContainer = container
            }
        }

        val items = bestContainer?.select("a")?.mapIndexed { index, a ->
            createEntry(a, index)
        } ?: emptyList()

        return items.reversed()
    }

    private fun episodesFromIndex(
        url: String,
        maxDepth: Int,
    ): List<SEpisode> {
        return entriesFromIndex(url, maxDepth) { a, index ->
            SEpisode.create().apply {
                name = a.text().ifBlank { "Untitled" }
                this.url = a.absUrl("href")
                episode_number = index.toFloat()
            }
        }
    }

    private fun animeFromIndex(
        url: String,
        maxDepth: Int,
    ): List<SAnime> {
        return entriesFromIndex(url, maxDepth) { a, _ ->
            SAnime.create().apply {
                title = a.text().ifBlank { "Untitled" }
                this.url = wrapUrl(a.absUrl("href"), ParsingStrategy.EPISODE_INDEX)
                thumbnail_url = a.selectFirst("img")?.absUrl("src")
            }
        }
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        var (parsingStrategy, url, indexDepth) = unwrapUrl(anime.url)

        val response = network.client.newCall(GET(url))
            .awaitSuccess()

        val document = response.asJsoup()

        if (parsingStrategy == ParsingStrategy.AUTO) {
            parsingStrategy = guessParsingStrategy(response, document)
        }

        val episodes: List<SEpisode> = when (parsingStrategy) {
            ParsingStrategy.DIRECT_LINK -> {
                listOf(
                    SEpisode.create().apply {
                        name = "Video file"
                        this.url = anime.url
                    },
                )
            }
            ParsingStrategy.EPISODE_PAGE -> {
                val title = findTitle(document)
                findVideos(document).map { videoUrl ->
                    SEpisode.create().apply {
                        name = title
                        this.url = videoUrl
                    }
                }
            }
            ParsingStrategy.EPISODE_INDEX -> episodesFromIndex(url, indexDepth).map {
                it.url = wrapUrl(it.url, ParsingStrategy.EPISODE_PAGE)
                it
            }
            ParsingStrategy.SEASON_INDEX -> {
                //TODO: use seasons instead of joining it here
                val seasons = episodesFromIndex(url, indexDepth)
                seasons.flatMapIndexed { seasonIndex, season ->
                    episodesFromIndex(season.url, indexDepth).map { episode ->
                        episode.episode_number = seasonIndex + (episode.episode_number + 1) / 100f
                        episode.url = wrapUrl(episode.url, ParsingStrategy.EPISODE_PAGE)
                        episode
                    }
                }
            }
            else -> emptyList()
        }

        return episodes
    }

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = getVideoList(episode).toHosterList()

    private suspend fun getVideoList(episode: SEpisode): List<Video> {
        var (parsingStrategy, url) = unwrapUrl(episode.url)

        // if url still requires parsing, fetch page and find video url
        if (parsingStrategy == ParsingStrategy.EPISODE_PAGE) {
            val document = network.client.newCall(GET(url, headers)).awaitSuccess().asJsoup()
            url = findVideos(document).first()
        }

        val cleanUrl = url.substringBefore("?")
        return when (cleanUrl.substringAfterLast(".")) {
            "m3u8" -> PlaylistUtils(network.client, headers).extractFromHls(
                playlistUrl = url,
                masterHeaders = headers,
                videoHeaders = headers,
            )
            "mpd" -> PlaylistUtils(network.client, headers).extractFromDash(
                mpdUrl = url,
                mpdHeaders = headers,
                videoHeaders = headers,
                videoNameGen = { quality: String -> quality },
            )
            else -> listOf(
                Video(
                    videoTitle = "default",
                    videoUrl = url,
                    headers = headers
                ),
            )
        }
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = "INDEX_DEPTH"
            title = "Index Depth"
            dialogTitle = "Set Index Depth"
            summary = """
                Defines how deep the DOM is scanned to auto-detect chapter links (when searching index:<url>).
                Setting this to 1 will detect only links that are placed one after another in the DOM (e.g. in a single list or container).
                Higher values increase scan depth and may help when dealing with chapters divided into sections.
                Setting this value too high might make the extension detect all links on a webpage.
                Recommended: 1–3.
            """.trimIndent()
            setDefaultValue("3")
            setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_NUMBER
            }
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = "INDEX_EXCLUDE_SELECTOR"
            title = "Index: CSS selector to exclude"
            dialogTitle = "Enter CSS selector"
            setDefaultValue(EXCLUDE_SELECTOR_DEFAULTS)
        }.also(screen::addPreference)
    }

    //
    fun findTitle(document: Document): String =
        document.selectFirst("[itemprop=video] meta[itemprop=name]")?.attr("content")
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")
            ?: document.selectFirst("meta[name=title]")?.attr("content")
            ?: document.title()
    fun findAuthor(document: Document): String? = document.selectFirst("meta[name=author]")?.attr("content")
    fun findDescription(document: Document): String? =
        document.selectFirst("[itemprop=video] meta[itemprop=description]")?.attr("content")
            ?: document.selectFirst("meta[property=og:description]")?.attr("content")
            ?: document.selectFirst("meta[name=description]")?.attr("content")
    fun findCover(document: Document) =
        document.selectFirst("video")?.attr("poster")
            ?: document.selectFirst("[itemprop=video] meta[itemprop=thumbnailUrl]")?.attr("content")
            ?: document.selectFirst("meta[property=og:image]")?.attr("content")
            ?: document.selectFirst("meta[name=image]")?.attr("content")
            ?: document.selectFirst("img")?.attr("src")

    fun findVideos(document: Document) = document.select("video source").map { it.attr("src") }

    override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException("Not Used")
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException("Not Used")
    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException("Not Used")
    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException("Not Used")
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException("Not Used")
    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException("Not Used")
    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException("Not Used")
}
