package io.github.wasu_code.animeextension.all.newpipe

import AnikkuOnly
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import io.github.wasu_code.animeextension.BuildConfig
import io.github.wasu_code.animesource.AnikkuSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.StreamingService.LinkType.CHANNEL
import org.schabi.newpipe.extractor.StreamingService.LinkType.PLAYLIST
import org.schabi.newpipe.extractor.StreamingService.LinkType.STREAM
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.net.URL

const val SUBTITLES_CACHE_DIR = "npsubs"

class NewPipeSource(val service: StreamingService) : AnimeHttpSource(), AnikkuSource, ConfigurableAnimeSource {

    override val name: String = service.serviceInfo.name
    override val baseUrl: String = service.baseUrl
    override val lang = "all"
    override val supportsLatest = true

    private val preferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0x0000)
    }
    private val commonPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_newpipe", 0x0000)
    }
    private val hostContext by lazy { Injekt.get<Application>() }

    init {
        NewPipeInit.init(network.client)
        val subsDir = File(hostContext.cacheDir, SUBTITLES_CACHE_DIR)
        subsDir.deleteRecursively()
    }

    /** Holds pagination results */
    data class PageResult(
        val items: List<InfoItem>,
        val nextPage: Page?,
        val hasNextPage: Boolean,
        val originalUrl: String?,
    )

    // variables storing pagination state for kiosks and search requests.
    var nextPage: Page? = null
    var originalUrl: String? = null

    fun getKiosk(kiosk: String, page: Int): AnimesPage {
        val result = if (page > 1) {
            val info = KioskInfo.getMoreItems(service, originalUrl, nextPage)
            PageResult(
                info.items,
                info.nextPage,
                info.hasNextPage(),
                originalUrl = originalUrl,
            )
        } else {
            val kioskExtractor = service.kioskList.getExtractorById(kiosk, null)
            kioskExtractor.fetchPage()
            val info = KioskInfo.getInfo(kioskExtractor)
            PageResult(
                info.relatedItems,
                info.nextPage,
                info.hasNextPage(),
                originalUrl = info.originalUrl,
            )
        }

        if (result.hasNextPage) {
            nextPage = result.nextPage
            originalUrl = result.originalUrl
        }

        val listing = result.items.map { it.toSAnime() }

        return AnimesPage(listing, result.hasNextPage)
    }

    override suspend fun getPopularAnime(page: Int): AnimesPage {
        val primaryKiosk = preferences.getString("PRIMARY_KIOSK", null) ?: service.kioskList.defaultKioskId
        return getKiosk(primaryKiosk, page)
    }

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        val secondaryKiosk = preferences.getString("SECONDARY_KIOSK", null) ?: service.kioskList.defaultKioskId
        return getKiosk(secondaryKiosk, page)
    }

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage {
        // Handle URL provided as query
        if (query.startsWith("http")) {
            val serviceFromQuery = NewPipe.getServiceByUrl(query)
            if (serviceFromQuery == service) {
                val url = query.trimEnd('?', '&') // ensure same url as from listings
                val info = getSingleEntryInfo(service, url)
                return AnimesPage(
                    listOf(
                        SAnime.create().apply {
                            title = info.name
                            thumbnail_url = info.thumbnails.last().url
                            setUrlWithoutDomain(url)
                        },
                    ),
                    false,
                )
            } else {
                throw UnsupportedOperationException("Unsupported URL")
            }
        }

        // Perform search
        val contentFilterState: Int = filters.findInstance<ContentFilter>()?.state ?: 0
        val sortFilterState: Int = filters.findInstance<SortFilter>()?.state ?: 0

        val contentFilter =
            service.searchQHFactory.availableContentFilter.takeIf { it.isNotEmpty() }
                ?.get(contentFilterState).let { listOf(it) }
        val sortFilter = service.searchQHFactory.availableSortFilter.takeIf { it.isNotEmpty() }?.get(sortFilterState)

        val searchQueryHandler = service.searchQHFactory.fromQuery(query, contentFilter, sortFilter)

        val result = if (page > 1) {
            val info = SearchInfo.getMoreItems(service, searchQueryHandler, nextPage)
            PageResult(
                info.items,
                info.nextPage,
                info.hasNextPage(),
                originalUrl = originalUrl,
            )
        } else {
            val info = SearchInfo.getInfo(service, searchQueryHandler)
            PageResult(
                info.relatedItems,
                info.nextPage,
                info.hasNextPage(),
                originalUrl = info.originalUrl,
            )
        }

        if (result.hasNextPage) {
            nextPage = result.nextPage
            originalUrl = result.originalUrl
        }

        val listing = result.items.map { it.toSAnime() }

        return AnimesPage(listing, result.hasNextPage)
    }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        val url = baseUrl + anime.url

        return when (service.getLinkTypeByUrl(url)) {
            STREAM -> {
                val info = StreamInfo.getInfo(url)
                info.toSAnime()
            }
            PLAYLIST -> {
                val info = PlaylistInfo.getInfo(url)
                info.toSAnime()
            }
            CHANNEL -> {
                val info = ChannelInfo.getInfo(url)
                info.toSAnime()
            }
            else -> throw UnsupportedOperationException("Unsupported LinkType")
        }
    }

    @OptIn(AnikkuOnly::class)
    override suspend fun fetchRelatedAnimeList(anime: SAnime): List<SAnime> {
        val url = baseUrl + anime.url

        if (service.getLinkTypeByUrl(url) == STREAM) {
            val info = StreamInfo.getInfo(url)
            return info.relatedItems.map { it.toSAnime() }
        } else throw UnsupportedOperationException("Unsupported LinkType")
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val url = baseUrl + anime.url

        return when (service.getLinkTypeByUrl(url)) {
            STREAM -> {
                val info = StreamInfo.getInfo(url)
                listOf(
                    SEpisode.create().apply {
                        name = info.name
                        episode_number = 1f
                        date_upload = parseDate(info.uploadDate?.offsetDateTime().toString())
                        setUrlWithoutDomain(url)
                    },
                )
            }
            PLAYLIST -> {
                val playlist = PlaylistInfo.getInfo(url)
                val items = playlist.relatedItems.toMutableList()

                var nextPage: Page? = playlist.nextPage
                while (nextPage != null) {
                    val info = PlaylistInfo.getMoreItems(service, url, nextPage)
                    items.addAll(info.items)
                    nextPage = info.nextPage
                }

                items.mapIndexed { index, stream ->
                    SEpisode.create().apply {
                        name = stream.name
                        episode_number = (index + 1).toFloat()
                        scanlator = stream.uploaderName
                        date_upload = parseDate(stream.uploadDate?.offsetDateTime().toString())
                        setUrlWithoutDomain(stream.url)
                    }
                }.reversed()
            }
            CHANNEL -> {
                val channelInfo = ChannelInfo.getInfo(url)
                val tabs = channelInfo.tabs
                // for channels show only playlists (eventually videos if no playlists available)
                val preferredTab = tabs.find { it.url.contains(ChannelTabs.PLAYLISTS) }
                    ?: tabs.find { it.url.contains(ChannelTabs.VIDEOS) }

                preferredTab ?: return emptyList()

                val tabInfo = ChannelTabInfo.getInfo(
                    service,
                    preferredTab,
                )
                val items = tabInfo.relatedItems.toMutableList()

                var nextPage: Page? = tabInfo.nextPage
                while (nextPage != null) {
                    val info = ChannelTabInfo.getMoreItems(service, preferredTab, nextPage)
                    items.addAll(info.items)
                    nextPage = info.nextPage
                }

                items.mapIndexed { index, item ->
                    SEpisode.create().apply {
                        name = "${item.infoType.getIcon()} | ${item.name}"
                        episode_number = (items.size - index).toFloat()
                        setUrlWithoutDomain(item.url)
                    }
                }
            }
            else -> throw UnsupportedOperationException("Unsupported episode type")
        }
    }

    fun handlePlaylistInVideoList(episode: SEpisode): Boolean {
        val url = baseUrl + episode.url
        val isPlaylist = service.getLinkTypeByUrl(url) == PLAYLIST
        if (isPlaylist) {
            val searchIntent = Intent().apply {
                action = "eu.kanade.tachiyomi.ANIMESEARCH"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra("query", urlWithSafeEnding(url.toUri()))
                putExtra("filter", NewPipeSource::class.java.`package`?.name)
            }
            hostContext.startActivity(searchIntent)
            return true
        } else {
            return false
        }
    }

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        return getVideoList(episode).toHosterList()
    }

    private suspend fun getVideoList(episode: SEpisode): List<Video> {
        // If SEpisode is a playlist, trigger search with intent instead of parsing
        if (handlePlaylistInVideoList(episode)) throw Exception("Searching for playlist")

        val url = baseUrl + episode.url
        val info = StreamInfo.getInfo(url)

        val timestamps: List<TimeStamp> = info.streamSegments.mapIndexed { index, segment ->
            TimeStamp(
                start = segment.startTimeSeconds.toDouble(),
                end = info.streamSegments.getOrNull(index + 1)
                    ?.startTimeSeconds?.toDouble()
                    ?: info.duration.toDouble(),
                name = segment.title,
            )
        }

        // Subtitles are provided in TTML format (for yt). Host app doesn't support ttml
        // val subtitleTracks = info.subtitles.map {Track(it.content, it.locale.language + it.format) }

        val allowSubsConversion = preferences.getBoolean("CONVERT_SUBTITLES", true)
        val allowedLanguages = preferences.getStringSet("LANGUAGES", setOf())!!

        val subsDir = File(hostContext.cacheDir, SUBTITLES_CACHE_DIR)
        if (!subsDir.exists()) { subsDir.mkdirs() }

        val subtitleTracks = info.subtitles
            .filter { stream ->
                val language = stream.locale.language
                language.isNullOrBlank() || // can't determine language
                    allowedLanguages.contains(language) // selected by user
            }
            .mapNotNull {
                if (it.format == MediaFormat.TTML) {
                    if (!allowSubsConversion) return@mapNotNull null

                    val ttml = URL(it.content).readText()
                    val srt = SubtitleConverter().convertTtmlToSrt(ttml)
                    val tempFile = File(subsDir, "${it.content.md5()}.srt")
                    tempFile.writeText(srt)
                    val fileUri = "file://${tempFile.absolutePath}"

                    Track(
                        fileUri,
                        listOfNotNull(
                            it.locale.language,
                            it.format.let { "($it->srt)" },
                            "(auto-generated)".takeIf { _ -> it.isAutoGenerated }.orEmpty(),
                        ).joinToString(" "),
                    )
                } else {
                    Track(
                        it.content,
                        listOfNotNull(
                            it.locale.language,
                            it.format.let { "($it)" },
                            "(auto-generated)".takeIf { _ -> it.isAutoGenerated }.orEmpty(),
                        ).joinToString(" "),
                    )
                }
            }

//        val audioTracks = info.audioStreams.sortedByDescending { it.audioTrackType == AudioTrackType.ORIGINAL }
//            .map { Track(it.content, "${it.audioTrackName} ${it.audioTrackType} ${it.format} ${it.bitrate}") }

        val audioTracks = info.audioStreams
            // Allow only original language, languages selected in settings and tracks with no language specified
            .filter { stream ->
                val language = stream.audioLocale?.language
                language.isNullOrBlank() || // can't determine language
                    allowedLanguages.contains(language) || // selected by user
                    stream.audioTrackType == AudioTrackType.ORIGINAL // language of the original
            }
            .groupBy { it.audioLocale?.language ?: "und" } // group by language code
            .map { (_, group) ->
                // Pick the "best" from each group. Example: prefer ORIGINAL, then highest bitrate
                group.maxByOrNull { stream ->
                    val score = if (stream.audioTrackType == AudioTrackType.ORIGINAL) 1_000_000 else 0
                    score + stream.bitrate
                }!!
            }
            .sortedByDescending { it.audioTrackType == AudioTrackType.ORIGINAL } // put Original first
            .map { stream ->
                Track(
                    stream.content,
                    listOfNotNull(
                        stream.audioTrackName ?: "untitled",
                        stream.audioTrackType,
                        stream.audioLocale?.language?.let { "($it)" },
                    ).joinToString(" "),
                )
            }

        fun VideoStream.toVideo(isMuted: Boolean = false): Video {
            val suffix = if (isMuted) " 🔇" else ""
            return Video(
                videoTitle = "$quality ($resolution) $format$suffix",
                videoUrl = content,
                subtitleTracks = subtitleTracks,
                audioTracks = audioTracks,
                timestamps = timestamps
            )
        }

        val mutedVideos = info.videoOnlyStreams.map { it.toVideo(isMuted = true) }
        val standardVideos = info.videoStreams.map { it.toVideo() }

        return mutedVideos + standardVideos
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(
        mutableListOf<AnimeFilter<*>>().apply {
            service.searchQHFactory.availableContentFilter
                .takeIf { it.isNotEmpty() }
                ?.let { add(ContentFilter(it)) }
            service.searchQHFactory.availableSortFilter
                .takeIf { it.isNotEmpty() }
                ?.let { add(SortFilter(it)) }
        },
    )

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val ks = service.kioskList

        if (ks.availableKiosks.isNotEmpty()) {
            ListPreference(screen.context).apply {
                key = "PRIMARY_KIOSK"
                title = "Popular feed"
                entries = ks.availableKiosks.toTypedArray()
                entryValues = ks.availableKiosks.toTypedArray()
                setDefaultValue(ks.defaultKioskId)
                summary = "%s"
            }.also(screen::addPreference)

            ListPreference(screen.context).apply {
                key = "SECONDARY_KIOSK"
                title = "Latest feed"
                entries = ks.availableKiosks.toTypedArray()
                entryValues = ks.availableKiosks.toTypedArray()
                setDefaultValue(ks.defaultKioskId)
                summary = "%s"
            }.also(screen::addPreference)
        }

        val cat1 = PreferenceCategory(screen.context)
            .apply {
                title = "Subtitles & Audio tracks"
            }
            .also(screen::addPreference)

        Preference::class.java
            .getConstructor(Context::class.java)
            .newInstance(screen.context)
            .apply {
                title = "Clear subtitles cache"
                val subsDir = File(hostContext.cacheDir, SUBTITLES_CACHE_DIR)
                summary = (subsDir.listFiles()?.size ?: 0).toString() + " cached files"
                setOnPreferenceClickListener { _ ->
                    subsDir.deleteRecursively()
                    summary = (subsDir.listFiles()?.size ?: 0).toString() + " cached files"
                    true
                }
            }.also(cat1::addPreference)

        SwitchPreferenceCompat(screen.context).apply {
            key = "CONVERT_SUBTITLES"
            title = "Allow subtitles format conversion"
            summary = "May slow down video loading. If disabled unsupported subtitles format will be omitted."
            setDefaultValue(true)
        }.also(cat1::addPreference)

        val commonLanguageCodes = listOf(
            "en", "de", "fr", "es", "it", "pt", "ru", "ja", "ko", "zh-CN", "zh-TW", "pl", "nl", "sv",
        )
        MultiSelectListPreference(screen.context).apply {
            key = "LANGUAGES"
            title = "Audio & Subtitles languages"
            summary = """
                Only load subtitles and audio for these languages.
                Will speed up loading.
                Original language and undetermined languages will be always included.
            """.trimIndent()
            entries = commonLanguageCodes.toTypedArray()
            entryValues = commonLanguageCodes.toTypedArray()
            setDefaultValue(commonLanguageCodes.toSet())
        }.also(cat1::addPreference)

        val cat2 = PreferenceCategory(screen.context)
            .apply {
                title = "Common settings"
                summary = "Applied to all sources"
            }
            .also(screen::addPreference)

        val switchValue = commonPreferences.getBoolean("HANDLE_SHARE", true)
        preferences.edit().putBoolean("HANDLE_SHARE", switchValue).apply()
        SwitchPreferenceCompat(screen.context).apply {
            key = "HANDLE_SHARE"
            title = "Allow opening from 'Share with...' dialog"
            summary = "Applies to all sources in this extension"
            setDefaultValue(true)
            setOnPreferenceChangeListener { _, newValue ->
                val intent = Intent().apply {
                    val handlerClass = ShareHandlerToggleActivity::class.java
                    setClassName(handlerClass.`package`!!.name, handlerClass.name)
                    putExtra("extra_enable", newValue as Boolean)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                hostContext.startActivity(intent)

                commonPreferences.edit().putBoolean("HANDLE_SHARE", newValue as Boolean).apply()
                true
            }
        }.also(cat2::addPreference)

        val preference = Preference::class.java
            .getConstructor(Context::class.java)
            .newInstance(screen.context)
            .apply {
                summary = "Loading version info..."
                setEnabled(false)
            }
            .also(screen::addPreference)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                val (latest, latestOk) = fetchJitpackInfo()

                preference.summary = """
                    NewPipeExtractor
                    In use: ${BuildConfig.LIB_VERSION}
                    Latest: $latest
                    Latest OK: $latestOk
                """.trimIndent()
            } catch (e: Exception) {
                preference.summary = "Loading failed: ${e.message}"
            }
        }
    }

    data class JitpackInfo(
        val version: String,
        val latestOk: String,
    )

    suspend fun fetchJitpackInfo(): JitpackInfo =
        withContext(Dispatchers.IO) {
            val url = "https://jitpack.io/api/builds/com.github.teamnewpipe/NewPipeExtractor/latest"
            val json = URL(url).readText()
            val obj = JSONObject(json)

            JitpackInfo(
                version = obj.optString("version", "unknown"),
                latestOk = obj.optString("latestOk", "unknown"),
            )
        }

    // Helper functions
    fun InfoItem.toSAnime(): SAnime = this.toSAnimeRaw().also { it.setUrlWithoutDomain(this.url) }
    fun StreamInfo.toSAnime(): SAnime = this.toSAnimeRaw().also { it.setUrlWithoutDomain(this.url) }
    fun PlaylistInfo.toSAnime(): SAnime = this.toSAnimeRaw().also { it.setUrlWithoutDomain(this.url) }
    fun ChannelInfo.toSAnime(): SAnime = this.toSAnimeRaw().also { it.setUrlWithoutDomain(this.url) }

    // Unused
    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException("Not Used")
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException("Not Used")
    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
    override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException("Not Used")
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException("Not Used")
    override fun seasonListParse(response: Response): List<SAnime>  = throw UnsupportedOperationException("Not Used")
    override fun hosterListParse(response: Response): List<Hoster>  = throw UnsupportedOperationException("Not Used")
    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException("Not Used")
    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Not Used")
}
