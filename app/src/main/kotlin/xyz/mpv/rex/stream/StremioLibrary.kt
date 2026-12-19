package xyz.mpv.rex.stream

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * On-device StreaM library data: Continue Watching, Library (bookmarks),
 * watched marks, hidden catalogs and the subtitle language preference.
 * Everything persists in SharedPreferences and survives restarts.
 *
 * Playback progress itself lives in the player's playback-state database,
 * keyed by the stable identity from [streamIdentity]; Continue Watching
 * entries only remember what was played (title/poster/episode/stream URL)
 * so the row can be rebuilt and resumed.
 */

/** Stable player identity for a StreaM title/episode, across stream URLs. */
fun streamIdentity(type: String, id: String): String = "stream_${type}_$id"

data class ContinueWatchingItem(
  /** Meta id of the movie/series (details page identity). */
  val metaId: String,
  val type: String,
  /** Video id actually played: episode id for series, meta id for movies. */
  val videoId: String,
  val title: String,
  val episodeLabel: String?,
  val poster: String?,
  val background: String?,
  val streamUrl: String?,
  val streamName: String?,
  val requestHeaders: Map<String, String> = emptyMap(),
  val addonBaseUrl: String,
  val addonName: String,
  val updatedAt: Long,
) {
  val identity: String get() = streamIdentity(type, videoId)
  val key: String get() = "$type|$videoId"
}

fun StremioMetaPreview.toContinueItem(
  videoId: String,
  title: String,
  episodeLabel: String?,
  streamUrl: String?,
  streamName: String?,
  requestHeaders: Map<String, String> = emptyMap(),
): ContinueWatchingItem = ContinueWatchingItem(
  metaId = id,
  type = type,
  videoId = videoId,
  title = title,
  episodeLabel = episodeLabel,
  poster = poster,
  background = background,
  streamUrl = streamUrl,
  streamName = streamName,
  requestHeaders = requestHeaders,
  addonBaseUrl = addonBaseUrl,
  addonName = addonName,
  updatedAt = System.currentTimeMillis(),
)

/**
 * The last stream link actually played for one StreaM title/episode.
 * Kept separately from Continue Watching so removing a CW card (or the
 * CW row trimming old entries) does not forget the link: reopening the
 * title resumes the same link at the saved position. StreaM links only;
 * local files and Telegram keep their own identity/resume handling.
 */
data class LastUsedStream(
  val url: String,
  val requestHeaders: Map<String, String> = emptyMap(),
  val addonName: String = "",
  val addonBaseUrl: String = "",
  val streamName: String? = null,
  val streamTitle: String? = null,
  val filename: String? = null,
  val quality: Int = 0,
  val videoSizeBytes: Long? = null,
  val updatedAt: Long = 0L,
) {
  fun toStream(): StremioStream = StremioStream(
    url = url, ytId = null, externalUrl = null, infoHash = null,
    name = streamName, title = streamTitle, description = null,
    addonName = addonName, addonBaseUrl = addonBaseUrl,
    videoSizeBytes = videoSizeBytes,
    requestHeaders = requestHeaders, filename = filename,
  )
}

fun lastUsedKey(type: String, videoId: String): String = "$type|$videoId"

/**
 * How strongly [stream] matches the remembered last-used link.
 * Exact URL wins outright. When the host rotated the URL (expiry
 * token), the same addon serving the same stream title (which carries
 * the host tag, e.g. [FSL] vs [PixelDrain]), else the same filename on
 * the same host, else name+size, still counts so the badge survives
 * link refreshes. A bare filename/name+size match scores low: mirrors
 * of one file on different hosts share both.
 */
fun lastUsedMatchScore(stream: StremioStream, last: LastUsedStream?): Int {
  if (last == null || !stream.isPlayable) return 0
  if (stream.url == last.url) return 100
  // Same display name is not identity: two addons can share a name.
  if (last.addonBaseUrl.isNotBlank() && stream.addonBaseUrl.isNotBlank()) {
    if (stream.addonBaseUrl != last.addonBaseUrl) return 0
  } else if (last.addonName.isBlank() || stream.addonName != last.addonName) {
    return 0
  }
  fun hostOf(url: String?): String? = try {
    java.net.URI(url).host?.lowercase()
  } catch (e: Exception) {
    null
  }
  val sameHost = hostOf(stream.url) != null && hostOf(stream.url) == hostOf(last.url)
  var score = 0
  if (!last.streamTitle.isNullOrBlank() && stream.displayTitle == last.streamTitle) {
    score = maxOf(score, 80)
  }
  if (!last.filename.isNullOrBlank() && stream.filename == last.filename) {
    score = maxOf(score, if (sameHost) 70 else 40)
  }
  if (!last.streamName.isNullOrBlank() &&
    stream.displayName == last.streamName &&
    last.videoSizeBytes != null && last.videoSizeBytes > 0 &&
    stream.videoSizeBytes == last.videoSizeBytes &&
    (last.quality == 0 || qualityScore(stream) == last.quality)
  ) {
    score = maxOf(score, if (sameHost) 30 else 20)
  }
  return score
}

