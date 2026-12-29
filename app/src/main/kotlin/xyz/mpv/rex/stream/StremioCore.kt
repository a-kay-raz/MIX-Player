package xyz.mpv.rex.stream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Stremio addon protocol client + on-device addon store for the StreaM tab.
 *
 * Addons are plain HTTP services: the user pastes a manifest URL, the app
 * fetches {base}/manifest.json and then talks to the catalog/meta/stream/
 * subtitles resources the manifest declares. No Stremio account. Cinemeta
 * (the official catalog/meta addon) is built in once; it can be disabled or
 * removed like any other addon and is never force-added again.
 */

data class StremioCatalogDef(
  val type: String,
  val id: String,
  val name: String,
  val extraNames: List<String>,
  val requiredExtraNames: List<String>,
  val genreOptions: List<String> = emptyList(),
) {
  val supportsSearch: Boolean get() = "search" in extraNames
  val supportsSkip: Boolean get() = "skip" in extraNames
  val supportsGenre: Boolean get() = genreOptions.isNotEmpty()
  /**
   * Catalogs that need a required extra cannot be browsed as-is, except a
   * required genre with known options: those browse with the first genre
   * and offer genre chips on the catalog page.
   */
  val isBrowsable: Boolean
    get() = requiredExtraNames.isEmpty() ||
      (requiredExtraNames == listOf("genre") && genreOptions.isNotEmpty())
}

data class StremioResourceDef(
  val name: String,
  val types: List<String>,
  val idPrefixes: List<String>?,
)

data class StremioManifest(
  val id: String,
  val name: String,
  val version: String,
  val description: String?,
  val logo: String?,
  val types: List<String>,
  val resources: List<StremioResourceDef>,
  val catalogs: List<StremioCatalogDef>,
  val configurationRequired: Boolean,
  val configurable: Boolean = false,
) {
  /** True when the addon has a configuration page (gear in the addon list). */
  val isConfigurable: Boolean get() = configurable || configurationRequired

  fun hasResource(name: String, type: String, itemId: String): Boolean {
    val def = resources.firstOrNull { it.name == name } ?: return false
    if (def.types.isNotEmpty() && type !in def.types) return false
    val prefixes = def.idPrefixes
    if (prefixes != null && prefixes.isNotEmpty() && prefixes.none { itemId.startsWith(it) }) {
      return false
    }
    return true
  }

  val resourceNames: List<String> get() = resources.map { it.name }.distinct()
}

data class StremioAddon(
  /** Base URL without trailing slash and without /manifest.json. */
  val baseUrl: String,
  val manifest: StremioManifest,
  val manifestJson: String,
  val enabled: Boolean = true,
)

data class StremioMetaPreview(
  val id: String,
  val type: String,
  val name: String,
  val poster: String?,
  val background: String?,
  val logo: String?,
  val description: String?,
  val releaseInfo: String?,
  val imdbRating: String?,
  val genres: List<String>,
  val addonBaseUrl: String,
  val addonName: String,
)

data class StremioVideo(
  val id: String,
  val title: String,
  val season: Int?,
  val episode: Int?,
  val released: String?,
  val thumbnail: String?,
  val overview: String?,
  val runtime: String? = null,
)

data class StremioCastMember(
  val name: String,
  val character: String? = null,
  val photo: String? = null,
)

data class StremioMeta(
  val preview: StremioMetaPreview,
  val runtime: String?,
  val cast: List<StremioCastMember>,
  val director: List<String>,
  val videos: List<StremioVideo>,
  val writer: List<String> = emptyList(),
  val country: String? = null,
  val language: String? = null,
  val released: String? = null,
  val awards: String? = null,
  val trailerYtId: String? = null,
)

data class StremioStream(
  val url: String?,
  val ytId: String?,
  val externalUrl: String?,
  val infoHash: String?,
  val name: String?,
  val title: String?,
  val description: String?,
  val addonName: String,
  /** Identity of the addon that returned this stream; name is display only. */
  val addonBaseUrl: String = "",
  val videoSizeBytes: Long?,
  val requestHeaders: Map<String, String>,
  val filename: String? = null,
) {
  /** Magnet links are torrents, never playable HTTP streams. */
  val isMagnet: Boolean
    get() = url?.trim()?.startsWith("magnet:", ignoreCase = true) == true
  val isTorrent: Boolean get() = isMagnet || (url.isNullOrBlank() && infoHash != null)
  // Only http(s) may reach the player: file://, intent://, magnet: and
  // other addon-supplied schemes are never playable streams.
  val isPlayable: Boolean
    get() {
      val trimmed = url?.trim() ?: return false
      return trimmed.startsWith("http://", true) ||
        trimmed.startsWith("https://", true)
    }
  /** Addon gave no direct url, only a page/link to open outside. */
  val isExternalOnly: Boolean
    get() = !isPlayable && externalUrl != null
  val displayName: String
    get() = name?.takeIf { it.isNotBlank() } ?: addonName
  val displayTitle: String?
    get() = (description ?: title)?.takeIf { it.isNotBlank() }
}

data class StremioSubtitle(val id: String, val url: String, val lang: String?)

object StremioClient {
  private val http = OkHttpClient.Builder()
    // Many addons share one host; the OkHttp default of 5 concurrent
    // calls per host queued the rest behind the slowest addon.
    .dispatcher(okhttp3.Dispatcher().apply {
      maxRequests = 32
      maxRequestsPerHost = 8
    })
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .callTimeout(20, TimeUnit.SECONDS)
    .build()

  private val json = Json { ignoreUnknownKeys = true }

  private const val MAX_JSON_BYTES = 20L * 1024 * 1024
  private const val MAX_POSTER_BYTES = 10L * 1024 * 1024
  private const val MAX_POSTER_DIMENSION = 2048

