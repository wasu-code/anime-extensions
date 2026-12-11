package io.github.wasu_code.animeextension.all.cloudstream

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.core.net.toUri
import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.TvType
import kuchihige.utils.launchIO
import kuchihige.utils.runOnMain
import kuchihige.extensionfactory.ExtensionListAdapter
import kuchihige.extensionfactory.ExtensionListFilters
import kuchihige.extensionfactory.FactorySettingsScreen
import kuchihige.extensionfactory.FactorySettingsSource
import kuchihige.extensionfactory.ExtensionState
import kuchihige.extensionfactory.FilterKey
import kuchihige.extensionfactory.LoadedRepo
import kuchihige.extensionfactory.ORPHANED_REPO_URL
import kuchihige.extensionfactory.runExtensionAction
import kuchihige.extensionfactory.setExtensionState
import kuchihige.extensionfactory.setManageDialog
import kuchihige.extensionfactory.tryParseRepoName
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object PluginCache {
    private val PLUGIN_MAP = mutableMapOf<String, List<SitePlugin>>()

    fun get(repoUrl: String): List<SitePlugin>? = PLUGIN_MAP[repoUrl]
    fun put(repoUrl: String, plugins: List<SitePlugin>) { PLUGIN_MAP[repoUrl] = plugins }
}

/** CloudStream-only filters, on top of the shared ones (repos, languages). */
private object CloudStreamFilters {
    val TvTypes = FilterKey<Set<String>>(emptySet())
    val Statuses = FilterKey<Set<String>>(emptySet())
    val InstalledOnly = FilterKey(false)
}

/** Plugin status codes as reported by repos: index = code. */
private val STATUS_LABELS = arrayOf("Down", "Ok", "Slow", "Beta")

class CloudStreamSettings : FactorySettingsSource<PluginState>() {
    override val id: Long = 133745

    // `!` character to pin it to the top of the list
    override val name: String = "! CloudStream Settings"

    private val hostContext = Injekt.get<Application>()
    private val preferences: SharedPreferences by lazy {
        hostContext.getSharedPreferences("source_$id", 0x0000)
    }

    private lateinit var ui: FactorySettingsScreen

    override val adapter: ExtensionListAdapter<PluginState> = object : ExtensionListAdapter<PluginState> {
        /** Installed plugins as of the last repo load, so [orphaned] doesn't need to hit the disk. */
        @Volatile private var installedSnapshot: List<SitePlugin> = emptyList()

        override suspend fun load(repoUrl: String): LoadedRepo<PluginState> {
            val repoPlugins = PluginCache.get(repoUrl)
                ?: RepositoryManager.getRepoPlugins(repoUrl).also { PluginCache.put(repoUrl, it) }
            val installedByUrl = PluginManager.getInstalledPlugins()
                .also { installedSnapshot = it }
                .associateBy { it.url }

            return LoadedRepo(
                repoPlugins.map { plugin ->
                    val local = installedByUrl[plugin.url]
                    PluginState(
                        plugin = local ?: plugin,
                        installed = local != null,
                        updateAvailable = local != null && local.version < plugin.version,
                        orphaned = false,
                    )
                },
            )
        }

        override fun nameOf(ext: PluginState) = ext.plugin.name

        // Plugins without a language must always be listed. The shared language check passes for
        // any language that is currently selected, so report one of those.
        override fun langOf(ext: PluginState) =
            ext.plugin.language?.takeIf { it.isNotBlank() } ?: ui.filters.languages.firstOrNull().orEmpty()

        override fun hasUpdate(ext: PluginState) = ext.updateAvailable == true
        override fun isInstalled(ext: PluginState) = ext.installed

        override fun accepts(ext: PluginState, filters: ExtensionListFilters): Boolean {
            val plugin = ext.plugin
            return (!filters[CloudStreamFilters.InstalledOnly] || ext.installed) &&
                    (plugin.tvTypes.isNullOrEmpty() || plugin.tvTypes.any { it in filters[CloudStreamFilters.TvTypes] }) &&
                    plugin.status.toString() in filters[CloudStreamFilters.Statuses]
        }

        /** Installed plugins that none of the enabled repos lists. */
        override fun orphaned(): List<PluginState> {
            val listed = ui.filters.repos.flatMap { PluginCache.get(it).orEmpty() }.map { it.url }.toSet()
            return installedSnapshot
                .filter { it.url !in listed }
                .sortedBy { it.name }
                .map { PluginState(plugin = it, installed = true, updateAvailable = null, orphaned = true) }
                .filter { accepts(it, ui.filters) }
        }

        override fun createPreference(
            context: Context,
            ext: PluginState,
            repoUrl: String,
            filters: ExtensionListFilters,
        ): Preference = Preference(context).apply {
            val plugin = ext.plugin
            title = "${plugin.name} (${plugin.language?.uppercase() ?: "ALL"})"
            summary = """
                ${plugin.description}
                ${plugin.tvTypes?.joinToString(" // ")}
                version: ${plugin.version}
                status: ${STATUS_LABELS[plugin.status]}
                ${if (ext.orphaned != false) "from: ${tryParseRepoName(plugin.repositoryUrl.orEmpty())}" else ""}
            """.trimIndent()
            isEnabled = ext.installed || plugin.status > 0
            setExtensionState(
                when {
                    repoUrl == ORPHANED_REPO_URL -> ExtensionState.Orphaned
                    ext.updateAvailable == true -> ExtensionState.UpdatePending
                    ext.installed -> ExtensionState.Installed
                    else -> ExtensionState.Available
                },
            )

            setManageDialog(
                onInstall = {
                    runExtensionAction(
                        action = {
                            val file = PluginManager.downloadPluginToFile(plugin)
                            file != null && PluginLoader.loadPlugin(hostContext, file)
                        },
                        successState = ExtensionState.Installed,
                        onSuccess = { reloadPlugins() },
                    )
                },
                onUninstall = {
                    runExtensionAction(
                        action = { PluginManager.deletePluginFile(plugin.url) },
                        successState = ExtensionState.Removed,
                        onSuccess = { reloadPlugins() },
                    )
                },
            )
        }
    }