/**
 * The single stream to mark as last used, or null. Only one link was
 * played, so only one may look selected: the best match wins, and an
 * ambiguous tie between different URLs (same file mirrored on several
 * hosts, nothing telling them apart) marks none instead of all.
 */
fun findLastUsedStream(
  streams: List<StremioStream>,
  last: LastUsedStream?,
): StremioStream? {
  if (last == null) return null
  val scored = streams.map { it to lastUsedMatchScore(it, last) }
    .filter { it.second > 0 }
  val best = scored.maxOfOrNull { it.second } ?: return null
  val winners = scored.filter { it.second == best }.map { it.first }
  if (winners.size == 1) return winners.first()
  // Duplicate entries of the very same URL are the same link.
  return if (winners.distinctBy { it.url }.size == 1) winners.first() else null
}

/** "12:34" / "1:02:03" for resume labels. */
fun formatResumePosition(seconds: Int): String {
  val s = seconds.coerceAtLeast(0)
  val h = s / 3600
  val m = (s % 3600) / 60
  val sec = s % 60
  return if (h > 0) {
    "%d:%02d:%02d".format(h, m, sec)
  } else {
    "%d:%02d".format(m, sec)
  }
}

fun ContinueWatchingItem.toPreview(): StremioMetaPreview = StremioMetaPreview(
  id = metaId,
  type = type,
  name = title.replace(EPISODE_SUFFIX_REGEX, "").ifBlank { title },
  poster = poster,
  background = background,
  logo = null,
  description = null,
  releaseInfo = null,
  imdbRating = null,
  genres = emptyList(),
  addonBaseUrl = addonBaseUrl,
  addonName = addonName,
)

private val EPISODE_SUFFIX_REGEX = Regex(" S\\d+E\\d+.*$")
private val LANGUAGE_TOKEN_REGEX = Regex("[^\\p{L}]+")

/** Subtitle languages offered in StreaM settings (code to display name). */
val SUBTITLE_LANGUAGES: List<Pair<String, String>> = listOf(
  "" to "No preference",
  "hin" to "Hindi",
  "eng" to "English",
  "urd" to "Urdu",
  "ben" to "Bengali",
  "tam" to "Tamil",
  "tel" to "Telugu",
  "mal" to "Malayalam",
  "kan" to "Kannada",
  "pan" to "Punjabi",
  "ara" to "Arabic",
  "spa" to "Spanish",
  "fra" to "French",
  "deu" to "German",
  "por" to "Portuguese",
  "rus" to "Russian",
  "jpn" to "Japanese",
  "kor" to "Korean",
  "zho" to "Chinese",
)

private val LANGUAGE_ALIASES: Map<String, Set<String>> = mapOf(
  "hin" to setOf("hin", "hi", "hindi"),
  "eng" to setOf("eng", "en", "english"),
  "urd" to setOf("urd", "ur", "urdu"),
  "ben" to setOf("ben", "bn", "bengali", "bangla"),
  "tam" to setOf("tam", "ta", "tamil"),
  "tel" to setOf("tel", "te", "telugu"),
  "mal" to setOf("mal", "ml", "malayalam"),
  "kan" to setOf("kan", "kn", "kannada"),
  "pan" to setOf("pan", "pa", "punjabi"),
  "ara" to setOf("ara", "ar", "arabic"),
  "spa" to setOf("spa", "es", "spanish"),
  "fra" to setOf("fra", "fre", "fr", "french"),
  "deu" to setOf("deu", "ger", "de", "german"),
  "por" to setOf("por", "pt", "portuguese"),
  "rus" to setOf("rus", "ru", "russian"),
  "jpn" to setOf("jpn", "ja", "japanese"),
  "kor" to setOf("kor", "ko", "korean"),
  "zho" to setOf("zho", "chi", "zh", "chinese"),
)