  /**
   * Normalizes a pasted manifest URL to the addon base URL, or null if
   * invalid. Accepts stremio:// install links. A query string is kept:
   * some configured addons carry their token there
   * (https://host/manifest.json?token=...), and dropping it would
   * silently un-configure the addon. [addonUrl] inserts resource paths
   * before the query, so the token rides along on every request.
   */
  fun normalizeBaseUrl(input: String): String? {
    var raw = input.trim().substringBefore('#').trim()
    if (raw.startsWith("stremio://", true)) {
      raw = "https://" + raw.drop("stremio://".length)
    }
    val query = raw.substringAfter('?', "").trim()
    var url = raw.substringBefore('?').trim()
    if (url.isEmpty()) return null
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
      url = "https://$url"
    }
    url = url.trimEnd('/')
    if (url.endsWith("/manifest.json", true)) {
      url = url.dropLast("/manifest.json".length).trimEnd('/')
    }
    val parsed = try {
      java.net.URI(if (query.isEmpty()) url else "$url?$query")
    } catch (e: Exception) {
      return null
    }
    if (parsed.host.isNullOrBlank()) return null
    return if (query.isEmpty()) url else "$url?$query"
  }

  /** [baseUrl] + resource [path], keeping any query token after the path. */
  fun addonUrl(baseUrl: String, path: String): String {
    val queryStart = baseUrl.indexOf('?')
    return if (queryStart < 0) {
      baseUrl + path
    } else {
      baseUrl.substring(0, queryStart) + path + baseUrl.substring(queryStart)
    }
  }

  /** Configuration page of an addon: the manifest base with /configure. */
  fun configureUrl(baseUrl: String): String = addonUrl(baseUrl, "/configure")

  /**
   * Turns a configuration result link into a manifest base URL, or null when
   * the link is not an addon install/manifest link. Handles the stremio://
   * install links configuration pages produce
   * (stremio://host/<config>/manifest.json) and plain manifest URLs.
   */
  fun manifestBaseUrlFromLink(link: String): String? {
    val trimmed = link.trim()
    val https = when {
      trimmed.startsWith("stremio://", true) ->
        "https://" + trimmed.drop("stremio://".length)
      trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
      else -> return null
    }
    if (!https.contains("manifest.json", true)) return null
    // Query kept: a configured link may carry its token there.
    return normalizeBaseUrl(https)
  }

  // Colons stay literal: episode ids are "tt1234567:1:2" and some addons
  // do not decode %3A, so they ignore the season/episode and return links
  // for every episode. Official Stremio clients send the colon as-is.
  private fun encodeSegment(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%3A", ":")

  private class HttpStatusException(val code: Int, val retryAfterMs: Long? = null) :
    IllegalStateException("Server returned HTTP $code")

  /** Reads [input] fully, or null when it exceeds [maxBytes]. */
  private fun readBytesCapped(input: java.io.InputStream, maxBytes: Long): ByteArray? {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      total += read
      if (total > maxBytes) return null
      output.write(buffer, 0, read)
    }
    return output.toByteArray()
  }

  /** Reads [input] fully as UTF-8, or null when it exceeds [maxBytes]. */
  private fun readBodyCapped(input: java.io.InputStream, maxBytes: Long): String? =
    readBytesCapped(input, maxBytes)?.toString(Charsets.UTF_8)

  /**
   * One JSON GET with retries for transient failures: connection resets,
   * timeouts, HTTP 429 and 5xx get up to 3 attempts with a short backoff.
   * 4xx and bad JSON fail at once. The browser-compatible User-Agent keeps
   * Cloudflare-fronted addons from blocking an unknown client string.
   */
  private suspend fun getJson(url: String, maxAttempts: Int = 3): JsonObject {
    var lastError: Exception? = null
    var retryDelayMs = 0L
    repeat(maxAttempts.coerceAtLeast(1)) { attempt ->
      if (attempt > 0) {
        // Jitter so parallel addons on one host do not retry in lockstep.
        delay(retryDelayMs + kotlin.random.Random.nextLong(0L, 300L))
      }
      try {
        return withContext(Dispatchers.IO) {
          val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header(
              "User-Agent",
              "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 " +
                "MIXPlayer/6.0",
            )
            .build()
          // Coroutine cancellation must reach the socket: a blocking
          // execute() otherwise keeps the radio busy until the call
          // timeout even after the screen/search that asked is gone.
          val call = http.newCall(request)
          val cancellation = currentCoroutineContext()[Job]
            ?.invokeOnCompletion { cause ->
              if (cause is CancellationException) call.cancel()
            }
          try {
            call.execute().use { response ->
              if (!response.isSuccessful) {
                // Honour Retry-After on 429/503 (capped) instead of
                // hammering a rate-limited addon on our own schedule.
                val retryAfterMs = response.header("Retry-After")
                  ?.toLongOrNull()?.times(1000L)?.coerceIn(0L, 5_000L)
                throw HttpStatusException(response.code, retryAfterMs)
              }
              val body = response.body
                ?: throw IllegalStateException("Empty response from server")
              // Streamed with a hard cap: a broken or hostile addon
              // returning an endless/huge body must fail cleanly, not OOM.
              if (body.contentLength() > MAX_JSON_BYTES) {
                throw IllegalStateException("Addon response is too large")
              }
              val text = readBodyCapped(body.byteStream(), MAX_JSON_BYTES)
                ?: throw IllegalStateException("Addon response is too large")
              val element = json.parseToJsonElement(text)
              element as? JsonObject
                ?: throw IllegalStateException("Unexpected response from server")
            }
          } finally {
            cancellation?.dispose()
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: HttpStatusException) {
        if (e.code != 429 && e.code < 500) throw e
        lastError = e
        retryDelayMs = e.retryAfterMs ?: if (attempt == 0) 600L else 1500L
      } catch (e: IOException) {
        lastError = e
        retryDelayMs = if (attempt == 0) 600L else 1500L
      }
    }
    throw lastError ?: IllegalStateException("Could not connect to addon")
  }

  suspend fun fetchManifest(baseUrl: String): Pair<StremioManifest, String> {
    val root = getJson(addonUrl(baseUrl, "/manifest.json"))
    val manifest = parseManifest(root)
      ?: throw IllegalStateException("That URL did not return a valid Stremio addon manifest")
    return manifest to root.toString()
  }

  fun parseManifest(root: JsonObject): StremioManifest? {
    val id = root.str("id") ?: return null
    val name = root.str("name") ?: return null
    val types = root.strList("types")
    // Top-level idPrefixes apply to every resource; the string-array
    // resources shape ("resources":["catalog","meta"]) relies on it.
    // Without this, hasResource never gated those addons by id prefix.
    val topLevelPrefixes = (root["idPrefixes"] as? JsonArray)?.let { arr ->
      arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }
    val resources = mutableListOf<StremioResourceDef>()
    (root["resources"] as? JsonArray)?.forEach { element ->
      when (element) {
        is JsonPrimitive -> element.contentOrNull?.let {
          resources.add(StremioResourceDef(it, types, topLevelPrefixes))
        }
        is JsonObject -> {
          val resName = element.str("name") ?: return@forEach
          val resTypes = element.strList("types").ifEmpty { types }
          val prefixes = (element["idPrefixes"] as? JsonArray)?.let { arr ->
            arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
          }
          resources.add(
            StremioResourceDef(resName, resTypes, prefixes ?: topLevelPrefixes)
          )
        }
        else -> Unit
      }
    }
    val catalogs = mutableListOf<StremioCatalogDef>()
    (root["catalogs"] as? JsonArray)?.forEach { element ->
      val obj = element as? JsonObject ?: return@forEach
      val type = obj.str("type") ?: return@forEach
      val catalogId = obj.str("id") ?: return@forEach
      val extraNames = mutableListOf<String>()
      val required = mutableListOf<String>()
      var genreOptions = emptyList<String>()
      (obj["extra"] as? JsonArray)?.forEach { extraEl ->
        val extraObj = extraEl as? JsonObject ?: return@forEach
        val extraName = extraObj.str("name") ?: return@forEach
        extraNames.add(extraName)
        if (extraObj.bool("isRequired") == true) required.add(extraName)
        if (extraName == "genre") genreOptions = extraObj.strList("options").distinct()
      }
      obj.strList("extraSupported").forEach { if (it !in extraNames) extraNames.add(it) }
      obj.strList("extraRequired").forEach {
        if (it !in extraNames) extraNames.add(it)
        if (it !in required) required.add(it)
      }
      catalogs.add(
        StremioCatalogDef(
          type = type,
          id = catalogId,
          name = obj.str("name") ?: catalogId,
          extraNames = extraNames,
          requiredExtraNames = required,
          genreOptions = genreOptions,
        )
      )
    }
    if (catalogs.isNotEmpty() && resources.none { it.name == "catalog" }) {
      resources.add(StremioResourceDef("catalog", types, topLevelPrefixes))
    }
    val behaviorHints = root["behaviorHints"] as? JsonObject
    return StremioManifest(
      id = id,
      name = name,
      version = root.str("version") ?: "",
      description = root.str("description"),
      logo = root.str("logo"),
      types = types,
      resources = resources,
      // A manifest listing the same catalog twice would duplicate home
      // rows and their lazy keys.
      catalogs = catalogs.distinctBy { "${it.type}|${it.id}" },
      configurationRequired = behaviorHints?.bool("configurationRequired") == true,
      // behaviorHints.configurable, or a declared config form in the manifest.
      configurable = behaviorHints?.bool("configurable") == true ||
        (root["config"] as? JsonArray)?.isNotEmpty() == true,
    )
  }

  private fun extraPath(extras: Map<String, String>): String {
    if (extras.isEmpty()) return ""
    val joined = extras.entries.joinToString("&") { (key, value) ->
      "${encodeSegment(key)}=${encodeSegment(value)}"
    }
    return "/$joined"
  }

  suspend fun fetchCatalog(
    addon: StremioAddon,
    catalog: StremioCatalogDef,
    extras: Map<String, String> = emptyMap(),
    forceRefresh: Boolean = false,
  ): List<StremioMetaPreview> {
    val url = addonUrl(
      addon.baseUrl,
      "/catalog/${encodeSegment(catalog.type)}/" +
        "${encodeSegment(catalog.id)}${extraPath(extras)}.json",
    )
    // Read-through TTL cache: returning from Details or switching tabs
    // recomposes home and used to refetch every catalog over the network
    // (radio wakeup per catalog per back-press). Fresh-enough rows are
    // served locally; the manual Refresh button forces a refetch.
    // Search URLs are unbounded keys, so they get their own small cache:
    // typing must never evict the home catalogs from the main one.
    val isSearch = "search" in extras
    val cache = if (isSearch) searchCatalogCache else catalogCache
    val cacheCap =
      if (isSearch) MAX_SEARCH_CACHE_ENTRIES else MAX_CATALOG_CACHE_ENTRIES
    if (!forceRefresh) {
      synchronized(cache) { cache[url] }?.let { (items, fetchedAt) ->
        if (System.currentTimeMillis() - fetchedAt < CATALOG_CACHE_TTL_MS) {
          return items
        }
      }
    }
    val root = try {
      getJson(url)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // Transient addon failure: last good catalog beats an empty screen.
      synchronized(cache) { cache[url] }?.let { return it.first }
      throw e
    }
    val metas = (root["metas"] as? JsonArray) ?: return emptyList()
    // Addons sometimes return the same title twice in one catalog; a
    // duplicate type+id crashes the lazy row/grid (duplicate key), and a
    // second identical card has no meaning anyway.
    val items = metas.mapNotNull { element ->
      (element as? JsonObject)?.let { parseMetaPreview(it, addon) }
    }.distinctBy { "${it.type}|${it.id}" }
    // Bounded LRU (access-ordered): evict the least recently used entry
    // at the cap instead of clearing everything - clearing also threw
    // away the home catalogs, so the next back-press refetched every
    // row over the network.
    synchronized(cache) {
      cache[url] = items to System.currentTimeMillis()
      while (cache.size > cacheCap) {
        val evict = cache.keys.firstOrNull() ?: break
        cache.remove(evict)
      }
    }
    return items
  }

  private const val MAX_CATALOG_CACHE_ENTRIES = 64
  private const val MAX_SEARCH_CACHE_ENTRIES = 16
  private const val CATALOG_CACHE_TTL_MS = 10 * 60 * 1000L

  // Access-ordered LinkedHashMaps guarded by synchronized(cache): the
  // eldest key is the least recently used one.
  private val catalogCache =
    LinkedHashMap<String, Pair<List<StremioMetaPreview>, Long>>(16, 0.75f, true)
  private val searchCatalogCache =
    LinkedHashMap<String, Pair<List<StremioMetaPreview>, Long>>(16, 0.75f, true)

  private fun parseMetaPreview(obj: JsonObject, addon: StremioAddon): StremioMetaPreview? {
    val id = obj.str("id") ?: return null
    val type = obj.str("type") ?: return null
    return StremioMetaPreview(
      id = id,
      type = type,
      name = obj.str("name") ?: id,
      poster = obj.str("poster"),
      background = obj.str("background"),
      logo = obj.str("logo"),
      description = obj.str("description"),
      releaseInfo = obj.str("releaseInfo") ?: obj.str("year"),
      imdbRating = obj.str("imdbRating"),
      genres = obj.strList("genres"),
      addonBaseUrl = addon.baseUrl,
      addonName = addon.manifest.name,
    )
  }

  suspend fun fetchMeta(addon: StremioAddon, type: String, id: String): StremioMeta? {
    val url = addonUrl(
      addon.baseUrl,
      "/meta/${encodeSegment(type)}/${encodeSegment(id)}.json",
    )
    val root = getJson(url)
    val metaObj = root["meta"] as? JsonObject ?: return null
    val preview = parseMetaPreview(metaObj, addon) ?: return null
    val videos = mutableListOf<StremioVideo>()
    val videosArray = (metaObj["videos"] as? JsonArray)
      ?: (metaObj["episodes"] as? JsonArray)
    videosArray?.forEach { element ->
      val obj = element as? JsonObject ?: return@forEach
      // Episode ids are normally "<metaId>:<season>:<episode>"; derive any
      // missing piece from the others so a sparse addon still lists episodes.
      val season = obj.int("season")
        ?: obj.str("id")?.split(":")?.getOrNull(1)?.toIntOrNull()
      val episode = obj.int("episode") ?: obj.int("number")
        ?: obj.str("id")?.split(":")?.getOrNull(2)?.toIntOrNull()
      val videoId = obj.str("id")
        ?: if (season != null && episode != null) "$id:$season:$episode" else return@forEach
      videos.add(
        StremioVideo(
          id = videoId,
          title = obj.str("title") ?: obj.str("name") ?: videoId,
          season = season,
          episode = episode,
          released = obj.str("released"),
          thumbnail = obj.str("thumbnail"),
          overview = obj.str("overview") ?: obj.str("description"),
          runtime = obj.str("runtime") ?: obj.int("runtime")?.let { "$it min" },
        )
      )
    }
    return StremioMeta(
      preview = preview,
      runtime = metaObj.str("runtime") ?: metaObj.int("runtime")?.let { "$it min" },
      cast = parseCast(metaObj),
      director = parseNames(metaObj, "director"),
      // Duplicate episode ids from a sloppy addon crash the episode list.
      videos = videos.distinctBy { it.id },
      writer = parseNames(metaObj, "writer"),
      country = metaObj.str("country")
        ?: metaObj.strList("productionCountries").joinToString(", ").takeIf { it.isNotBlank() },
      language = metaObj.str("language")
        ?: metaObj.strList("languages").joinToString(", ").takeIf { it.isNotBlank() }
        ?: metaObj.str("originalLanguage"),
      released = metaObj.str("released") ?: metaObj.str("releaseDate"),
      awards = metaObj.str("awards"),
      trailerYtId = parseTrailerYtId(metaObj),
    )
  }

  /**
   * Fetches meta from every addon that declares the meta resource for this
   * item, in parallel, and merges the results.
   *
   * Stopping at the first addon that answers is wrong: a catalog/stream
   * addon often also declares meta but returns a preview-only object with
   * no episodes and no cast, while a real meta addon further down the list
   * has both. The richest answer wins as the base and any field it lacks
   * (videos, cast, director, ...) is filled from the other answers.
   * Returns null when no addon can serve meta for this item at all.
   */
  suspend fun fetchBestMeta(
    addons: List<StremioAddon>,
    type: String,
    id: String,
    preferredBaseUrl: String? = null,
    onPartial: ((StremioMeta) -> Unit)? = null,
  ): StremioMeta? {
    val candidates = addons
      .filter { it.manifest.hasResource("meta", type, id) }
      .sortedByDescending { it.baseUrl == preferredBaseUrl }
    if (candidates.isEmpty()) return null
    // Never wait for every addon: one hanging addon used to hold the
    // details page on "Loading details..." for its full retry budget
    // (3 attempts x 20s call timeout), even when another addon had
    // already answered with full meta. Take a rich answer as soon as
    // one lands (plus a short grace for the merge), cap the whole
    // fetch at 8s, and cancel whatever is still hanging. Every answer
    // that lands is merged and handed to onPartial at once, so the
    // details page shows real content immediately and only fills in
    // fields in the background instead of sitting on the spinner.
    fun isRich(meta: StremioMeta): Boolean =
      if (type == "series") {
        meta.videos.isNotEmpty()
      } else {
        !meta.preview.description.isNullOrBlank() &&
          (meta.cast.isNotEmpty() || meta.director.isNotEmpty())
      }
    val results = coroutineScope {
      val deferreds = candidates.map { addon ->
        async {
          try {
            fetchMeta(addon, type, id)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            null
          }
        }
      }
      val deadline = System.currentTimeMillis() + 8_000
      var richSince = 0L
      var emittedCount = 0
      while (deferreds.any { !it.isCompleted } &&
        System.currentTimeMillis() < deadline
      ) {
        val done = deferreds
          .filter { it.isCompleted && it.getCompletionExceptionOrNull() == null }
          .mapNotNull { it.await() }
        if (done.size > emittedCount) {
          emittedCount = done.size
          mergeMetaResults(done)?.let { onPartial?.invoke(it) }
        }
        if (done.any { isRich(it) }) {
          if (richSince == 0L) richSince = System.currentTimeMillis()
          // Short grace so a near-simultaneous answer can still fill
          // fields the rich one lacks, then stop waiting.
          if (System.currentTimeMillis() - richSince >= 700) break
        }
        delay(100)
      }
      deferreds.forEach { if (!it.isCompleted) it.cancel() }
      deferreds
        .filter { it.isCompleted && it.getCompletionExceptionOrNull() == null }
        .mapNotNull { it.await() }
    }
    return mergeMetaResults(results)
  }

  /** Richest answer as base, missing fields filled from the others. */
  private fun mergeMetaResults(results: List<StremioMeta>): StremioMeta? {
    if (results.isEmpty()) return null
    fun score(meta: StremioMeta): Int =
      (if (meta.videos.isNotEmpty()) 100 else 0) +
        (if (meta.cast.isNotEmpty()) 40 else 0) +
        (if (!meta.preview.description.isNullOrBlank()) 10 else 0) +
        (if (meta.director.isNotEmpty()) 5 else 0) +
        (if (!meta.preview.background.isNullOrBlank()) 2 else 0) +
        (if (!meta.preview.poster.isNullOrBlank()) 2 else 0)
    val primary = results.maxByOrNull { score(it) } ?: return null
    fun <T> firstNonEmpty(select: (StremioMeta) -> List<T>): List<T> =
      results.firstOrNull { select(it).isNotEmpty() }?.let(select) ?: emptyList()
    fun <T> firstNonNull(select: (StremioMeta) -> T?): T? =
      results.firstNotNullOfOrNull(select)
    val preview = primary.preview.copy(
      poster = primary.preview.poster
        ?: firstNonNull { it.preview.poster },
      background = primary.preview.background
        ?: firstNonNull { it.preview.background },
      logo = primary.preview.logo ?: firstNonNull { it.preview.logo },
      description = primary.preview.description
        ?: firstNonNull { it.preview.description },
      releaseInfo = primary.preview.releaseInfo
        ?: firstNonNull { it.preview.releaseInfo },
      imdbRating = primary.preview.imdbRating
        ?: firstNonNull { it.preview.imdbRating },
      genres = primary.preview.genres.ifEmpty { firstNonEmpty { it.preview.genres } },
    )
    return primary.copy(
      preview = preview,
      runtime = primary.runtime ?: firstNonNull { it.runtime },
      cast = mergeCast(results, primary),
      director = primary.director.ifEmpty { firstNonEmpty { it.director } },
      videos = primary.videos.ifEmpty { firstNonEmpty { it.videos } },
      writer = primary.writer.ifEmpty { firstNonEmpty { it.writer } },
      country = primary.country ?: firstNonNull { it.country },
      language = primary.language ?: firstNonNull { it.language },
      released = primary.released ?: firstNonNull { it.released },
      awards = primary.awards ?: firstNonNull { it.awards },
      trailerYtId = primary.trailerYtId ?: firstNonNull { it.trailerYtId },
    )
  }

  /**
   * The primary meta often wins on description/episodes while its cast is
   * names-only (Cinemeta), and another addon
   * returned the same people with photos. Keep the primary order, but
   * fill each member's missing photo/character from any other answer
   * with the exact same name.
   */
  private fun mergeCast(
    results: List<StremioMeta>,
    primary: StremioMeta,
  ): List<StremioCastMember> {
    val base = primary.cast.ifEmpty {
      results.maxByOrNull { it.cast.size }?.cast ?: emptyList()
    }
    if (base.isEmpty()) return base
    val byName = HashMap<String, StremioCastMember>()
    for (meta in results) {
      for (member in meta.cast) {
        val key = member.name.lowercase()
        val existing = byName[key]
        byName[key] = if (existing == null) member else existing.copy(
          character = existing.character ?: member.character,
          photo = existing.photo ?: member.photo,
        )
      }
    }
    return base.map { member ->
      val other = byName[member.name.lowercase()]
      member.copy(
        character = member.character ?: other?.character,
        photo = member.photo ?: other?.photo,
      )
    }
  }

  // Cast photos from IMDb's public suggestion endpoint, cached per
  // person for the session. Cinemeta gives names only; an exact-name
  // person match (nm id) supplies the photo. No key, no account.
  // Runs in the background from the details page and never blocks it:
  // any failure simply leaves the initial-letter placeholder.
  private val imdbPhotoCache = HashMap<String, String?>()

  suspend fun enrichCastWithImdb(meta: StremioMeta): StremioMeta {
    val missing = meta.cast.filter { it.photo.isNullOrBlank() }.take(20)
    if (missing.isEmpty()) return meta
    val photos = coroutineScope {
      val gate = Semaphore(5)
      missing.map { member ->
        async {
          gate.withPermit { member.name to fetchImdbPhoto(member.name) }
        }
      }.awaitAll().toMap()
    }
    if (photos.values.all { it == null }) return meta
    return meta.copy(
      cast = meta.cast.map { member ->
        val photo = photos[member.name] ?: return@map member
        member.copy(photo = member.photo ?: photo)
      },
    )
  }

  private suspend fun fetchImdbPhoto(name: String): String? {
    val key = normalizePersonName(name)
    if (key.isEmpty()) return null
    synchronized(imdbPhotoCache) {
      if (imdbPhotoCache.containsKey(key)) return imdbPhotoCache[key]
    }
    val photo = try {
      val query = URLEncoder.encode(name.trim().lowercase(), "UTF-8")
        .replace("+", "%20")
      val json = getJson(
        "https://v3.sg.media-imdb.com/suggestion/x/$query.json",
        maxAttempts = 1,
      )
      ((json["d"] as? JsonArray) ?: JsonArray(emptyList()))
        .mapNotNull { it as? JsonObject }
        .firstOrNull { obj ->
          (obj.str("id") ?: "").startsWith("nm") &&
            normalizePersonName(obj.str("l") ?: "") == key
        }
        ?.let { obj -> (obj["i"] as? JsonObject)?.str("imageUrl") }
        ?.let { url ->
          // Full-size originals can be megabytes; ask IMDb's image
          // CDN for a card-sized crop instead.
          if (url.contains("._V1_.jpg")) {
            url.replace("._V1_.jpg", "._V1_UX185_CR0,0,185,278_AL_.jpg")
          } else {
            url
          }
        }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      null
    }
    synchronized(imdbPhotoCache) { imdbPhotoCache[key] = photo }
    return photo
  }

  /** Lowercase, accents stripped, punctuation dropped: exact match only. */
  private fun normalizePersonName(name: String): String =
    java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
      .replace(Regex("\\p{Mn}+"), "")
      .lowercase()
      .replace(Regex("[^a-z0-9 ]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

  /** Relative profile paths from addons become full image URLs. */
  private fun normalizeCastPhoto(photo: String?): String? {
    val value = photo?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
      value.startsWith("http://", true) || value.startsWith("https://", true) -> value
      value.startsWith("//") -> "https:$value"
      value.startsWith("/") -> "https://image.tmdb.org/t/p/w185$value"
      else -> value
    }
  }

  /**
   * Cast arrives in several shapes depending on the addon: plain names, names with a parallel
   * castPhotos array, objects with name/character/photo, or a credits object. Parse all of them;
   * a member without a photo still shows with an initial-letter fallback in the UI.
   */
  private fun parseCast(metaObj: JsonObject): List<StremioCastMember> {
    val photos = metaObj.strList("castPhotos")
    val members = mutableListOf<StremioCastMember>()
    (metaObj["cast"] as? JsonArray)?.forEachIndexed { index, element ->
      when (element) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }?.let { name ->
          members.add(StremioCastMember(name = name, photo = normalizeCastPhoto(photos.getOrNull(index))))
        }
        is JsonObject -> {
          val name = element.str("name") ?: element.str("actor") ?: return@forEachIndexed
          members.add(
            StremioCastMember(
              name = name,
              character = element.str("character") ?: element.str("role"),
              photo = normalizeCastPhoto(
                element.str("photo") ?: element.str("profilePath")
                  ?: element.str("profile_path") ?: element.str("img")
                  ?: element.str("image") ?: photos.getOrNull(index),
              ),
            )
          )
        }
        else -> Unit
      }
    }
    if (members.isEmpty()) {
      val credits = metaObj["credits"] as? JsonObject
      (credits?.get("cast") as? JsonArray)?.forEach { element ->
        val obj = element as? JsonObject ?: return@forEach
        val name = obj.str("name") ?: return@forEach
        members.add(
          StremioCastMember(
            name = name,
            character = obj.str("character") ?: obj.str("role"),
            photo = normalizeCastPhoto(
              obj.str("photo") ?: obj.str("profilePath") ?: obj.str("profile_path")
                ?: obj.str("img") ?: obj.str("image"),
            ),
          )
        )
      }
    }
    return members.distinctBy { it.name.lowercase() }
  }

  /** Director/writer: plain names or objects with a name field. */
  private fun parseNames(metaObj: JsonObject, key: String): List<String> {
    val names = mutableListOf<String>()
    (metaObj[key] as? JsonArray)?.forEach { element ->
      when (element) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }?.let { names.add(it) }
        is JsonObject -> element.str("name")?.let { names.add(it) }
        else -> Unit
      }
    }
    metaObj.str(key)?.let { if (names.isEmpty()) names.add(it) }
    return names.distinct()
  }

  private fun parseTrailerYtId(metaObj: JsonObject): String? {
    (metaObj["trailerStreams"] as? JsonArray)?.forEach { element ->
      val obj = element as? JsonObject ?: return@forEach
      obj.str("ytId")?.let { return it }
    }
    val trailer = metaObj["trailer"]
    if (trailer is JsonObject) trailer.str("ytId")?.let { return it }
    return metaObj.str("trailerYtId")
  }

  // Short stream cache: leaving the streams screen and coming back
  // (or Details -> Streams -> back -> Streams) used to refetch every
  // addon from zero. Stream URLs can expire, so the TTL stays short
  // and Retry always bypasses it. Only non-empty answers are cached:
  // an empty answer may be a transient addon hiccup.
  private const val STREAM_CACHE_TTL_MS = 90_000L
  private const val STREAM_CACHE_CAP = 24
  private val streamCache =
    LinkedHashMap<String, Pair<List<StremioStream>, Long>>(16, 0.75f, true)

  // In-flight dedupe: the same addon+title asked twice at once (screen
  // re-entry, retry racing the first fetch) shares one request. The
  // shared request is cancelled when its last waiter leaves, so
  // leaving the screen still stops the network work.
  private class InFlightStreams(
    val deferred: kotlinx.coroutines.Deferred<List<StremioStream>>,
    var waiters: Int,
  )

  private val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val inFlightStreams = mutableMapOf<String, InFlightStreams>()

  suspend fun fetchStreams(
    addon: StremioAddon,
    type: String,
    id: String,
    forceRefresh: Boolean = false,
  ): List<StremioStream> {
    val key = "${addon.baseUrl}|$type|$id"
    if (!forceRefresh) {
      synchronized(streamCache) { streamCache[key] }?.let { (streams, fetchedAt) ->
        if (System.currentTimeMillis() - fetchedAt < STREAM_CACHE_TTL_MS) {
          return streams
        }
      }
    }
    val inFlight = synchronized(inFlightStreams) {
      val existing = inFlightStreams[key]
      if (existing != null && !existing.deferred.isCompleted) {
        existing.waiters += 1
        existing
      } else {
        val created = InFlightStreams(
          deferred = streamScope.async {
            val found = fetchStreamsUncached(addon, type, id)
            if (found.isNotEmpty()) {
              synchronized(streamCache) {
                streamCache[key] = found to System.currentTimeMillis()
                while (streamCache.size > STREAM_CACHE_CAP) {
                  val evict = streamCache.keys.firstOrNull() ?: break
                  streamCache.remove(evict)
                }
              }
            }
            found
          },
          waiters = 1,
        )
        inFlightStreams[key] = created
        created
      }
    }
    try {
      return inFlight.deferred.await()
    } finally {
      synchronized(inFlightStreams) {
        inFlight.waiters -= 1
        if (inFlight.waiters <= 0) {
          if (!inFlight.deferred.isCompleted) inFlight.deferred.cancel()
          if (inFlightStreams[key] === inFlight) inFlightStreams.remove(key)
        }
      }
    }
  }

  private suspend fun fetchStreamsUncached(addon: StremioAddon, type: String, id: String): List<StremioStream> {
    val url = addonUrl(
      addon.baseUrl,
      "/stream/${encodeSegment(type)}/${encodeSegment(id)}.json",
    )
    val root = getJson(url)
    val streams = (root["streams"] as? JsonArray) ?: return emptyList()
    // Cap a runaway addon: hundreds of links are already unusable,
    // and every extra row is main-thread sort/match work.
    return streams.take(500).mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val hints = obj["behaviorHints"] as? JsonObject
      val proxyHeaders = hints?.get("proxyHeaders") as? JsonObject
      val requestHeaders = (proxyHeaders?.get("request") as? JsonObject)?.let { req ->
        req.entries.mapNotNull { (key, value) ->
          (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap()
      } ?: emptyMap()
      StremioStream(
        url = obj.str("url"),
        ytId = obj.str("ytId"),
        // Only http(s) may leave the app; other schemes (intent://,
        // market://, file://, ...) from an addon are dropped here.
        externalUrl = obj.str("externalUrl")?.takeIf {
          it.startsWith("http://", true) || it.startsWith("https://", true)
        },
        infoHash = obj.str("infoHash"),
        name = obj.str("name"),
        title = obj.str("title"),
        description = obj.str("description"),
        addonName = addon.manifest.name,
        addonBaseUrl = addon.baseUrl,
        videoSizeBytes = hints?.long("videoSize"),
        requestHeaders = requestHeaders,
        filename = hints?.str("filename"),
      )
    }.distinctBy { streamDedupeKey(it) }
  }

  /**
   * Some addons put a direct video file in externalUrl instead of url.
   * Probe it (HEAD, redirects followed): a video content type, or a
   * download disposition / final path naming a video file, means mpv
   * can stream it in-app. An HTML page stays truly external.
   */
  suspend fun probeDirectVideo(url: String, headers: Map<String, String>): Boolean =
    withContext(Dispatchers.IO) {
      fun request(head: Boolean): Request {
        val builder = Request.Builder().url(url)
        headers.entries.take(20).forEach { (k, v) ->
          val key = k.trim()
          if (key.isNotEmpty() && key.none { it.isWhitespace() || it == ':' }) {
            builder.header(key, v.trim().replace("\r", "").replace("\n", ""))
          }
        }
        if (head) builder.head() else builder.header("Range", "bytes=0-0")
        return builder.build()
      }
      fun isVideo(contentType: String?, disposition: String?, finalUrl: String): Boolean {
        val type = contentType?.lowercase().orEmpty()
        if (type.startsWith("video/") || type.contains("mpegurl")) return true
        if (type.startsWith("text/html")) return false
        val name = (disposition ?: finalUrl).lowercase()
        return listOf(".mkv", ".mp4", ".webm", ".avi", ".mov", ".m4v", ".ts", ".m3u8")
          .any { name.contains(it) }
      }
      try {
        http.newCall(request(head = true)).execute().use { response ->
          if (response.code == 405 || response.code == 501) {
            http.newCall(request(head = false)).execute().use { ranged ->
              ranged.isSuccessful && isVideo(
                ranged.header("Content-Type"),
                ranged.header("Content-Disposition"),
                ranged.request.url.toString(),
              )
            }
          } else {
            response.isSuccessful && isVideo(
              response.header("Content-Type"),
              response.header("Content-Disposition"),
              response.request.url.toString(),
            )
          }
        }
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        false
      }
    }

  suspend fun fetchSubtitles(
    addon: StremioAddon,
    type: String,
    id: String,
  ): List<StremioSubtitle> {
    val url = addonUrl(
      addon.baseUrl,
      "/subtitles/${encodeSegment(type)}/${encodeSegment(id)}.json",
    )
    val root = getJson(url)
    val subtitles = (root["subtitles"] as? JsonArray) ?: return emptyList()
    return subtitles.mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val subUrl = obj.str("url") ?: return@mapNotNull null
      StremioSubtitle(
        id = obj.str("id") ?: subUrl,
        url = subUrl,
        lang = obj.str("lang"),
      )
    }
  }

  /**
   * Runs [block] for every addon in parallel; one failing addon never
   * blocks the rest. With [deadlineMs], answers that already landed
   * are kept and only the still-hanging addons are cancelled — a
   * whole-batch timeout used to throw away fast answers too (one slow
   * subtitle addon meant no subtitles at all).
   */
  suspend fun <T> forAddonsParallel(
    addons: List<StremioAddon>,
    deadlineMs: Long? = null,
    block: suspend (StremioAddon) -> List<T>,
  ): List<T> = coroutineScope {
    val deferreds = addons.map { addon ->
      async {
        try {
          block(addon)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          emptyList()
        }
      }
    }
    if (deadlineMs == null) {
      deferreds.awaitAll().flatten()
    } else {
      val deadline = System.currentTimeMillis() + deadlineMs
      while (deferreds.any { !it.isCompleted } &&
        System.currentTimeMillis() < deadline
      ) {
        delay(100)
      }
      deferreds.forEach { if (!it.isCompleted) it.cancel() }
      deferreds
        .filter { it.isCompleted && it.getCompletionExceptionOrNull() == null }
        .flatMap { it.await() }
    }
  }

  // ---- poster loading (no image library in the app; small memory cache) ----

  private val posterCache = object : LruCache<String, Bitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
  }

  // One in-flight load per URL, run in its own scope: a waiter being
  // cancelled (card scrolled away) must not kill the load for the other
  // waiters, and the load is cancelled only when its last waiter leaves.
  private class PosterLoad {
    val deferred = CompletableDeferred<Bitmap?>()
    var job: Job? = null
    var waiters = 0
  }

  private val posterInFlight = HashMap<String, PosterLoad>()
  private val posterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  // Cap parallel poster download+decode: a home screen can ask for
  // dozens at once, and uncapped parallel decode is a CPU heat spike.
  private val posterSemaphore = Semaphore(6)

  suspend fun loadPoster(url: String): Bitmap? {
    posterCache.get(url)?.let { return it }
    // The same poster is often on screen in CW, Library, and a catalog row
    // at once; without dedupe each card downloaded and decoded it in
    // parallel. First caller starts the load, the rest await it.
    val load = synchronized(posterInFlight) {
      val existing = posterInFlight[url]
      if (existing != null) {
        existing.waiters++
        existing
      } else {
        val created = PosterLoad()
        created.waiters = 1
        posterInFlight[url] = created
        created.job = posterScope.launch {
          try {
            val bitmap = posterSemaphore.withPermit { loadPosterUncached(url) }
            created.deferred.complete(bitmap)
          } catch (e: CancellationException) {
            // Last waiter left and cancelled the load: nobody is
            // waiting on the result any more.
            created.deferred.complete(null)
          } catch (e: Exception) {
            created.deferred.completeExceptionally(e)
          } finally {
            synchronized(posterInFlight) {
              if (posterInFlight[url] === created) posterInFlight.remove(url)
            }
          }
        }
        created
      }
    }
    try {
      return load.deferred.await()
    } finally {
      synchronized(posterInFlight) {
        load.waiters--
        if (load.waiters <= 0 && !load.deferred.isCompleted) {
          if (posterInFlight[url] === load) posterInFlight.remove(url)
          load.job?.cancel()
        }
      }
    }
  }

  private suspend fun loadPosterUncached(url: String): Bitmap? {
    posterCache.get(url)?.let { return it }
    return withContext(Dispatchers.IO) {
      try {
        val request = Request.Builder().url(url).build()
        val call = http.newCall(request)
        // Last waiter gone cancels the load job; that must reach the
        // socket instead of downloading a poster nobody will show.
        val cancellation = currentCoroutineContext()[Job]
          ?.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
          }
        try {
          call.execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body ?: return@use null
            // Streamed with a hard cap: one huge "poster" must not OOM.
            if (body.contentLength() > MAX_POSTER_BYTES) return@use null
            val bytes = readBytesCapped(body.byteStream(), MAX_POSTER_BYTES)
              ?: return@use null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 360) {
              sample *= 2
            }
            // Extreme aspect ratios (wide banners) keep sample=1 above;
            // cap the longest decoded side as well.
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample >
              MAX_POSTER_DIMENSION
            ) {
              sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (bitmap != null) posterCache.put(url, bitmap)
            bitmap
          }
        } finally {
          cancellation?.dispose()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        null
      }
    }
  }

  fun clearPosterCache() {
    posterCache.evictAll()
  }
}

