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
 * CS3 spike host (test-cs3 branch only).
 *
 * Smallest working slice: add a CloudStream repository (repo.json ->
 * pluginLists -> plugins.json), download a .cs3 package, load it with a
 * PathClassLoader against the vendored CloudStream runtime AAR, then call
 * the provider's search / main page / load / loadLinks and hand the links
 * to the MIX player. Loading semantics follow the proven Avio host
 * (register-before-load, APIHolder diff, rollback on failure); every
 * provider call is wrapped so a broken provider cannot take the app down.
 */
data class Cs3PluginEntry(
  val internalName: String,
  val name: String,
  val url: String,
  val version: Int,
  val description: String?,
  val language: String?,
  val fileHash: String?,
)

data class Cs3Item(
  val providerClass: String,
  val providerName: String,
  val title: String,
  val url: String,
  val posterUrl: String?,
  val type: String?,
)

data class Cs3Episode(
  val name: String,
  val data: String,
  val season: Int?,
  val episode: Int?,
)

data class Cs3Details(
  val title: String,
  val posterUrl: String?,
  val plot: String?,
  val dataUrl: String,
  val episodes: List<Cs3Episode>,
)

data class Cs3Link(
  val name: String,
  val url: String,
  val quality: Int?,
  val referer: String?,
  val headers: Map<String, String>,
)

object Cs3Runtime {
  private const val TAG = "Cs3Spike"
  private const val PREFS = "cs3_spike"
  private const val KEY_REPOS = "repos"
  private const val KEY_INSTALLED = "installed"
  private val http = OkHttpClient()
  private var hostReady = false
  private val loadedProviders = linkedMapOf<String, List<MainAPI>>()

  // ---------- repository ----------

  fun savedRepos(context: Context): List<String> =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .getStringSet(KEY_REPOS, emptySet()).orEmpty().sorted()

  fun saveRepo(context: Context, url: String) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val repos = prefs.getStringSet(KEY_REPOS, emptySet()).orEmpty().toMutableSet()
    repos += normalizeRepoUrl(url)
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
        )
        val old = entries[internal]
        if (old == null || entry.version > old.version) entries[internal] = entry
      }
    }
    entries.values.sortedBy { it.name.lowercase() }
  }

  // ---------- install + load ----------

  fun installedNames(context: Context): Set<String> =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .getStringSet(KEY_INSTALLED, emptySet()).orEmpty()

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
      file.writeBytes(bytes)
      val names = load(context, entry, file)
      val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      val installed = prefs.getStringSet(KEY_INSTALLED, emptySet()).orEmpty().toMutableSet()
      installed += entry.internalName
      prefs.edit().putStringSet(KEY_INSTALLED, installed).apply()
      names
    }

  /** Reload every installed package (app restart). Failures are logged, never fatal. */
  suspend fun loadInstalled(context: Context) = withContext(Dispatchers.IO) {
    for (name in installedNames(context)) {
      if (loadedProviders.containsKey(name)) continue
      val file = pluginFile(context, name)
      if (!file.isFile) continue
      runCatching {
        load(context, Cs3PluginEntry(name, name, "", 0, null, null, null), file)
      }.onFailure { Log.w(TAG, "reload $name failed: ${it.message}") }
    }
  }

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

  private fun allApis(): List<MainAPI> = loadedProviders.values.flatten()

  private fun apiByClass(className: String): MainAPI =
    allApis().firstOrNull { it.javaClass.name == className }
      ?: error("Provider is not loaded")

  // ---------- provider calls (crash-isolated) ----------

  suspend fun search(query: String): List<Cs3Item> = withContext(Dispatchers.IO) {
    val results = Collections.synchronizedList(mutableListOf<Cs3Item>())
    coroutineScope {
      allApis().map { api ->
        async {
          if (api.implementsBaseOnly("search")) return@async
          runCatching {
            withTimeout(30_000) { api.search(query, 1)?.items.orEmpty() }
          }.onSuccess { items ->
            results += items.map {
              Cs3Item(api.javaClass.name, api.name, it.name, it.url, it.posterUrl, it.type?.name)
            }
          }.onFailure { Log.w(TAG, "search ${api.name} failed: ${it.message}") }
        }
      }.awaitAll()
    }
    synchronized(results) { results.toList().distinctBy { it.providerClass + it.url } }
  }

  suspend fun mainPage(): List<Pair<String, List<Cs3Item>>> = withContext(Dispatchers.IO) {
    val sections = Collections.synchronizedList(mutableListOf<Pair<String, List<Cs3Item>>>())
    coroutineScope {
      allApis().filter { it.hasMainPage || it.mainPage.isNotEmpty() }.map { api ->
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
                val items = section.list.map {
                  Cs3Item(api.javaClass.name, api.name, it.name, it.url, it.posterUrl, it.type?.name)
                }
                if (items.isNotEmpty()) sections += "${api.name} · ${section.name}" to items
              }
            }.onFailure { Log.w(TAG, "mainPage ${api.name} failed: ${it.message}") }
          }
        }
      }.awaitAll()
    }
    synchronized(sections) { sections.toList() }
  }

  suspend fun details(item: Cs3Item): Cs3Details = withContext(Dispatchers.IO) {
    val api = apiByClass(item.providerClass)
    val response = withTimeout(60_000) { api.load(item.url) }
      ?: error("Provider returned no details")
    response.toDetails()
  }

  suspend fun links(providerClass: String, data: String): List<Cs3Link> =
    withContext(Dispatchers.IO) {
      val api = apiByClass(providerClass)
      val found = Collections.synchronizedList(mutableListOf<ExtractorLink>())
      withTimeoutOrNull(90_000) {
        runCatching {
          api.loadLinks(data, isCasting = false, subtitleCallback = {}, callback = found::add)
        }.onFailure { Log.w(TAG, "loadLinks ${api.name} threw: ${it.message}") }
      }
      synchronized(found) { found.toList() }
        .distinctBy { it.url }
        .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
        .map {
          Cs3Link(
            name = it.name.ifBlank { it.source },
            url = it.url,
            quality = it.quality.takeIf { q -> q > 0 },
            referer = it.referer.takeIf(String::isNotBlank),
            headers = it.headers,
          )
        }
        .sortedByDescending { it.quality ?: 0 }
    }

  private fun LoadResponse.toDetails(): Cs3Details {
    val dataUrl = when (this) {
      is MovieLoadResponse -> dataUrl
      is LiveStreamLoadResponse -> dataUrl
      is TorrentLoadResponse -> magnet ?: torrent ?: url
      else -> url
    }
    val episodes = when (this) {
      is TvSeriesLoadResponse -> episodes.map {
        Cs3Episode(it.name ?: "Episode ${it.episode ?: ""}".trim(), it.data, it.season, it.episode)
      }
      is AnimeLoadResponse -> episodes.values.flatten().map {
        Cs3Episode(it.name ?: "Episode ${it.episode ?: ""}".trim(), it.data, it.season, it.episode)
      }
      else -> emptyList()
    }
    return Cs3Details(name, posterUrl, plot, dataUrl, episodes)
  }

  private fun MainAPI.implementsBaseOnly(methodName: String): Boolean = runCatching {
    javaClass.methods.firstOrNull { it.name == methodName }?.declaringClass == MainAPI::class.java
  }.getOrDefault(false)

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