/**
 * True when a subtitle addon's lang tag matches the preferred language.
 * Tags arrive in many shapes - "hi", "hin", "hi-IN", "Hindi (hi)",
 * "English [SDH]", "en_US" - so every word/code token in the tag is
 * checked against the aliases, not just the whole string.
 */
fun subtitleMatchesLanguage(lang: String?, preferredCode: String): Boolean {
  if (preferredCode.isBlank() || lang.isNullOrBlank()) return false
  val aliases = LANGUAGE_ALIASES[preferredCode] ?: setOf(preferredCode)
  val tokens = lang.lowercase(java.util.Locale.ROOT)
    .split(LANGUAGE_TOKEN_REGEX)
    .filter { it.isNotEmpty() }
  return tokens.any { it in aliases }
}

/**
 * Normalizes a language token from the main app's preferred-languages
 * preference ("hi", "Hindi", "hin") to the chip code used here
 * ("hin"). Unknown tokens pass through lowercased.
 */
fun normalizeSubtitleLanguageCode(raw: String): String {
  val token = raw.trim().lowercase(java.util.Locale.ROOT)
  if (token.isEmpty()) return ""
  return LANGUAGE_ALIASES.entries.firstOrNull { token in it.value }?.key ?: token
}

/** Preferred-language subtitles first, the rest in addon order. */
fun orderSubtitles(
  subtitles: List<StremioSubtitle>,
  preferredCode: String,
): List<StremioSubtitle> {
  if (preferredCode.isBlank()) return subtitles
  val (preferred, rest) = subtitles.partition {
    subtitleMatchesLanguage(it.lang, preferredCode)
  }
  return preferred + rest
}

object StreamLibraryStore {
  private const val PREFS = "stream_stremio"
  private const val KEY_CONTINUE = "continue_watching_json"
  private const val KEY_REMOVED_CONTINUE = "continue_watching_removed"
  private const val KEY_LIBRARY = "library_json"
  private const val KEY_WATCHED = "watched_keys"
  private const val KEY_MANUAL_UNWATCHED = "manual_unwatched_keys"
  private const val KEY_HIDDEN_CATALOGS = "hidden_catalogs"
  private const val KEY_CATALOG_ORDER = "catalog_order"
  private const val KEY_SUBTITLE_LANG = "subtitle_language"
  private const val KEY_TMDB_API_KEY = "tmdb_api_key"
  private const val KEY_LAST_USED = "last_used_streams_json"
  private const val MAX_LAST_USED = 300
  private const val MAX_CONTINUE = 100

  private val _continueWatching = MutableStateFlow<List<ContinueWatchingItem>>(emptyList())
  val continueWatching: StateFlow<List<ContinueWatchingItem>> = _continueWatching

  /** Keys the user removed from Continue Watching; history backfill must
   *  not resurrect them. Playing the title again clears its key. */
  private var removedContinueKeys: Set<String> = emptySet()

  /** Last played stream link per title/episode, keyed by [lastUsedKey]. */
  private val _lastUsedStreams =
    MutableStateFlow<Map<String, LastUsedStream>>(emptyMap())
  val lastUsedStreams: StateFlow<Map<String, LastUsedStream>> = _lastUsedStreams

  private val _library = MutableStateFlow<List<StremioMetaPreview>>(emptyList())
  val library: StateFlow<List<StremioMetaPreview>> = _library

  private val _watched = MutableStateFlow<Set<String>>(emptySet())
  val watched: StateFlow<Set<String>> = _watched

  /**
   * Keys the user explicitly marked unwatched. The auto-watched effect
   * (finished playback) must not re-mark these; only a manual mark
   * watched clears the override.
   */
  private var manualUnwatched: Set<String> = emptySet()

  private val _hiddenCatalogs = MutableStateFlow<Set<String>>(emptySet())
  val hiddenCatalogs: StateFlow<Set<String>> = _hiddenCatalogs

  /**
   * User-chosen catalog row order as [catalogKey]s, front first. Catalogs
   * missing from this list (new addon, manifest change) sort after the
   * listed ones in their natural addon/manifest order; keys for removed
   * catalogs are ignored and dropped on the next move.
   */
  private val _catalogOrder = MutableStateFlow<List<String>>(emptyList())
  val catalogOrder: StateFlow<List<String>> = _catalogOrder