private fun JsonObject.str(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.bool(key: String): Boolean? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.int(key: String): Int? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

private fun JsonObject.long(key: String): Long? =
  (this[key] as? JsonPrimitive)?.longOrNull
    ?: (this[key] as? JsonPrimitive)?.doubleOrNull?.toLong()
    ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.strList(key: String): List<String> =
  (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    ?: emptyList()

/** On-device store: addon list (with cached manifests) + recent searches. */
object StremioStore {
  private const val PREFS = "stream_stremio"
  private const val KEY_ADDONS = "addons_json"
  private const val KEY_RECENT_SEARCHES = "recent_searches"
  private const val KEY_CINEMETA_SEEDED = "cinemeta_seeded"
  private const val KEY_ADDON_STATUS = "addon_status"
  const val CINEMETA_BASE_URL = "https://v3-cinemeta.strem.io"
  const val CINEMETA_ID = "com.linvo.cinemeta"

  fun isBuiltIn(addon: StremioAddon): Boolean =
    addon.baseUrl == CINEMETA_BASE_URL || addon.manifest.id == CINEMETA_ID
  private const val MAX_RECENT_SEARCHES = 10

  private val _addons = MutableStateFlow<List<StremioAddon>>(emptyList())
  val addons: StateFlow<List<StremioAddon>> = _addons

  /** Last manifest check per addon base URL: (responded, epoch millis). */
  private val _addonStatus =
    MutableStateFlow<Map<String, Pair<Boolean, Long>>>(emptyMap())
  val addonStatus: StateFlow<Map<String, Pair<Boolean, Long>>> = _addonStatus

  private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
  val recentSearches: StateFlow<List<String>> = _recentSearches

  @Volatile
  private var loaded = false

  // A key stored with the wrong type (corrupt or from another build)
  // makes getString/getBoolean throw ClassCastException; clear that one
  // key and start it empty instead of crashing on every open.
  private fun prefsString(
    prefs: android.content.SharedPreferences,
    key: String,
  ): String? = try {
    prefs.getString(key, null)
  } catch (e: ClassCastException) {
    prefs.edit().remove(key).apply()
    null
  }

  fun ensureLoaded(context: Context) {
    if (loaded) return
    synchronized(this) {
      if (loaded) return
      try {
      val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      _recentSearches.value = prefsString(prefs, KEY_RECENT_SEARCHES)
        ?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?.distinctBy { it.lowercase() }
        ?: emptyList()
      _addonStatus.value = prefsString(prefs, KEY_ADDON_STATUS)
        ?.lines()?.mapNotNull { line ->
          val parts = line.split("\t")
          if (parts.size != 3) null
          else parts[0] to ((parts[1] == "1") to (parts[2].toLongOrNull() ?: 0L))
        }?.toMap() ?: emptyMap()
      val raw = prefsString(prefs, KEY_ADDONS)
      if (!raw.isNullOrBlank()) {
        try {
          val array = Json.parseToJsonElement(raw).jsonArray
          _addons.value = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val baseUrl = obj.str("baseUrl") ?: return@mapNotNull null
            val manifestJson = obj.str("manifestJson") ?: return@mapNotNull null
            val manifest = try {
              StremioClient.parseManifest(Json.parseToJsonElement(manifestJson).jsonObject)
            } catch (e: Exception) {
              null
            } ?: return@mapNotNull null
            StremioAddon(
              baseUrl = baseUrl,
              manifest = manifest,
              manifestJson = manifestJson,
              enabled = obj.bool("enabled") ?: true,
            )
          }.distinctBy { it.baseUrl }
        } catch (e: Exception) {
          _addons.value = emptyList()
        }
      }
      seedCinemetaOnce(context.applicationContext, prefs)
      } catch (e: Exception) {
        // Corrupt prefs must never crash the tab on every open; what
        // loaded so far stays, the rest starts empty.
      } finally {
        loaded = true
      }
    }
  }

  /**
   * Built-in Cinemeta: seeded once (fresh and existing installs), enabled,
   * at the top of the list. The flag is set before seeding so removing it
   * later never brings it back. A user-added Cinemeta is left untouched.
   * The embedded manifest keeps the entry usable offline; a background
   * refresh replaces it with the live manifest when the network allows.
   */
  private fun seedCinemetaOnce(
    context: Context,
    prefs: android.content.SharedPreferences,
  ) {
    val seeded = try {
      prefs.getBoolean(KEY_CINEMETA_SEEDED, false)
    } catch (e: ClassCastException) {
      prefs.edit().remove(KEY_CINEMETA_SEEDED).apply()
      false
    }
    if (seeded) return
    prefs.edit().putBoolean(KEY_CINEMETA_SEEDED, true).apply()
    if (_addons.value.any { isBuiltIn(it) }) return
    val manifest = try {
      StremioClient.parseManifest(
        Json.parseToJsonElement(CINEMETA_MANIFEST_JSON).jsonObject
      )
    } catch (e: Exception) {
      null
    } ?: return
    _addons.value = listOf(
      StremioAddon(
        baseUrl = CINEMETA_BASE_URL,
        manifest = manifest,
        manifestJson = CINEMETA_MANIFEST_JSON,
        enabled = true,
      )
    ) + _addons.value
    persist(context, _addons.value)
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val (liveManifest, liveJson) = StremioClient.fetchManifest(CINEMETA_BASE_URL)
        synchronized(this@StremioStore) {
          val current = _addons.value.toMutableList()
          val index = current.indexOfFirst { it.baseUrl == CINEMETA_BASE_URL }
          if (index >= 0) {
            current[index] = current[index].copy(
              manifest = liveManifest,
              manifestJson = liveJson,
            )
            _addons.value = current
            persist(context, current)
          }
        }
      } catch (e: Exception) {
        // Offline first open: embedded manifest stays, refresh fixes it later.
      }
    }
  }

  private const val CINEMETA_MANIFEST_JSON = """
    {"id":"com.linvo.cinemeta","version":"3.0.14",
     "description":"The official addon for movie and series catalogs",
     "name":"Cinemeta","resources":["catalog","meta","addon_catalog"],
     "types":["movie","series"],"idPrefixes":["tt"],
     "catalogs":[
       {"type":"movie","id":"top","name":"Popular",
        "extra":[{"name":"genre","options":["Action","Adventure","Animation",
          "Biography","Comedy","Crime","Documentary","Drama","Family","Fantasy",
          "History","Horror","Mystery","Romance","Sci-Fi","Sport","Thriller",
          "War","Western"]},{"name":"search"},{"name":"skip"}]},
       {"type":"series","id":"top","name":"Popular",
        "extra":[{"name":"genre","options":["Action","Adventure","Animation",
          "Biography","Comedy","Crime","Documentary","Drama","Family","Fantasy",
          "History","Horror","Mystery","Romance","Sci-Fi","Sport","Thriller",
          "War","Western","Reality-TV","Talk-Show","Game-Show"]},
          {"name":"search"},{"name":"skip"}]}]}
    """

  private fun persist(context: Context, snapshot: List<StremioAddon>) {
    val array = buildJsonArray {
      snapshot.forEach { addon ->
        add(
          buildJsonObject {
            put("baseUrl", addon.baseUrl)
            put("manifestJson", addon.manifestJson)
            put("enabled", addon.enabled)
          }
        )
      }
    }
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_ADDONS, array.toString())
      .apply()
  }

  fun addOrReplace(context: Context, addon: StremioAddon) {
    synchronized(this) {
      val current = _addons.value.toMutableList()
      val index = current.indexOfFirst { it.baseUrl == addon.baseUrl }
      if (index >= 0) {
        current[index] = addon.copy(enabled = current[index].enabled)
      } else {
        current.add(addon)
      }
      _addons.value = current
      persist(context, current)
    }
  }

  /**
   * Refresh completion: updates the addon only when it is still in the
   * list. An addon removed while its manifest was fetching must not be
   * resurrected by the late result. Returns false when it is gone.
   */
  fun updateIfPresent(context: Context, addon: StremioAddon): Boolean =
    synchronized(this) {
      val current = _addons.value.toMutableList()
      val index = current.indexOfFirst { it.baseUrl == addon.baseUrl }
      if (index < 0) {
        false
      } else {
        current[index] = addon.copy(enabled = current[index].enabled)
        _addons.value = current
        persist(context, current)
        true
      }
    }

  /**
   * Replaces the addon at [oldBaseUrl] with [addon] (the configured manifest
   * URL), keeping its position and enabled state. If the configured URL is
   * already in the list, that entry is refreshed and the old one removed.
   */
  fun replace(context: Context, oldBaseUrl: String, addon: StremioAddon): Boolean =
    synchronized(this) {
      val current = _addons.value.toMutableList()
      val oldIndex = current.indexOfFirst { it.baseUrl == oldBaseUrl }
      if (oldIndex < 0) {
        // Removed while configuring: do not resurrect it.
        false
      } else {
        val existingIndex = current.indexOfFirst { it.baseUrl == addon.baseUrl }
        if (existingIndex >= 0 && existingIndex != oldIndex) {
          current[existingIndex] = addon.copy(enabled = current[existingIndex].enabled)
          current.removeAt(oldIndex)
        } else {
          current[oldIndex] = addon.copy(enabled = current[oldIndex].enabled)
        }
        _addons.value = current
        persist(context, current)
        true
      }
    }

  fun recordStatus(context: Context, baseUrl: String, ok: Boolean) {
    synchronized(this) {
      val updated = _addonStatus.value +
        (baseUrl to (ok to System.currentTimeMillis()))
      _addonStatus.value = updated
      val raw = updated.entries.joinToString("\n") { (url, status) ->
        "$url\t${if (status.first) 1 else 0}\t${status.second}"
      }
      context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit().putString(KEY_ADDON_STATUS, raw).apply()
    }
  }

  fun setEnabled(context: Context, baseUrl: String, enabled: Boolean) {
    synchronized(this) {
      val updated = _addons.value.map {
        if (it.baseUrl == baseUrl) it.copy(enabled = enabled) else it
      }
      _addons.value = updated
      persist(context, updated)
    }
  }

  fun remove(context: Context, baseUrl: String) {
    synchronized(this) {
      val updated = _addons.value.filterNot { it.baseUrl == baseUrl }
      _addons.value = updated
      persist(context, updated)
    }
  }

  fun move(context: Context, baseUrl: String, direction: Int) {
    synchronized(this) {
      val current = _addons.value.toMutableList()
      val index = current.indexOfFirst { it.baseUrl == baseUrl }
      val target = index + direction
      if (index < 0 || target !in current.indices) return
      val item = current.removeAt(index)
      current.add(target, item)
      _addons.value = current
      persist(context, current)
    }
  }

  fun addRecentSearch(context: Context, query: String) {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return
    synchronized(this) {
      val updated = (listOf(trimmed) +
        _recentSearches.value.filterNot { it.equals(trimmed, ignoreCase = true) })
        .take(MAX_RECENT_SEARCHES)
      _recentSearches.value = updated
      persistRecentSearches(context, updated)
    }
  }

  fun clearRecentSearches(context: Context) {
    synchronized(this) {
      _recentSearches.value = emptyList()
      persistRecentSearches(context, emptyList())
    }
  }

  private fun persistRecentSearches(context: Context, snapshot: List<String>) {
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_RECENT_SEARCHES, snapshot.joinToString("\n"))
      .apply()
  }
}

