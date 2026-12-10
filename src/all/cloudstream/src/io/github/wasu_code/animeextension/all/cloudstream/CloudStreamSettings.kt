package io.github.wasu_code.animeextension.all.cloudstream

import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import androidx.preference.Preference
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.TvType
import kuchihige.extensionfactory.ExtensionListAdapter
import kuchihige.extensionfactory.ExtensionListFilters
import kuchihige.extensionfactory.ExtensionState
import kuchihige.extensionfactory.FactorySettingsScreen
import kuchihige.extensionfactory.FactorySettingsSource
import kuchihige.extensionfactory.FilterKey
import kuchihige.extensionfactory.LoadedRepo
import kuchihige.extensionfactory.parseRepos
import kuchihige.extensionfactory.runExtensionAction
import kuchihige.extensionfactory.setExtensionState
import kuchihige.extensionfactory.setManageDialog
import kuchihige.extensionfactory.tryParseRepoName
import kuchihige.utils.launchIO
import kuchihige.utils.runOnMain
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object PluginCache {
    private val PLUGIN_MAP = mutableMapOf<String, List<SitePlugin>>()

    fun get(repoUrl: String): List<SitePlugin>? = PLUGIN_MAP[repoUrl]
    fun put(repoUrl: String, plugins: List<SitePlugin>) {
        PLUGIN_MAP[repoUrl] = plugins
    }
}

class CloudStreamSettings : FactorySettingsSource<PluginState>() {
    override val id: Long = ID

    // `!` character to pin it to the top of the list
    override val name: String = "! CloudStream Settings"

    private val hostContext by lazy { Injekt.get<Application>() }
    private val repoMutexMap = mutableMapOf<String, Mutex>()

    override val adapter: ExtensionListAdapter<PluginState> = object : ExtensionListAdapter<PluginState> {
        override suspend fun load(repoUrl: String): LoadedRepo<PluginState> {
            val remotePlugins = getPluginsForRepo(repoUrl)
            val installedPlugins = PluginManager.getInstalledPlugins()
            val installedByUrl = installedPlugins.associateBy { it.url }
            val remoteUrls = remotePlugins.mapTo(mutableSetOf()) { it.url }

            val pluginStates = remotePlugins.map { remote ->
                val installed = installedByUrl[remote.url]
                PluginState(
                    plugin = installed ?: remote,
                    installed = installed != null,
                    updateAvailable = installed != null && installed.version < remote.version,
                )
            }

            val orphanedStates = installedPlugins
                .filter { it.repositoryUrl == repoUrl && it.url !in remoteUrls }
                .map {
                    PluginState(
                        plugin = it,
                        installed = true,
                        orphaned = true,
                    )
                }

            return LoadedRepo(pluginStates + orphanedStates)
        }

        override fun nameOf(ext: PluginState) = ext.plugin.name
        override fun langOf(ext: PluginState) = ext.plugin.language.orEmpty().ifBlank { "all" }
        override fun hasUpdate(ext: PluginState) = ext.updateAvailable == true
        override fun isInstalled(ext: PluginState) = ext.installed

        override fun accepts(ext: PluginState, filters: ExtensionListFilters): Boolean {
            val plugin = ext.plugin
            return (!filters[InstalledOnly] || ext.installed) &&
                (plugin.tvTypes.isNullOrEmpty() || plugin.tvTypes.any { it in filters[TvTypes] }) &&
                (plugin.status.toString() in filters[Statuses])
        }

        override fun createPreference(
            context: Context,
            ext: PluginState,
            repoUrl: String,
            filters: ExtensionListFilters,
        ): Preference = createPluginPreference(context, ext, repoUrl)
    }

