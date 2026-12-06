package io.github.wasu_code.animesource.online

import AnikkuOnly
import io.github.wasu_code.animesource.AnikkuCatalogueSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import okhttp3.Request
import okhttp3.Response

interface AnikkuHttpSource : AnikkuCatalogueSource {
    /**
     * Whether parsing related animes in anime page or extension provide custom related animes request.
     *
     * @default true
     * @since anikku/extensions-lib 15
     */
    @AnikkuOnly
    override val supportsRelatedAnimes: Boolean get() = true

    /**
     * Fetch related animes for a anime from source/site.
     * Normally it's not needed to override this method.
     *
     * @since anikku/extensions-lib 15
     * @param anime the current anime to get related animes.
     * @return the related animes for the current anime.
     * @throws UnsupportedOperationException if a source doesn't support related animes.
     */
    @AnikkuOnly
    override suspend fun fetchRelatedAnimeList(anime: SAnime): List<SAnime> = throw Exception("Stub!")

    /**
     * Returns the request for get related anime list. Override only if it's needed to override
     * the url, send different headers or request method like POST.
     * Normally it's not needed to override this method.
     *
     * @since anikku/extensions-lib 15
     * @param anime the anime to look for related animes.
     */
    @AnikkuOnly
    open fun relatedAnimeListRequest(anime: SAnime): Request {
        throw Exception("Stub!")
    }

    /**
     * Parses the response from the site and returns a list of related animes.
     *
     * @since anikku/extensions-lib 15
     * @param response the response from the site.
     */
    @AnikkuOnly
    open fun relatedAnimeListParse(response: Response): List<SAnime> = throw Exception("Stub!")
}