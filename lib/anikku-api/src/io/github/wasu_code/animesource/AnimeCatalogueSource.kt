package io.github.wasu_code.animesource

import AnikkuOnly
import eu.kanade.tachiyomi.animesource.model.SAnime

interface AnikkuCatalogueSource : AnikkuSource {
    /**
     * Whether parsing related animes in anime page or extension provide custom related animes request.
     * @default false
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val supportsRelatedAnimes: Boolean get() = false

    /**
     * Extensions doesn't want to use App's [getRelatedAnimeListBySearch].
     * @default false
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val disableRelatedAnimesBySearch: Boolean get() = false

    /**
     * Disable showing any related animes.
     * @default false
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    val disableRelatedAnimes: Boolean get() = false

    /**
     * Get all the available related animes for a anime.
     * Normally it's not needed to override this method.
     *
     * @since anikku/extensions-lib 15
     * @param anime the current anime to get related animes.
     * @return a list of <keyword, related animes>
     * @throws UnsupportedOperationException if a source doesn't support related animes.
     */
    @AnikkuOnly
    override suspend fun getRelatedAnimeList(
        anime: SAnime,
        exceptionHandler: (Throwable) -> Unit,
        pushResults: suspend (relatedAnime: Pair<String, List<SAnime>>, completed: Boolean) -> Unit,
    ) {
        throw Exception("Stub!")
    }

    /**
     * Get related animes provided by extension
     *
     * @return a list of <keyword, related animes>
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    suspend fun getRelatedAnimeListByExtension(
        anime: SAnime,
        pushResults: suspend (relatedAnime: Pair<String, List<SAnime>>, completed: Boolean) -> Unit,
    ) {
        throw Exception("Stub!")
    }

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

    /**
     * Slit & strip anime's title into separate searchable keywords.
     * Used for searching related animes.
     *
     * @since anikku/extensions-lib 15
     * @return List of keywords.
     */
    @AnikkuOnly
    fun String.stripKeywordForRelatedAnimes(): List<String> {
        throw Exception("Stub!")
    }

    /**
     * Get related animes by searching for each keywords from anime's title.
     *
     * @return a list of <keyword, related animes>
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    suspend fun getRelatedAnimeListBySearch(
        anime: SAnime,
        pushResults: suspend (relatedAnime: Pair<String, List<SAnime>>, completed: Boolean) -> Unit,
    ) {
        throw Exception("Stub!")
    }
}