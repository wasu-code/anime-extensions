package io.github.wasu_code.animesource

import AnikkuOnly
import eu.kanade.tachiyomi.animesource.model.SAnime

interface AnikkuSource {
    /**
     * Get all the available related anime entries for an anime.
     *
     * @since anikku/extensions-lib 15
     * @param anime the current anime to get related anime entries.
     * @return a list of <keyword, related anime entries>
     */
    @AnikkuOnly
    suspend fun getRelatedAnimeList(
        anime: SAnime,
        exceptionHandler: (Throwable) -> Unit,
        pushResults: suspend (relatedAnime: Pair<String, List<SAnime>>, completed: Boolean) -> Unit,
    )
}