package xyz.mpv.rex.cs3

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import com.lagradost.api.setContext
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.TorrentLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.initClient
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.plugins.PluginData
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.extractorApis
import dalvik.system.PathClassLoader
import java.io.File
import java.lang.ref.WeakReference
import java.net.URL
import java.security.MessageDigest
import java.util.Collections
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * CS3 host.
 *
 * Full slice: repositories (repo.json -> pluginLists -> plugins.json),
 * install/update/remove/enable-disable of .cs3 packages, provider
 * configuration settings (Plugin.openSettings), home/search/details/
 * episodes, links + subtitles handed to the MIX player. Loading semantics
 * follow the proven Avio host (register-before-load, APIHolder diff,
 * rollback on failure); every provider call is wrapped so a broken
 * provider cannot take the app down.
 */
data class Cs3PluginEntry(
  val internalName: String,
  val name: String,
  val url: String,
  val version: Int,
  val description: String?,
  val language: String?,
  val fileHash: String?,
  val iconUrl: String? = null,
  val repoUrl: String = "",
)

data class Cs3Installed(
  val internalName: String,
  val name: String,
  val url: String,
  val version: Int,
  val repoUrl: String,
  val enabled: Boolean,
)

data class Cs3Item(
  val providerClass: String,
  val providerName: String,
  val title: String,
  val url: String,
  val posterUrl: String?,
  val type: String?,
  val quality: String? = null,
)

data class Cs3Episode(
  val name: String,
  val data: String,
  val season: Int?,
  val episode: Int?,
  val posterUrl: String? = null,
  val description: String? = null,
  val runTime: Int? = null,
)

data class Cs3Details(
  val title: String,
  val posterUrl: String?,
  val backgroundUrl: String?,
  val plot: String?,
  val dataUrl: String,
  val episodes: List<Cs3Episode>,
  val year: Int? = null,
  val duration: Int? = null,
  val tags: List<String> = emptyList(),
  val actors: List<String> = emptyList(),
  val recommendations: List<Cs3Item> = emptyList(),
)

data class Cs3Link(
  val name: String,
  val url: String,
  val quality: Int?,
  val referer: String?,
  val headers: Map<String, String>,
  val source: String = "",
  val type: String = "",
)

data class Cs3Subtitle(val lang: String, val url: String)

data class Cs3LinksResult(
  val links: List<Cs3Link>,
  val subtitles: List<Cs3Subtitle>,
)

object Cs3Runtime {
  private const val TAG = "Cs3Host"
  private const val PREFS = "cs3_spike"
  private const val KEY_REPOS = "repos"
  private const val KEY_INSTALLED = "installed"
  private const val KEY_INSTALLED_JSON = "installed_json"
  private const val KEY_AVAILABLE_JSON = "available_json"
  private val http = OkHttpClient()
  private var hostReady = false
  private val loadedProviders = linkedMapOf<String, List<MainAPI>>()
  private val pluginInstances = linkedMapOf<String, BasePlugin>()

  // ---------- repositories ----------

  fun savedRepos(context: Context): List<String> =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .getStringSet(KEY_REPOS, emptySet()).orEmpty().sorted()