  private val _subtitleLanguage = MutableStateFlow("")
  val subtitleLanguage: StateFlow<String> = _subtitleLanguage

  /** User's own TMDB API key for cast photos; empty = feature off. */
  private val _tmdbApiKey = MutableStateFlow("")
  val tmdbApiKey: StateFlow<String> = _tmdbApiKey

  @Volatile
  private var loaded = false

  fun catalogKey(addonBaseUrl: String, catalog: StremioCatalogDef): String =
    "$addonBaseUrl|${catalog.type}|${catalog.id}"

  fun watchedKey(type: String, id: String): String = "$type|$id"

  // A key stored with the wrong type makes getString/getStringSet throw
  // ClassCastException; clear that one key and start it empty instead
  // of crashing on every open.
  private fun prefsString(
    prefs: android.content.SharedPreferences,
    key: String,
  ): String? = try {
    prefs.getString(key, null)
  } catch (e: ClassCastException) {
    prefs.edit().remove(key).apply()
    null
  }

  private fun prefsStringSet(
    prefs: android.content.SharedPreferences,
    key: String,
  ): Set<String> = try {
    prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()
  } catch (e: ClassCastException) {
    prefs.edit().remove(key).apply()
    emptySet()
  }

  fun ensureLoaded(context: Context) {
    if (loaded) return
    synchronized(this) {
      if (loaded) return
      try {
      val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      _subtitleLanguage.value = prefsString(prefs, KEY_SUBTITLE_LANG) ?: ""
      _tmdbApiKey.value = prefsString(prefs, KEY_TMDB_API_KEY) ?: ""
      _watched.value = prefsStringSet(prefs, KEY_WATCHED)
      manualUnwatched = prefsStringSet(prefs, KEY_MANUAL_UNWATCHED)
      _hiddenCatalogs.value = prefsStringSet(prefs, KEY_HIDDEN_CATALOGS)
      _catalogOrder.value = parseCatalogOrder(prefsString(prefs, KEY_CATALOG_ORDER))
      _continueWatching.value = parseContinue(prefsString(prefs, KEY_CONTINUE))
      _lastUsedStreams.value = parseLastUsed(prefsString(prefs, KEY_LAST_USED))
      // Titles played before last-used links were stored separately only
      // have their link on the Continue Watching entry; adopt those so
      // resume works immediately after updating.
      val adopted = _continueWatching.value.mapNotNull { item ->
        val url = item.streamUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (item.key in _lastUsedStreams.value) return@mapNotNull null
        item.key to LastUsedStream(
          url = url,
          requestHeaders = item.requestHeaders,
          streamName = item.streamName,
          updatedAt = item.updatedAt,
        )
      }
      if (adopted.isNotEmpty()) {
        val updated = _lastUsedStreams.value + adopted
        _lastUsedStreams.value = updated
        persistLastUsed(context, updated)
      }
      removedContinueKeys = prefsStringSet(prefs, KEY_REMOVED_CONTINUE)
      _library.value = parseLibrary(prefsString(prefs, KEY_LIBRARY))
      } catch (e: Exception) {
        // Corrupt prefs must never crash the tab on every open; what
        // loaded so far stays, the rest starts empty.
      } finally {
        loaded = true
      }
    }
  }

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  // ---------------------------------------------------------- continue watching

  fun recordPlayed(context: Context, item: ContinueWatchingItem) {
    ensureLoaded(context)
    synchronized(this) {
      if (item.key in removedContinueKeys) {
        removedContinueKeys = removedContinueKeys - item.key
        prefs(context).edit()
          .putStringSet(KEY_REMOVED_CONTINUE, removedContinueKeys).apply()
      }
      val updated = (listOf(item) +
        _continueWatching.value.filterNot { it.key == item.key })
        .sortedByDescending { it.updatedAt }
        .take(MAX_CONTINUE)
      _continueWatching.value = updated
      persistContinue(context, updated)
    }
  }

  fun removeContinue(context: Context, item: ContinueWatchingItem) {
    ensureLoaded(context)
    synchronized(this) {
      val updated = _continueWatching.value.filterNot { it.key == item.key }
      _continueWatching.value = updated
      removedContinueKeys = removedContinueKeys + item.key
      prefs(context).edit()
        .putStringSet(KEY_REMOVED_CONTINUE, removedContinueKeys).apply()
      persistContinue(context, updated)
    }
  }