    override fun buildScreen(ui: FactorySettingsScreen) {
        this.ui = ui

        if (!hostSupportsGsonStrictness()) {
            val hostAppName = hostContext.applicationInfo.loadLabel(hostContext.packageManager)
            ui.addInfo(
                summary = """
                    Your host app ($hostAppName) uses an outdated version of the GSON library (older than v2.11.0).
                    Some extensions may not work properly (and throw NoSuchMethodError for setStrictness).
                """.trimIndent(),
                iconRes = android.R.drawable.ic_dialog_alert,
            )
        }

        val reposPref = ui.addReposField(
            title = "Plugin repositories",
            dialogTitle = "List of plugin repositories",
            summary = "Add URLs of plugin repositories",
            dialogMessage = "Paste here the repository URLs you want to add (one per line)\nRepository URL usually ends with /repo.json",
        )
        addWellKnownReposButton(reposPref)

        val filters = ui.addFilterCategory("Set filters to limit plugins shown")
        ui.addEnabledRepos("Enable/disable repositories to display plugins from")
        ui.addLanguageFilter()

        val tvTypes = TvType.values().map { it.name }
        ui.addMultiSelectFilter(
            key = CloudStreamFilters.TvTypes,
            prefKey = "FILTER_TVTYPE",
            title = "Type",
            summary = "Show only plugins of selected types",
            options = tvTypes.map { it to it },
            default = tvTypes.toSet(),
        )

        val statuses = STATUS_LABELS.mapIndexed { code, label -> code.toString() to label }
        ui.addMultiSelectFilter(
            key = CloudStreamFilters.Statuses,
            prefKey = "FILTER_STATUS",
            title = "Status",
            summary = "Show only plugins with selected status",
            options = statuses,
            default = statuses.map { it.first }.toSet(),
        )

        ui.addCheckBoxFilter(
            key = CloudStreamFilters.InstalledOnly,
            prefKey = "FILTER_INSTALLED_ONLY",
            title = "Only installed",
            summary = "Hide plugins that are not installed",
            into = filters,
        )

        ui.addSearch()

        addManagePluginsSection()
    }

    private fun addWellKnownReposButton(reposPref: EditTextPreference) {
        Preference(ui.context).apply {
            key = "BTN_ADD_ALL"
            title = "Add all well known repos"
            summary = "Add all well known plugin repositories."
            setIcon(android.R.drawable.ic_menu_add)
            setOnPreferenceClickListener {
                launchIO {
                    val allRepos = ui.filters.allRepos + RepositoryManager.getWellKnownRepos()
                    val joined = allRepos.joinToString("\n")

                    runOnMain {
                        // Going through the change listener keeps the filters and repo entries in sync
                        if (reposPref.callChangeListener(joined)) reposPref.text = joined
                        Toast.makeText(ui.context, "Don't forget to select newly added repos in filters!", Toast.LENGTH_LONG).show()
                    }
                }
                true
            }
        }.also(ui.screen::addPreference)
    }

    @SuppressLint("ApplySharedPref")
    private fun addManagePluginsSection() {
        PreferenceCategory(ui.context).apply {
            title = "Manage plugins"
            summary = "Install or uninstall plugins"
        }.also(ui.screen::addPreference)

        Preference(ui.context).apply {
            title = "Purge all plugin files"
            summary = "${PluginManager.getPluginCount()} plugin(s) installed, ${APIHolder.allProviders.size} provider(s) loaded"
            setIcon(android.R.drawable.ic_menu_delete)
            setOnPreferenceClickListener {
                AlertDialog.Builder(ui.context)
                    .setTitle("Purge plugins?")
                    .setMessage("This will remove all installed CloudStream plugins")
                    .setIcon(android.R.drawable.ic_dialog_alert)
                    .setPositiveButton("Purge") { _, _ ->
                        isEnabled = false
                        launchIO {
                            val success = PluginManager.deleteAllPluginFiles()
                            runOnMain {
                                Toast.makeText(ui.context, "All plugin files deleted? $success", Toast.LENGTH_SHORT).show()
                                isEnabled = true
                                preferences.edit().putStringSet("EXTENSIONS", emptySet()).commit()
                                ui.refresh()
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
        }.also(ui.screen::addPreference)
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

    /** Check host app compatibility with this extension */
    private fun hostSupportsGsonStrictness(): Boolean = try {
        Class.forName("com.google.gson.stream.JsonReader")
            .methods
            .any { it.name == "setStrictness" } // available only in Gson v2.11+
    } catch (_: ClassNotFoundException) {
        false
    }
}