/** Identity of one link from one addon, for dedupe and stable row keys. */
internal fun streamDedupeKey(stream: StremioStream): String =
  listOf(
    stream.addonBaseUrl,
    stream.url ?: stream.infoHash ?: stream.ytId ?: stream.externalUrl ?: "",
    stream.filename ?: stream.title ?: stream.name ?: "",
  ).joinToString("|")

/** Streams stay in addon order; playable HTTP streams always first. */
fun sortStreams(streams: List<StremioStream>): List<StremioStream> =
  streams.sortedByDescending { it.isPlayable }

// Compiled once: episodeMatch/qualityScore run per stream and the
// search regexes per result, recompiling them each call was main-thread
// work for no reason.
private val EPISODE_RANGE_REGEX =
  Regex("""(?i)\bS(\d{1,2})[\s._-]?E(\d{1,3})\s*[-~]\s*E?(\d{1,3})\b""")
private val EPISODE_SINGLE_REGEX = Regex("""(?i)\bS(\d{1,2})[\s._-]?E(\d{1,3})\b""")
private val EPISODE_CROSS_REGEX = Regex("""(?i)\b(\d{1,2})x(\d{1,3})\b""")
private val SEASON_ONLY_REGEX =
  Regex("""(?i)(?:\bS(\d{1,2})\b|\bseason[\s._-]?(\d{1,2})\b)""")