    override fun buildScreen(ui: FactorySettingsScreen) {
        migratePreferences()

        val hasMethod = try {
            Class.forName("com.google.gson.stream.JsonReader")
                .methods
                .any { it.name == "setStrictness" }
        } catch (_: ClassNotFoundException) {
            false
        }
        val hostAppName = hostContext.applicationInfo.loadLabel(hostContext.packageManager)
        if (!hasMethod) {
            ui.addInfo(
                summary = """
                    Your host app ($hostAppName) uses an outdated version of the GSON library (older than v2.11.0).
                    Some extensions may not work properly (and throw NoSuchMethodError for setStrictness).
                """.trimIndent(),
                iconRes = android.R.drawable.ic_dialog_alert,
            )
        }

        val reposPref = ui.addReposField(
            summary = "Add URLs of repositories providing CloudStream plugins",
            dialogMessage = "One URL per line. Repository URL usually ends with /repo.json",
        )

        ui.addInfo(
            summary = "Add all well-known plugin repositories",
            iconRes = android.R.drawable.ic_menu_add,
            onClick = {
                launchIO {
                    val userRepos = parseRepos(reposPref.text.orEmpty())
                    val allRepos = (userRepos + RepositoryManager.getWellKnownRepos()).toSet()
                    val joined = allRepos.joinToString("\n")

                    runOnMain {
                        reposPref.text = joined
                        reposPref.callChangeListener(joined)
                        Toast.makeText(
                            it,
                            "Don't forget to select newly added repos in filters!",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            },
        )

        ui.addFilterCategory("Limit the amount of plugins on the list")
        ui.addEnabledRepos("Enable/disable repositories to display plugins from")
        ui.addLanguageFilter()

        val tvTypes = TvType.values().map { it.name }
        ui.addMultiSelectFilter(
            key = TvTypes,
            prefKey = "FILTER_TVTYPE",
            title = "Filter by type",
            summary = "Only show plugins with selected types",
            options = tvTypes.map { it to it },
            default = tvTypes.toSet(),
        )

        val statuses = arrayOf("Down", "Ok", "Slow", "Beta")
        ui.addMultiSelectFilter(
            key = Statuses,
            prefKey = "FILTER_STATUS",
            title = "Filter by status",
            summary = "Only show plugins with selected statuses",
            options = statuses.mapIndexed { index, label -> index.toString() to label },
            default = statuses.indices.map(Int::toString).toSet(),
        )

        ui.addCheckBoxFilter(
            key = InstalledOnly,
            prefKey = "FILTER_INSTALLED_ONLY",
            title = "Only installed",
            summary = "Only show installed plugins",
        )

        ui.addSearch()

        lateinit var purgePref: Preference
        purgePref = ui.addInfo(
            summary = "${PluginManager.getPluginCount()} plugin(s) installed, ${APIHolder.allProviders.size} provider(s) loaded",
            iconRes = android.R.drawable.ic_menu_delete,
            onClick = { context ->
                AlertDialog.Builder(context)
                    .setTitle("Purge plugins?")
                    .setMessage("This will remove all installed CloudStream plugins")
                    .setIcon(android.R.drawable.ic_dialog_alert)
                    .setPositiveButton("Purge") { _, _ ->
                        launchIO {
                            val success = PluginManager.deleteAllPluginFiles()
                            runOnMain {
                                Toast.makeText(
                                    context,
                                    "All plugin files deleted? $success",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                purgePref.summary =
                                    "${PluginManager.getPluginCount()} plugin(s) installed, ${APIHolder.allProviders.size} provider(s) loaded"
                                ui.refresh()
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
        )
    }

    private fun createPluginPreference(
        context: Context,
        pluginState: PluginState,
        repoUrl: String,
    ): Preference {
        val plugin = pluginState.plugin
        val sourceRepo = repoUrl.ifBlank { plugin.repositoryUrl.orEmpty() }
        return Preference(context).apply {
            title = "${plugin.name} (${plugin.language?.uppercase() ?: "ALL"})"
            summary = """
                ${plugin.description}
                ${plugin.tvTypes?.joinToString(" // ")}
                from: ${tryParseRepoName(sourceRepo)}
                version: ${plugin.version}
                status: ${arrayOf("Down", "Ok", "Slow", "Beta")[plugin.status]}
            """.trimIndent()

            setExtensionState(
                when {
                    pluginState.orphaned == true -> ExtensionState.Orphaned
                    pluginState.updateAvailable == true -> ExtensionState.UpdatePending
                    pluginState.installed -> ExtensionState.Installed
                    else -> ExtensionState.Available
                },
            )
            isEnabled = pluginState.installed || plugin.status > 0

            setManageDialog(
                onInstall = {
                    runExtensionAction(
                        action = {
                            val file = PluginManager.downloadPluginToFile(plugin)
                            file != null && PluginLoader.loadPlugin(hostContext, file)
                        },
                        successState = ExtensionState.Installed,
                        onSuccess = ::reloadPlugins,
                    )
                },
                onUninstall = {
                    runExtensionAction(
                        action = { PluginManager.deletePluginFile(plugin.url) },
                        successState = ExtensionState.Removed,
                        onSuccess = ::reloadPlugins,
                    )
                },
            )
        }
    }

    private suspend fun getPluginsForRepo(repoUrl: String): List<SitePlugin> {
        PluginCache.get(repoUrl)?.let { return it }

        val mutex = repoMutexMap.getOrPut(repoUrl) { Mutex() }
        return mutex.withLock {
            PluginCache.get(repoUrl)?.let { return it }
            RepositoryManager.getRepoPlugins(repoUrl).also { PluginCache.put(repoUrl, it) }
        }
    }

    private fun migratePreferences() {
        val preferences = hostContext.getSharedPreferences("source_$id", 0x0000)
        val edits = preferences.edit()

        if (!preferences.contains("ENABLED_REPOS")) {
            preferences.getStringSet("FILTER_REPO", null)?.let {
                edits.putStringSet("ENABLED_REPOS", it)
            }
        }
        if (!preferences.contains("LANG_FILTER")) {
            preferences.getStringSet("FILTER_LANGUAGE", null)?.let {
                edits.putStringSet("LANG_FILTER", it)
            }
        }

        edits.apply()
    }

    /**
     * Reload plugins from disk so they appear in the host app.
     */
    fun reloadPlugins() {
        val applicationId = hostContext.packageName // theoretically should be BuildConfig.APPLICATION_ID of host app
        val extensionPackageName = this::class.java.`package`?.name
        Intent("$applicationId.ACTION_EXTENSION_REPLACED").apply {
            data = "package:$extensionPackageName".toUri()
            `package` = hostContext.packageName
            hostContext.sendBroadcast(this)
        }
    }

    companion object {
        const val ID = 133745L

        private val TvTypes = FilterKey<Set<String>>(emptySet())
        private val Statuses = FilterKey<Set<String>>(emptySet())
        private val InstalledOnly = FilterKey(false)
    }
}
