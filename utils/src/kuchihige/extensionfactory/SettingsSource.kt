package kuchihige.extensionfactory

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video

/**
 * A source that only exists to host a settings screen. Subclasses provide [id], [name]
 * (prefix it with `!` to pin it to the top of the list) and [setupPreferenceScreen].
 */
abstract class SettingsSource :
    AnimeSource,
    ConfigurableAnimeSource {
    val lang: String = "all"

    // display name
    override fun toString(): String = "Settings"

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = throw UnsupportedOperationException("Not used")
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = throw UnsupportedOperationException("Not used")
    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = throw UnsupportedOperationException("Not used")
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = throw UnsupportedOperationException("Not used")
    override suspend fun getVideoList(hoster: Hoster): List<Video> = throw UnsupportedOperationException("Not used")
}
