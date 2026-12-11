package io.github.wasu_code.animeextension.all.cloudstream

import android.app.Application
import android.util.Log
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Suppress("unused")
class CloudStreamFactory : AnimeSourceFactory {
    private val context = Injekt.get<Application>()

    override fun createSources(): List<AnimeSource> {
        val apis = PluginLoader.loadAllPlugins(context)
        Log.d("CloudStream", "Loaded ${apis.size} sources")
        /**
         * Filters out duplicate APIs (identified by name and language) to prevent
         * crashes when opening settings, where multiple APIs with the same ID
         * may otherwise cause conflicts.
         */
        val distinctExtensions = apis.distinctBy { it.name + it.lang }
        if (apis.size != distinctExtensions.size) {
            Log.w(
                "CloudStream",
                "Found duplicate APIs: ${apis.size - distinctExtensions.size} duplicates filtered out"
            )
        }
        return (
            distinctExtensions.map { api ->
                ConfigurableMainApiAdapter(api)
            } + CloudStreamSettings()
            ) as List<AnimeSource>
    }
}