private val EPISODE_ONLY_REGEX = Regex("""(?i)\bepisode[\s._-]?(\d{1,3})\b""")
private val QUALITY_EXPLICIT_REGEX =
  Regex("""(?i)\b(2160|1440|1080|720|576|480|360)\s?p\b""")
private val QUALITY_BARE_REGEX = Regex("""(?i)\b(2160|1440|1080|720|576|480|360)\b""")
private val QUALITY_4K_REGEX = Regex("""(?i)\b(4k|uhd)\b""")
private val QUALITY_FHD_REGEX = Regex("""(?i)\bfhd\b""")
private val QUALITY_HD_REGEX = Regex("""(?i)\bhd\b""")
private val STREAM_MULTI_AUDIO_REGEX =
  Regex("""(?i)\bmulti[\s._-]?(?:audio|lang(?:uage)?)\b|(?-i:\bMULTi\b)""")
private val STREAM_DUAL_AUDIO_REGEX =
  Regex("""(?i)\bdual[\s._-]?audio\b""")
private val STREAM_LANGUAGE_NAME_REGEX = Regex(
  """(?i)\b(Hindi|English|Tamil|Telugu|Malayalam|Kannada|Bengali|Marathi|""" +
    """Punjabi|Gujarati|Urdu|Odia|Assamese|Korean|Japanese|Chinese|Spanish|""" +
    """French|German|Italian|Russian|Arabic|Portuguese|Turkish|Thai|""" +
    """Indonesian|Vietnamese)\b""",
)
// Uppercase scene codes only: lowercase "mar"/"ben"/"mal" are ordinary
// words and would false-positive in a description.
private val STREAM_LANGUAGE_CODE_REGEX = Regex(
  """\b(HIN|ENG|TAM|TEL|MAL|KAN|BEN|MAR|PAN|PUN|GUJ|URD|KOR|JPN|SPA|""" +
    """FRE|FRA|GER|DEU|ITA|RUS|ARA|POR)\b|\b(Hin|Eng)\b""",
)
private val STREAM_LANGUAGE_CODES = mapOf(
  "HIN" to "Hindi", "Hin" to "Hindi", "ENG" to "English", "Eng" to "English",
  "TAM" to "Tamil", "TEL" to "Telugu", "MAL" to "Malayalam",
  "KAN" to "Kannada", "BEN" to "Bengali", "MAR" to "Marathi",
  "PAN" to "Punjabi", "PUN" to "Punjabi", "GUJ" to "Gujarati",
  "URD" to "Urdu", "KOR" to "Korean", "JPN" to "Japanese",
  "SPA" to "Spanish", "FRE" to "French", "FRA" to "French",
  "GER" to "German", "DEU" to "German", "ITA" to "Italian",
  "RUS" to "Russian", "ARA" to "Arabic", "POR" to "Portuguese",
)
// "English subtitles" / "ESubs" describe subtitles, not the audio track.
private val STREAM_SUBTITLE_PHRASE_REGEX = Regex(
  """(?i)\b(?:with\s+)?(?:[a-z]+\s+)?(?:subtitles?|subs|esubs|msubs|subbed)\b""",
)
private val SEARCH_NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\p{M}\\u200C\\u200D]+")
private val SEARCH_SPACES_REGEX = Regex("\\s+")
private val SEARCH_YEAR_REGEX = Regex("\\d{4}")