  /**
   * Adds played titles recovered from history (e.g. played before Continue
   * Watching existed, or removed when finished by older builds) without
   * duplicating existing entries or resurrecting user-removed ones.
   */
  fun backfillContinue(context: Context, items: List<ContinueWatchingItem>) {
    ensureLoaded(context)
    synchronized(this) {
      val existing = _continueWatching.value.map { it.key }.toSet()
      val fresh = items
        .filterNot { it.key in existing || it.key in removedContinueKeys }
        .distinctBy { it.key }
      if (fresh.isEmpty()) return
      val updated = (_continueWatching.value + fresh)
        .sortedByDescending { it.updatedAt }
        .take(MAX_CONTINUE)
      _continueWatching.value = updated
      persistContinue(context, updated)
    }
  }

  private fun persistContinue(
    context: Context,
    snapshot: List<ContinueWatchingItem>,
  ) {
    val array = buildJsonArray {
      snapshot.forEach { item ->
        add(
          buildJsonObject {
            put("metaId", item.metaId)
            put("type", item.type)
            put("videoId", item.videoId)
            put("title", item.title)
            item.episodeLabel?.let { put("episodeLabel", it) }
            item.poster?.let { put("poster", it) }
            item.background?.let { put("background", it) }
            item.streamUrl?.let { put("streamUrl", it) }
            item.streamName?.let { put("streamName", it) }
            if (item.requestHeaders.isNotEmpty()) {
              put("requestHeaders", buildJsonObject {
                item.requestHeaders.forEach { (k, v) -> put(k, v) }
              })
            }
            put("addonBaseUrl", item.addonBaseUrl)
            put("addonName", item.addonName)
            put("updatedAt", item.updatedAt)
          }
        )
      }
    }
    prefs(context).edit().putString(KEY_CONTINUE, array.toString()).apply()
  }

