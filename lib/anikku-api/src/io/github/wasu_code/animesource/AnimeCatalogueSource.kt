package io.github.wasu_code.animesource

import AnikkuOnly
import eu.kanade.tachiyomi.animesource.model.SAnime

interface AnikkuSource {
    /**
     * Whether parsing related animes in anime page or extension provide custom related animes request.
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val supportsRelatedAnimes: Boolean get() = true

    /**
     * Extensions doesn't want to use App's [getRelatedAnimeListBySearch].
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val disableRelatedAnimesBySearch: Boolean get() = true

    /**
     * Disable showing any related animes.
     * @default false
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val disableRelatedAnimes: Boolean get() = false

    /**
     * Fetch related animes for a anime from source/site.
     *
     * @since anikku/extensions-lib 15
     * @param anime the current anime to get related animes.
     * @return the related animes for the current anime.
     * @throws UnsupportedOperationException if a source doesn't support related animes.
     */
    @AnikkuOnly
    suspend fun fetchRelatedAnimeList(anime: SAnime): List<SAnime> = throw UnsupportedOperationException("Unsupported!")
}