/** How a stream relates to the episode that was asked for. */
internal enum class EpisodeMatch { MATCH, PACK, UNKNOWN, OTHER }

/** Season/episode from a stream id like "tt1234567:1:2", or null. */
internal fun requestedEpisode(id: String): Pair<Int, Int>? {
  val parts = id.split(":")
  if (parts.size < 3) return null
  val season = parts[parts.size - 2].toIntOrNull() ?: return null
  val episode = parts[parts.size - 1].toIntOrNull() ?: return null
  return season to episode
}

/**
 * Classifies a stream against the requested episode by the S01E02-style
 * markers in its filename/title. Some addons ignore the episode in the
 * request and return links for every episode; those land in OTHER and
 * the UI drops them. Season packs (whole season in one
 * file, or an episode range covering the request) stay visible as PACK.
 * Returns the match plus a short badge label when there is one.
 */
internal fun episodeMatch(
  stream: StremioStream,
  season: Int,
  episode: Int,
): Pair<EpisodeMatch, String?> {
  val text = listOf(stream.filename, stream.description, stream.title, stream.name)
    .filterNotNull().joinToString(" ")
  val ranges = EPISODE_RANGE_REGEX.findAll(text).map {
    Triple(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
  }.toList()
  val singles = (EPISODE_SINGLE_REGEX.findAll(text) +
    EPISODE_CROSS_REGEX.findAll(text)).map {
    it.groupValues[1].toInt() to it.groupValues[2].toInt()
  }.toList()
  if (singles.any { it.first == season && it.second == episode }) {
    return EpisodeMatch.MATCH to "S${season}E$episode"
  }
  if (ranges.any { it.first == season && episode in it.second..it.third }) {
    return EpisodeMatch.PACK to "Season pack"
  }
  if (singles.isNotEmpty() || ranges.isNotEmpty()) {
    return EpisodeMatch.OTHER to null
  }
  // Season-only marker (S01, Season 1, Complete Season) = season pack.
  SEASON_ONLY_REGEX.find(text)?.let { match ->
    val found = match.groupValues[1].toIntOrNull() ?: match.groupValues[2].toIntOrNull()
    if (found != null) {
      return if (found == season) {
        EpisodeMatch.PACK to "Season pack"
      } else {
        EpisodeMatch.OTHER to null
      }
    }
  }
  // Episode-only marker (Episode 2) with no season anywhere.
  EPISODE_ONLY_REGEX.find(text)?.let { match ->
    val found = match.groupValues[1].toInt()
    return if (found == episode) {
      EpisodeMatch.MATCH to "S${season}E$episode"
    } else {
      EpisodeMatch.OTHER to null
    }
  }
  return EpisodeMatch.UNKNOWN to null
}

/**
 * Real resolution of a stream. Explicit "1080p"-style tokens win, searched
 * in filename/description/title before the addon name, so a brand like
 * "4KHDHub 1080p" is 1080p, not 4K. Bare "4K"/"UHD" only counts as a whole
 * word when no explicit resolution exists anywhere.
 */
internal fun qualityScore(stream: StremioStream): Int {
  val fields = listOf(stream.filename, stream.description, stream.title, stream.name)
    .filterNotNull()
  for (field in fields) {
    QUALITY_EXPLICIT_REGEX.find(field)?.let { return it.groupValues[1].toInt() }
  }
  for (field in fields) {
    QUALITY_BARE_REGEX.find(field)?.let { return it.groupValues[1].toInt() }
  }
  val text = fields.joinToString(" ")
  return when {
    QUALITY_4K_REGEX.containsMatchIn(text) -> 2160
    QUALITY_FHD_REGEX.containsMatchIn(text) -> 1080
    QUALITY_HD_REGEX.containsMatchIn(text) -> 720
    else -> 0
  }
}

/**
 * Audio language label for a stream row, detected from the filename /
 * title / description / stream name addons send ("Hindi", "Dual Audio",
 * "Hindi + English", "Multi Audio"), or null when nothing is stated -
 * the row then shows no language instead of a guess. Subtitle mentions
 * ("English subtitles", "ESubs") are stripped first so they never pass
 * as the audio language.
 */
internal fun streamLanguageLabel(stream: StremioStream): String? {
  val text = listOf(stream.filename, stream.title, stream.description, stream.name)
    .filterNotNull().joinToString(" ")
    .replace(STREAM_SUBTITLE_PHRASE_REGEX, " ")
  if (text.isBlank()) return null
  if (STREAM_MULTI_AUDIO_REGEX.containsMatchIn(text)) return "Multi Audio"
  val found = linkedSetOf<String>()
  val hits = mutableListOf<Pair<Int, String>>()
  STREAM_LANGUAGE_NAME_REGEX.findAll(text).forEach { match ->
    val name = match.groupValues[1].lowercase(java.util.Locale.ROOT)
      .replaceFirstChar { it.uppercase(java.util.Locale.ROOT) }
    hits += match.range.first to name
  }
  STREAM_LANGUAGE_CODE_REGEX.findAll(text).forEach { match ->
    val code = match.groupValues[1].ifEmpty { match.groupValues[2] }
    STREAM_LANGUAGE_CODES[code]?.let { hits += match.range.first to it }
  }
  hits.sortedBy { it.first }.forEach { found += it.second }
  if (found.isNotEmpty()) return found.joinToString(" + ")
  if (STREAM_DUAL_AUDIO_REGEX.containsMatchIn(text)) return "Dual Audio"
  return null
}

fun formatBytes(bytes: Long): String {
  if (bytes <= 0) return ""
  val gb = bytes / (1024.0 * 1024 * 1024)
  if (gb >= 1.0) return String.format("%.2f GB", gb)
  val mb = bytes / (1024.0 * 1024)
  return String.format("%.0f MB", mb)
}

// ------------------------------------------------------------------ search relevance

private fun normalizeSearchText(text: String): String {
  val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
  // Strip combining marks only after a Latin base letter (e + accent
  // -> e). Indic marks (virama, anusvara, u-sign, ...) are part of the
  // word and must stay, or distinct titles collapse into one another.
  val stripped = buildString(decomposed.length) {
    var lastBase: Char? = null
    for (ch in decomposed) {
      val isMark =
        Character.getType(ch) == Character.NON_SPACING_MARK.toInt()
      if (isMark && lastBase != null && lastBase.code < 0x250) continue
      append(ch)
      if (!isMark) lastBase = ch
    }
  }
  return stripped
    .lowercase(java.util.Locale.ROOT)
    .replace("&", " and ")
    // Unicode letters/numbers/marks, not just a-z0-9: Devanagari and
    // other non-Latin titles/queries must survive normalization.
    // Marks (\p{M}) stay because Indic vowel signs are marks; dropping
    // them would split every word. ZWJ/ZWNJ keep conjuncts intact.
    .replace(SEARCH_NON_WORD_REGEX, " ")
    .trim()
    .replace(SEARCH_SPACES_REGEX, " ")
}

private fun searchTokens(text: String): List<String> =
  normalizeSearchText(text).split(" ").filter { it.isNotEmpty() }

private fun editDistanceAtMostOne(a: String, b: String): Boolean {
  if (kotlin.math.abs(a.length - b.length) > 1) return false
  var i = 0
  var j = 0
  var edits = 0
  while (i < a.length && j < b.length) {
    if (a[i] == b[j]) {
      i++
      j++
    } else {
      edits++
      if (edits > 1) return false
      when {
        a.length > b.length -> i++
        b.length > a.length -> j++
        else -> {
          i++
          j++
        }
      }
    }
  }
  if (i < a.length || j < b.length) edits++
  return edits <= 1
}

private fun tokenMatches(queryToken: String, titleToken: String): Boolean =
  titleToken == queryToken ||
    titleToken.startsWith(queryToken) ||
    (queryToken.startsWith(titleToken) && titleToken.length >= 3) ||
    (queryToken.length >= 5 && editDistanceAtMostOne(queryToken, titleToken))

/**
 * Relevance score of a search result for [query], or -1 when the title does
 * not match the query at all (irrelevant results are dropped, not shown).
 * Exact title first, then starts-with, phrase contains, then token matches
 * (every query word must match a title word, allowing prefix and one-letter
 * spelling differences; a year word may match the release year instead).
 */
fun searchRelevance(preview: StremioMetaPreview, query: String): Int {
  val normalizedQuery = normalizeSearchText(query)
  if (normalizedQuery.isEmpty()) return -1
  val title = normalizeSearchText(preview.name)
  if (title.isEmpty()) return -1
  if (title == normalizedQuery) return 100
  if (title.startsWith("$normalizedQuery ")) return 90
  if (title.contains(" $normalizedQuery ") || title.endsWith(" $normalizedQuery")) return 80
  val queryTokens = searchTokens(query)
  val titleTokens = searchTokens(preview.name)
  val year = preview.releaseInfo?.let { SEARCH_YEAR_REGEX.find(it)?.value }
  val matched = queryTokens.count { queryToken ->
    titleTokens.any { tokenMatches(queryToken, it) } ||
      (year != null && queryToken == year)
  }
  if (matched == 0) return -1
  // Every word must match, except that one unmatched word is tolerated in
  // longer queries (e.g. an extra word the addon title does not carry).
  val required = if (queryTokens.size >= 4) queryTokens.size - 1 else queryTokens.size
  if (matched < required) return -1
  val prefixMatches = queryTokens.count { queryToken ->
    titleTokens.any { it.startsWith(queryToken) }
  }
  return 50 + (matched * 20 / queryTokens.size) +
    if (prefixMatches == queryTokens.size) 10 else 0
}

private fun previewYear(preview: StremioMetaPreview): String? =
  preview.releaseInfo?.let { SEARCH_YEAR_REGEX.find(it)?.value }

private fun previewQuality(preview: StremioMetaPreview): Int =
  (if (!preview.poster.isNullOrBlank()) 2 else 0) +
    (if (!preview.imdbRating.isNullOrBlank()) 1 else 0) +
    (if (!preview.description.isNullOrBlank()) 1 else 0)

/**
 * Filters irrelevant results, removes duplicates of the same movie/series
 * coming from different addons (same type+id, or same normalized title+year),
 * and sorts by relevance, then rating.
 */
fun rankSearchResults(
  results: List<StremioMetaPreview>,
  query: String,
): List<StremioMetaPreview> {
  val scored = results
    .map { it to searchRelevance(it, query) }
    .filter { it.second >= 0 }
  val bestByKey = linkedMapOf<String, Pair<StremioMetaPreview, Int>>()
  for ((preview, score) in scored) {
    val year = previewYear(preview)
    val key = if (year != null) {
      "${preview.type}|${normalizeSearchText(preview.name)}|$year"
    } else {
      "${preview.type}|${preview.id}"
    }
    val existing = bestByKey[key]
    if (existing == null ||
      previewQuality(preview) > previewQuality(existing.first) ||
      (previewQuality(preview) == previewQuality(existing.first) && score > existing.second)
    ) {
      bestByKey[key] = preview to score
    }
  }
  // Same id under different title spellings also counts as one result.
  val seenIds = mutableSetOf<String>()
  val deduped = bestByKey.values.filter { (preview, _) ->
    seenIds.add("${preview.type}|${preview.id}")
  }
  return deduped
    .sortedWith(
      compareByDescending<Pair<StremioMetaPreview, Int>> { it.second }
        .thenByDescending { it.first.imdbRating?.toDoubleOrNull() ?: 0.0 }
        .thenBy { it.first.name.lowercase() }
    )
    .map { it.first }
}