  fun saveRepo(context: Context, url: String) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val repos = prefs.getStringSet(KEY_REPOS, emptySet()).orEmpty().toMutableSet()
    repos += normalizeRepoUrl(url)
    prefs.edit().putStringSet(KEY_REPOS, repos).apply()
  }

  fun removeRepo(context: Context, url: String) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val repos = prefs.getStringSet(KEY_REPOS, emptySet()).orEmpty().toMutableSet()
    repos -= url
    prefs.edit().putStringSet(KEY_REPOS, repos).apply()
  }

  fun normalizeRepoUrl(raw: String): String {
    var value = raw.trim()
    for (prefix in listOf("cloudstreamrepo://", "https://cs.repo/?", "http://cs.repo/?")) {
      if (value.startsWith(prefix, ignoreCase = true)) value = value.substring(prefix.length).trim()
    }
    if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) {
      value = "https://$value"
    }
    return value
  }

  /** repo.json -> pluginLists -> plugins.json entries. Throws with a readable message. */
  suspend fun fetchPlugins(rawRepoUrl: String): List<Cs3PluginEntry> = withContext(Dispatchers.IO) {
    val repoUrl = normalizeRepoUrl(rawRepoUrl)
    val repoJson = JSONObject(getText(repoUrl))
    val lists = repoJson.optJSONArray("pluginLists")
      ?: error("Repository has no pluginLists (not a CloudStream repo?)")
    val entries = linkedMapOf<String, Cs3PluginEntry>()
    for (i in 0 until lists.length()) {
      val listUrl = resolve(repoUrl, lists.optString(i))
      if (listUrl.isBlank()) continue
      val array = JSONArray(getText(listUrl))
      for (j in 0 until array.length()) {
        val obj = array.optJSONObject(j) ?: continue
        val internal = obj.optString("internalName").takeIf { it.isNotBlank() } ?: continue
        val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
        val entry = Cs3PluginEntry(
          internalName = internal,
          name = obj.optString("name").takeIf { it.isNotBlank() } ?: internal,
          url = resolve(listUrl, url),
          version = obj.optInt("version", 0),
          description = obj.optString("description").takeIf { it.isNotBlank() },
          language = obj.optString("language").takeIf { it.isNotBlank() },
          fileHash = obj.optString("fileHash").takeIf { it.isNotBlank() },
          iconUrl = obj.optString("iconUrl").takeIf { it.isNotBlank() }
            ?.let { resolve(listUrl, it) },
          repoUrl = repoUrl,
        )
        val old = entries[internal]
        if (old == null || entry.version > old.version) entries[internal] = entry
      }
    }
    entries.values.sortedBy { it.name.lowercase() }
  }

  // ---------- available plugins cache ----------

  // The fetched available list is persisted so it does not vanish on
  // tab switch / app restart; refresh replaces it per repository.
  fun cachedPlugins(context: Context): List<Cs3PluginEntry> {
    val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .getString(KEY_AVAILABLE_JSON, null) ?: return emptyList()
    return runCatching {
      val array = JSONArray(json)
      (0 until array.length()).mapNotNull { i ->
        val obj = array.optJSONObject(i) ?: return@mapNotNull null
        Cs3PluginEntry(
          internalName = obj.optString("internalName").takeIf { it.isNotBlank() }
            ?: return@mapNotNull null,
          name = obj.optString("name").ifBlank { obj.optString("internalName") },
          url = obj.optString("url"),
          version = obj.optInt("version", 0),
          description = obj.optString("description").takeIf { it.isNotBlank() },
          language = obj.optString("language").takeIf { it.isNotBlank() },
          fileHash = obj.optString("fileHash").takeIf { it.isNotBlank() },
          iconUrl = obj.optString("iconUrl").takeIf { it.isNotBlank() },
          repoUrl = obj.optString("repoUrl"),
        )
      }
    }.getOrDefault(emptyList())
  }

  fun saveCachedPlugins(context: Context, list: List<Cs3PluginEntry>) {
    val array = JSONArray()
    list.forEach { item ->
      array.put(
        JSONObject()
          .put("internalName", item.internalName)
          .put("name", item.name)
          .put("url", item.url)
          .put("version", item.version)
          .put("description", item.description ?: "")
          .put("language", item.language ?: "")
          .put("fileHash", item.fileHash ?: "")
          .put("iconUrl", item.iconUrl ?: "")
          .put("repoUrl", item.repoUrl),
      )
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putString(KEY_AVAILABLE_JSON, array.toString())
      .apply()
  }

  // ---------- installed records ----------

  fun installed(context: Context): List<Cs3Installed> {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val json = prefs.getString(KEY_INSTALLED_JSON, null)
    if (json != null) {
      return runCatching {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { i ->
          val obj = array.optJSONObject(i) ?: return@mapNotNull null
          Cs3Installed(
            internalName = obj.optString("internalName").takeIf { it.isNotBlank() }
              ?: return@mapNotNull null,
            name = obj.optString("name").ifBlank { obj.optString("internalName") },
            url = obj.optString("url"),
            version = obj.optInt("version", 0),
            repoUrl = obj.optString("repoUrl"),
            enabled = obj.optBoolean("enabled", true),
          )
        }
      }.getOrDefault(emptyList())
    }
    // Spike migration: plain name set -> records.
    return prefs.getStringSet(KEY_INSTALLED, emptySet()).orEmpty()
      .map { Cs3Installed(it, it, "", 0, "", true) }
  }

  private fun saveInstalled(context: Context, list: List<Cs3Installed>) {
    val array = JSONArray()
    list.forEach { item ->
      array.put(
        JSONObject()
          .put("internalName", item.internalName)
          .put("name", item.name)
          .put("url", item.url)
          .put("version", item.version)
          .put("repoUrl", item.repoUrl)
          .put("enabled", item.enabled),
      )
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putString(KEY_INSTALLED_JSON, array.toString())
      .putStringSet(KEY_INSTALLED, list.map { it.internalName }.toSet())
      .apply()
  }

  fun installedNames(context: Context): Set<String> =
    installed(context).map { it.internalName }.toSet()

  private fun pluginFile(context: Context, internalName: String): File =
    File(File(context.filesDir, "cs3").apply { mkdirs() }, "$internalName.cs3")

  suspend fun installAndLoad(context: Context, entry: Cs3PluginEntry): List<String> =
    withContext(Dispatchers.IO) {
      val file = pluginFile(context, entry.internalName)
      val bytes = getBytes(entry.url)
      entry.fileHash?.let { expected ->
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
          .joinToString("") { "%02x".format(it) }
        require(actual.equals(expected.removePrefix("sha256-"), ignoreCase = true)) {
          "Downloaded package hash mismatch"
        }
      }
      // Update path: unload the old copy first so providers never double up.
      unload(context, entry.internalName)
      val tmp = File(file.parentFile, "${entry.internalName}.tmp")
      tmp.writeBytes(bytes)
      if (file.exists()) file.setWritable(true)
      check(tmp.renameTo(file) || run { file.writeBytes(bytes); tmp.delete(); true }) {
        "Could not save package"
      }
      val names = load(context, entry, file)
      val records = installed(context).filter { it.internalName != entry.internalName } +
        Cs3Installed(entry.internalName, entry.name, entry.url, entry.version, entry.repoUrl, true)
      saveInstalled(context, records)
      names
    }

  /** Reload every enabled installed package (app restart). Failures logged, never fatal. */
  suspend fun loadInstalled(context: Context) = withContext(Dispatchers.IO) {
    for (record in installed(context)) {
      if (!record.enabled || loadedProviders.containsKey(record.internalName)) continue
      val file = pluginFile(context, record.internalName)
      if (!file.isFile) continue
      runCatching {
        load(
          context,
          Cs3PluginEntry(record.internalName, record.name, record.url, record.version, null, null, null, null, record.repoUrl),
          file,
        )
      }.onFailure { Log.w(TAG, "reload ${record.internalName} failed: ${it.message}") }
    }
  }

  suspend fun setEnabled(context: Context, internalName: String, enabled: Boolean) =
    withContext(Dispatchers.IO) {
      val records = installed(context).map {
        if (it.internalName == internalName) it.copy(enabled = enabled) else it
      }
      saveInstalled(context, records)
      if (!enabled) {
        unload(context, internalName)
      } else if (!loadedProviders.containsKey(internalName)) {
        val record = records.firstOrNull { it.internalName == internalName } ?: return@withContext
        val file = pluginFile(context, internalName)
        if (file.isFile) {
          load(
            context,
            Cs3PluginEntry(record.internalName, record.name, record.url, record.version, null, null, null, null, record.repoUrl),
            file,
          )
        }
      }
    }

  fun removePlugin(context: Context, internalName: String) {
    unload(context, internalName)
    val file = pluginFile(context, internalName)
    if (file.exists()) {
      file.setWritable(true)
      file.delete()
    }
    saveInstalled(context, installed(context).filter { it.internalName != internalName })
  }

  private fun unload(context: Context, internalName: String) {
    val file = pluginFile(context, internalName)
    loadedProviders.remove(internalName)?.forEach { api ->
      APIHolder.allProviders.remove(api)
      runCatching { APIHolder.removePluginMapping(api) }
    }
    extractorApis.removeAll { it.sourcePlugin == file.absolutePath }
    pluginInstances.remove(internalName)
    PluginManager.unregister(file.absolutePath)
  }

  // ---------- plugin configuration settings ----------

  fun hasSettings(internalName: String): Boolean =
    (pluginInstances[internalName] as? Plugin)?.openSettings != null

  /**
   * Opens the plugin's own configuration screen.
   *
   * The real Activity is passed on purpose: settings screens build dialogs /
   * BottomSheetDialogs and ComposeViews that cast the context to
   * ComponentActivity for lifecycle owners and need the activity window
   * token + the host Material3 theme (Theme.mpvex). A wrapper context
   * breaks both. Settings values persist through the host DataStore prefs
   * file (fixed name, package-independent), so what the settings screen
   * saves is exactly what the provider reads back. Any plugin-side failure
   * (including material3 binary mismatch) is caught and reported, never a
   * crash.
   */
  fun openPluginSettings(context: Context, internalName: String): String? {
    val plugin = pluginInstances[internalName] as? Plugin
      ?: return "Plugin is not loaded"
    val opener = plugin.openSettings ?: return "This plugin has no settings"
    prepareHost(context)
    return runCatching { opener(context) }
      .onFailure { Log.w(TAG, "settings $internalName failed", it) }
      .exceptionOrNull()?.let { "Settings failed: ${it.message ?: it.javaClass.simpleName}" }
  }

  // ---------- host + load ----------

  private fun prepareHost(context: Context) {
    (context as? Activity)?.let(CommonActivity::setActivityInstance)
    CloudStreamApp.context = context.applicationContext
    setContext(WeakReference(context.applicationContext))
    if (hostReady) return
    app.initClient(context.applicationContext)
    app.defaultTimeOut = 60L
    hostReady = true
  }

  private fun load(context: Context, entry: Cs3PluginEntry, file: File): List<String> {
    prepareHost(context)
    file.setReadOnly()
    val manifest = ZipFile(file).use { zip ->
      val manifestEntry = zip.getEntry("manifest.json") ?: error("Package has no manifest.json")
      JSONObject(zip.getInputStream(manifestEntry).bufferedReader().readText())
    }
    val pluginClassName = manifest.optString("pluginClassName").takeIf { it.isNotBlank() }
      ?: error("Package manifest has no pluginClassName")
    val loader = PathClassLoader(
      file.absolutePath,
      context.applicationInfo.nativeLibraryDir,
      context.classLoader,
    )
    val pluginClass = loader.loadClass(pluginClassName)
    require(BasePlugin::class.java.isAssignableFrom(pluginClass)) {
      "Entry point does not extend BasePlugin"
    }
    @Suppress("UNCHECKED_CAST")
    val instance = (pluginClass as Class<out BasePlugin>).getDeclaredConstructor().newInstance()
    instance.filename = file.absolutePath
    val identity = IdentityContext(context.applicationContext)
    CloudStreamApp.context = identity
    setContext(WeakReference(identity))
    if (manifest.optBoolean("requiresResources")) attachResources(instance, identity, file)

    val providersBefore = APIHolder.allProviders.toSet()
    val extractorsBefore = extractorApis.toSet()
    PluginManager.currentlyLoading = entry.internalName
    PluginManager.register(
      PluginData(entry.internalName, entry.url.ifBlank { null }, true, file.absolutePath, entry.version),
      instance,
    )
    try {
      if (instance is Plugin) instance.load(identity) else instance.load()
      val providers = APIHolder.allProviders
        .filter { it !in providersBefore || it.sourcePlugin == file.absolutePath }
        .distinct()
      val live = mutableListOf<MainAPI>()
      for (api in providers) {
        runCatching { api.init() }
          .onSuccess { live += api }
          .onFailure { error ->
            Log.w(TAG, "provider init skipped ${api.name}: ${error.message}")
            APIHolder.allProviders.remove(api)
            APIHolder.removePluginMapping(api)
          }
      }
      loadedProviders[entry.internalName] = live
      pluginInstances[entry.internalName] = instance
      Log.i(TAG, "loaded ${entry.internalName}: ${live.size} provider(s)")
      return live.map { it.name }
    } catch (error: Throwable) {
      APIHolder.allProviders.removeAll { it !in providersBefore }
      extractorApis.removeAll { it !in extractorsBefore }
      PluginManager.unregister(file.absolutePath)
      throw error
    } finally {
      PluginManager.currentlyLoading = null
    }
  }

  @Suppress("DEPRECATION")
  private fun attachResources(instance: BasePlugin, context: Context, file: File) {
    val plugin = instance as? Plugin ?: return
    runCatching {
      val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
      AssetManager::class.java.getMethod("addAssetPath", String::class.java)
        .invoke(assets, file.absolutePath)
      plugin.resources = Resources(assets, context.resources.displayMetrics, context.resources.configuration)
    }
  }

  private class IdentityContext(base: Context) : ContextWrapper(base) {
    override fun getPackageName(): String = "com.lagradost.cloudstream3"
    override fun getApplicationContext(): Context = this
  }

  fun providerNames(): List<String> = loadedProviders.values.flatten().map { it.name }

  /** Loaded providers for the home plugin switch: class name to display name. */
  fun providerEntries(): List<Pair<String, String>> =
    loadedProviders.values.flatten().map { it.javaClass.name to it.name }

  fun isLoaded(internalName: String): Boolean = loadedProviders.containsKey(internalName)

  private fun allApis(): List<MainAPI> = loadedProviders.values.flatten()

  private fun apiByClass(className: String): MainAPI =
    allApis().firstOrNull { it.javaClass.name == className }
      ?: error("Provider is not loaded")

  // ---------- provider calls (crash-isolated) ----------

  suspend fun search(query: String, providerClass: String? = null): List<Cs3Item> = withContext(Dispatchers.IO) {
    val results = Collections.synchronizedList(mutableListOf<Cs3Item>())
    coroutineScope {
      allApis().filter { providerClass == null || it.javaClass.name == providerClass }.map { api ->
        async {
          if (api.implementsBaseOnly("search")) return@async
          runCatching {
            withTimeout(30_000) { api.search(query, 1)?.items.orEmpty() }
          }.onSuccess { items ->
            Log.i(TAG, "search ${api.name}: ${items.size} result(s)")
            results += items.map { it.toItem(api) }
          }.onFailure { Log.w(TAG, "search ${api.name} failed: ${it.message}") }
        }
      }.awaitAll()
    }
    synchronized(results) { results.toList().distinctBy { it.providerClass + it.url } }
  }

  suspend fun mainPage(providerClass: String? = null): List<Pair<String, List<Cs3Item>>> = withContext(Dispatchers.IO) {
    val sections = Collections.synchronizedList(mutableListOf<Pair<String, List<Cs3Item>>>())
    coroutineScope {
      allApis().filter { (providerClass == null || it.javaClass.name == providerClass) && (it.hasMainPage || it.mainPage.isNotEmpty()) }.map { api ->
        async {
          if (api.implementsBaseOnly("getMainPage")) return@async
          val requests = api.mainPage.ifEmpty {
            listOf(com.lagradost.cloudstream3.MainPageData(api.name, api.mainUrl, false))
          }
          for (data in requests.take(6)) {
            runCatching {
              withTimeout(30_000) {
                api.getMainPage(1, MainPageRequest(data.name, data.data, data.horizontalImages))
              }
            }.onSuccess { response ->
              response?.items.orEmpty().forEach { section ->
                val items = section.list.map { it.toItem(api) }
                if (items.isNotEmpty()) sections += (if (providerClass == null) "${api.name} · ${section.name}" else section.name) to items
              }
            }.onFailure { Log.w(TAG, "mainPage ${api.name} failed: ${it.message}") }
          }
        }
      }.awaitAll()
    }
    synchronized(sections) { sections.toList() }
  }

  private fun com.lagradost.cloudstream3.SearchResponse.toItem(api: MainAPI): Cs3Item =
    Cs3Item(
      providerClass = api.javaClass.name,
      providerName = api.name,
      title = name,
      url = url,
      posterUrl = posterUrl,
      type = type?.name,
      quality = runCatching { quality?.name }.getOrNull(),
    )

  suspend fun details(item: Cs3Item): Cs3Details = withContext(Dispatchers.IO) {
    val api = apiByClass(item.providerClass)
    val response = withTimeout(60_000) { api.load(item.url) }
      ?: error("Provider returned no details")
    response.toDetails(api)
  }

  suspend fun links(providerClass: String, data: String): Cs3LinksResult =
    withContext(Dispatchers.IO) {
      val api = apiByClass(providerClass)
      val found = Collections.synchronizedList(mutableListOf<ExtractorLink>())
      val subs = Collections.synchronizedList(mutableListOf<Cs3Subtitle>())
      withTimeoutOrNull(90_000) {
        runCatching {
          api.loadLinks(
            data,
            isCasting = false,
            subtitleCallback = { sub ->
              if (sub.url.startsWith("http://", true) || sub.url.startsWith("https://", true)) {
                subs += Cs3Subtitle(sub.lang.ifBlank { "Subtitle" }, sub.url)
              }
            },
            callback = found::add,
          )
        }.onFailure { Log.w(TAG, "loadLinks ${api.name} threw: ${it.message}") }
      }
      val links = synchronized(found) { found.toList() }
        .distinctBy { it.url }
        .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
        .map {
          Cs3Link(
            name = it.name.ifBlank { it.source },
            url = it.url,
            quality = it.quality.takeIf { q -> q > 0 },
            referer = it.referer.takeIf(String::isNotBlank),
            headers = it.headers,
            source = it.source,
            type = runCatching { it.type.name }.getOrDefault(""),
          )
        }
        .sortedByDescending { it.quality ?: 0 }
      Cs3LinksResult(
        links = links,
        subtitles = synchronized(subs) { subs.toList() }.distinctBy { it.url }.take(50),
      )
    }

  private fun LoadResponse.toDetails(api: MainAPI): Cs3Details {
    val dataUrl = when (this) {
      is MovieLoadResponse -> dataUrl
      is LiveStreamLoadResponse -> dataUrl
      is TorrentLoadResponse -> magnet ?: torrent ?: url
      else -> url
    }
    val episodes = when (this) {
      is TvSeriesLoadResponse -> episodes.map { it.toEpisode() }
      is AnimeLoadResponse -> episodes.values.flatten().map { it.toEpisode() }
      else -> emptyList()
    }
    return Cs3Details(
      title = name,
      posterUrl = posterUrl,
      backgroundUrl = runCatching { backgroundPosterUrl }.getOrNull(),
      plot = plot,
      dataUrl = dataUrl,
      episodes = episodes,
      year = runCatching { year }.getOrNull(),
      duration = runCatching { duration }.getOrNull(),
      tags = runCatching { tags.orEmpty() }.getOrDefault(emptyList()),
      actors = runCatching { actors.orEmpty().map { it.actor.name } }.getOrDefault(emptyList()),
      recommendations = runCatching {
        recommendations.orEmpty().map { it.toItem(api) }
      }.getOrDefault(emptyList()),
    )
  }

  private fun com.lagradost.cloudstream3.Episode.toEpisode(): Cs3Episode =
    Cs3Episode(
      name = name ?: "Episode ${episode ?: ""}".trim(),
      data = data,
      season = season,
      episode = episode,
      posterUrl = runCatching { posterUrl }.getOrNull(),
      description = runCatching { description }.getOrNull(),
      runTime = runCatching { runTime }.getOrNull(),
    )

  // MainAPI has overloads (search(query) and search(query, page);
  // getMainPage property getter and getMainPage(page, request)) and
  // plugins usually override only one of them. Checking just the
  // first reflected method picked the base overload and skipped
  // search entirely, so skip only when EVERY overload is still the
  // base implementation. The base paged search delegates to
  // search(query), so calling it is safe either way.
  private fun MainAPI.implementsBaseOnly(methodName: String): Boolean = runCatching {
    val overloads = javaClass.methods.filter { it.name == methodName }
    overloads.isNotEmpty() &&
      overloads.all { it.declaringClass == MainAPI::class.java }
  }.getOrDefault(false)

  /** Stable playback identity so history/resume works like StreaM. */
  fun identity(providerClass: String, data: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
      .digest("$providerClass|$data".toByteArray())
      .joinToString("") { "%02x".format(it) }.take(24)
    return "cs3_$hash"
  }

  private val languageNames = listOf(
    "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada", "Bengali",
    "Marathi", "Punjabi", "Gujarati", "Urdu", "Japanese", "Korean", "Chinese",
    "Spanish", "French", "German", "Italian", "Russian", "Arabic",
  )

  fun languageLabel(link: Cs3Link): String? {
    val text = "${link.name} ${link.source} ${link.url}"
    if (Regex("(?i)\\b(dual|multi)[ ._-]*audio\\b").containsMatchIn(text)) {
      val found = languageNames.filter {
        Regex("(?i)\\b$it\\b").containsMatchIn(text)
      }
      return if (found.size >= 2) found.joinToString(" + ") else "Dual Audio"
    }
    return languageNames.firstOrNull { Regex("(?i)\\b$it\\b").containsMatchIn(text) }
  }

  /**
   * File size badge from the link name/source text (e.g. "1.40 GB",
   * "700MB"). ExtractorLink carries no size field, so when the
   * provider writes none, no badge is shown -- never guessed.
   */
  fun sizeLabel(link: Cs3Link): String? {
    val match = Regex("""(?i)(\d+(?:\.\d+)?)\s*(GB|MB|GiB|MiB)\b""")
      .find("${link.name} ${link.source}") ?: return null
    val unit = match.groupValues[2].uppercase().replace("IB", "B")
    return "${match.groupValues[1]} $unit"
  }

  // ---------- http helpers ----------

  private fun getText(url: String): String =
    http.newCall(Request.Builder().url(url).build()).execute().use { response ->
      require(response.isSuccessful) { "HTTP ${response.code} for $url" }
      response.body?.string() ?: error("Empty response for $url")
    }

  private fun getBytes(url: String): ByteArray =
    http.newCall(Request.Builder().url(url).build()).execute().use { response ->
      require(response.isSuccessful) { "HTTP ${response.code} for $url" }
      response.body?.bytes() ?: error("Empty download for $url")
    }

  private fun resolve(base: String, ref: String): String =
    if (ref.isBlank()) "" else runCatching { URL(URL(base), ref).toString() }.getOrDefault(ref)
}