  private fun parseContinue(raw: String?): List<ContinueWatchingItem> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        ContinueWatchingItem(
          metaId = obj.text("metaId") ?: return@mapNotNull null,
          type = obj.text("type") ?: return@mapNotNull null,
          videoId = obj.text("videoId") ?: return@mapNotNull null,
          title = obj.text("title") ?: return@mapNotNull null,
          episodeLabel = obj.text("episodeLabel"),
          poster = obj.text("poster"),
          background = obj.text("background"),
          streamUrl = obj.text("streamUrl"),
          streamName = obj.text("streamName"),
          requestHeaders = (obj["requestHeaders"] as? JsonObject)
            ?.entries?.mapNotNull { (k, v) ->
              (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
            }?.toMap() ?: emptyMap(),
          addonBaseUrl = obj.text("addonBaseUrl") ?: "",
          addonName = obj.text("addonName") ?: "",
          updatedAt = (obj["updatedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
      }.distinctBy { it.key }.sortedByDescending { it.updatedAt }
    } catch (e: Exception) {
      emptyList()
    }
  }

  // ---------------------------------------------------------- last used link

  fun lastUsedFor(type: String, videoId: String): LastUsedStream? =
    _lastUsedStreams.value[lastUsedKey(type, videoId)]

  /** Remembers [stream] as the last used link for this title/episode. */
  fun recordLastUsed(context: Context, type: String, videoId: String, stream: StremioStream) {
    val url = stream.url?.takeIf { it.isNotBlank() } ?: return
    ensureLoaded(context)
    val entry = LastUsedStream(
      url = url,
      requestHeaders = stream.requestHeaders,
      addonName = stream.addonName,
      addonBaseUrl = stream.addonBaseUrl,
      streamName = stream.displayName,
      streamTitle = stream.displayTitle,
      filename = stream.filename,
      quality = qualityScore(stream),
      videoSizeBytes = stream.videoSizeBytes,
      updatedAt = System.currentTimeMillis(),
    )
    synchronized(this) {
      val updated = (_lastUsedStreams.value + (lastUsedKey(type, videoId) to entry))
        .entries.sortedByDescending { it.value.updatedAt }
        .take(MAX_LAST_USED)
        .associate { it.key to it.value }
      _lastUsedStreams.value = updated
      persistLastUsed(context, updated)
    }
  }

  private fun persistLastUsed(
    context: Context,
    snapshot: Map<String, LastUsedStream>,
  ) {
    val array = buildJsonArray {
      snapshot.forEach { (key, last) ->
        add(
          buildJsonObject {
            put("key", key)
            put("url", last.url)
            if (last.requestHeaders.isNotEmpty()) {
              put("requestHeaders", buildJsonObject {
                last.requestHeaders.forEach { (k, v) -> put(k, v) }
              })
            }
            put("addonName", last.addonName)
            if (last.addonBaseUrl.isNotBlank()) put("addonBaseUrl", last.addonBaseUrl)
            last.streamName?.let { put("streamName", it) }
            last.streamTitle?.let { put("streamTitle", it) }
            last.filename?.let { put("filename", it) }
            put("quality", last.quality)
            last.videoSizeBytes?.let { put("videoSizeBytes", it) }
            put("updatedAt", last.updatedAt)
          }
        )
      }
    }
    prefs(context).edit().putString(KEY_LAST_USED, array.toString()).apply()
  }

  private fun parseLastUsed(raw: String?): Map<String, LastUsedStream> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
      Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val key = obj.text("key") ?: return@mapNotNull null
        val url = obj.text("url") ?: return@mapNotNull null
        key to LastUsedStream(
          url = url,
          requestHeaders = (obj["requestHeaders"] as? JsonObject)
            ?.entries?.mapNotNull { (k, v) ->
              (v as? JsonPrimitive)?.contentOrNull?.let { k to it }
            }?.toMap() ?: emptyMap(),
          addonName = obj.text("addonName") ?: "",
          addonBaseUrl = obj.text("addonBaseUrl") ?: "",
          streamName = obj.text("streamName"),
          streamTitle = obj.text("streamTitle"),
          filename = obj.text("filename"),
          quality = (obj["quality"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0,
          videoSizeBytes =
            (obj["videoSizeBytes"] as? JsonPrimitive)?.longOrNull,
          updatedAt = (obj["updatedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
      }.toMap()
    } catch (e: Exception) {
      emptyMap()
    }
  }

  // ---------------------------------------------------------- library

  fun isInLibrary(preview: StremioMetaPreview): Boolean =
    _library.value.any { it.type == preview.type && it.id == preview.id }

  fun toggleLibrary(context: Context, preview: StremioMetaPreview): Boolean {
    ensureLoaded(context)
    synchronized(this) {
      val exists = isInLibrary(preview)
      val updated = if (exists) {
        _library.value.filterNot { it.type == preview.type && it.id == preview.id }
      } else {
        listOf(preview) + _library.value
      }
      _library.value = updated
      persistLibrary(context, updated)
      return !exists
    }
  }

  fun removeFromLibrary(context: Context, preview: StremioMetaPreview) {
    ensureLoaded(context)
    synchronized(this) {
      val updated =
        _library.value.filterNot { it.type == preview.type && it.id == preview.id }
      _library.value = updated
      persistLibrary(context, updated)
    }
  }

  private fun persistLibrary(
    context: Context,
    snapshot: List<StremioMetaPreview>,
  ) {
    val array = buildJsonArray {
      snapshot.forEach { preview ->
        add(
          buildJsonObject {
            put("id", preview.id)
            put("type", preview.type)
            put("name", preview.name)
            preview.poster?.let { put("poster", it) }
            preview.background?.let { put("background", it) }
            preview.logo?.let { put("logo", it) }
            preview.description?.let { put("description", it) }
            preview.releaseInfo?.let { put("releaseInfo", it) }
            preview.imdbRating?.let { put("imdbRating", it) }
            put("genres", buildJsonArray { preview.genres.forEach { add(JsonPrimitive(it)) } })
            put("addonBaseUrl", preview.addonBaseUrl)
            put("addonName", preview.addonName)
          }
        )
      }
    }
    prefs(context).edit().putString(KEY_LIBRARY, array.toString()).apply()
  }

  private fun parseLibrary(raw: String?): List<StremioMetaPreview> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        StremioMetaPreview(
          id = obj.text("id") ?: return@mapNotNull null,
          type = obj.text("type") ?: return@mapNotNull null,
          name = obj.text("name") ?: return@mapNotNull null,
          poster = obj.text("poster"),
          background = obj.text("background"),
          logo = obj.text("logo"),
          description = obj.text("description"),
          releaseInfo = obj.text("releaseInfo"),
          imdbRating = obj.text("imdbRating"),
          genres = (obj["genres"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
          addonBaseUrl = obj.text("addonBaseUrl") ?: "",
          addonName = obj.text("addonName") ?: "",
        )
      }.distinctBy { "${it.type}|${it.id}" }
    } catch (e: Exception) {
      emptyList()
    }
  }

  // ---------------------------------------------------------- watched

  fun isWatched(type: String, id: String): Boolean =
    watchedKey(type, id) in _watched.value

  /**
   * [manual] marks come from the user's own watched/unwatched toggle;
   * auto marks (manual = false) come from finished playback. A manual
   * unwatch is remembered and blocks later auto marks for that key
   * until the user manually marks it watched again.
   */
  fun setWatched(
    context: Context,
    type: String,
    id: String,
    watched: Boolean,
    manual: Boolean = true,
  ) {
    ensureLoaded(context)
    synchronized(this) {
      val key = watchedKey(type, id)
      if (!manual && watched && key in manualUnwatched) return
      if (manual) {
        val updated = if (watched) manualUnwatched - key else manualUnwatched + key
        if (updated != manualUnwatched) {
          manualUnwatched = updated
          prefs(context).edit()
            .putStringSet(KEY_MANUAL_UNWATCHED, updated).apply()
        }
      }
      val updatedWatched =
        if (watched) _watched.value + key else _watched.value - key
      _watched.value = updatedWatched
      prefs(context).edit().putStringSet(KEY_WATCHED, updatedWatched).apply()
    }
  }

  // ---------------------------------------------------------- catalogs + subtitles

  fun isCatalogHidden(addonBaseUrl: String, catalog: StremioCatalogDef): Boolean =
    catalogKey(addonBaseUrl, catalog) in _hiddenCatalogs.value

  fun setCatalogHidden(
    context: Context,
    addonBaseUrl: String,
    catalog: StremioCatalogDef,
    hidden: Boolean,
  ) {
    ensureLoaded(context)
    synchronized(this) {
      val key = catalogKey(addonBaseUrl, catalog)
      val updated =
        if (hidden) _hiddenCatalogs.value + key else _hiddenCatalogs.value - key
      _hiddenCatalogs.value = updated
      prefs(context).edit().putStringSet(KEY_HIDDEN_CATALOGS, updated).apply()
    }
  }

  /**
   * [entries] in the user's catalog order: listed keys first in stored
   * order, unlisted ones after in their incoming (addon/manifest) order.
   * Stable, so equal/unknown keys never shuffle between opens.
   */
  fun <T> sortByCatalogOrder(
    entries: List<T>,
    order: List<String> = _catalogOrder.value,
    keyOf: (T) -> String,
  ): List<T> {
    if (order.isEmpty()) return entries
    val rank = HashMap<String, Int>(order.size)
    order.forEachIndexed { index, key -> rank.putIfAbsent(key, index) }
    return entries.sortedBy { rank[keyOf(it)] ?: Int.MAX_VALUE }
  }

  /**
   * Move [key] one step ([delta] -1 up, +1 down) within [currentKeys],
   * the catalog keys in current display order, and persist the result.
   * Persisting the full current list bakes new catalogs in at their
   * displayed (end) position and drops keys of removed catalogs.
   */
  fun moveCatalog(context: Context, currentKeys: List<String>, key: String, delta: Int) {
    ensureLoaded(context)
    synchronized(this) {
      val keys = currentKeys.distinct().toMutableList()
      val index = keys.indexOf(key)
      val target = index + delta
      if (index < 0 || target !in keys.indices) return
      keys[index] = keys[target].also { keys[target] = keys[index] }
      _catalogOrder.value = keys
      val json = buildJsonArray { keys.forEach { add(JsonPrimitive(it)) } }
      prefs(context).edit().putString(KEY_CATALOG_ORDER, json.toString()).apply()
    }
  }

  private fun parseCatalogOrder(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      (Json.parseToJsonElement(raw) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.filter { it.isNotBlank() }
        ?.distinct()
        ?: emptyList()
    }.getOrDefault(emptyList())
  }

  fun setTmdbApiKey(context: Context, key: String) {
    ensureLoaded(context)
    synchronized(this) {
      _tmdbApiKey.value = key.trim()
      prefs(context).edit().putString(KEY_TMDB_API_KEY, key.trim()).apply()
    }
  }

  fun setSubtitleLanguage(context: Context, code: String) {
    ensureLoaded(context)
    synchronized(this) {
      _subtitleLanguage.value = code
      prefs(context).edit().putString(KEY_SUBTITLE_LANG, code).apply()
    }
  }
}

private fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
