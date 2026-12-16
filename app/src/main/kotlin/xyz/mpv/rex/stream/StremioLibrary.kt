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
 * True when [stream] is the remembered last-used link. Exact URL first;
 * when the host rotated the URL (expiry token), the same addon serving
 * the same file (filename, else stream title, else name+size) still
 * counts, so the badge survives link refreshes.
 */
fun isLastUsedStream(stream: StremioStream, last: LastUsedStream?): Boolean {
  if (last == null || !stream.isPlayable) return false
  if (stream.url == last.url) return true
  // Same display name is not identity: two addons can share a name.
  if (last.addonBaseUrl.isNotBlank() && stream.addonBaseUrl.isNotBlank()) {
    if (stream.addonBaseUrl != last.addonBaseUrl) return false
  } else if (last.addonName.isBlank() || stream.addonName != last.addonName) {
    return false
  }
  val sameFile = when {
    !last.filename.isNullOrBlank() && !stream.filename.isNullOrBlank() ->
      stream.filename == last.filename
    !last.streamTitle.isNullOrBlank() && !stream.displayTitle.isNullOrBlank() ->
      stream.displayTitle == last.streamTitle
    else -> false
  }
  if (sameFile) return true
  return !last.streamName.isNullOrBlank() &&
    stream.displayName == last.streamName &&
    last.videoSizeBytes != null && last.videoSizeBytes > 0 &&
    stream.videoSizeBytes == last.videoSizeBytes &&
    (last.quality == 0 || qualityScore(stream) == last.quality)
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
  name = title.replace(Regex(" S\\d+E\\d+.*$"), "").ifBlank { title },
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
    .split(Regex("[^\\p{L}]+"))
    .filter { it.isNotEmpty() }
  return tokens.any { it in aliases }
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
  private const val KEY_SUBTITLE_LANG = "subtitle_language"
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

  private val _subtitleLanguage = MutableStateFlow("")
  val subtitleLanguage: StateFlow<String> = _subtitleLanguage

  @Volatile
  private var loaded = false

  fun catalogKey(addonBaseUrl: String, catalog: StremioCatalogDef): String =
    "$addonBaseUrl|${catalog.type}|${catalog.id}"

  fun watchedKey(type: String, id: String): String = "$type|$id"

  fun ensureLoaded(context: Context) {
    if (loaded) return
    synchronized(this) {
      if (loaded) return
      val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      _subtitleLanguage.value = prefs.getString(KEY_SUBTITLE_LANG, "") ?: ""
      _watched.value = prefs.getStringSet(KEY_WATCHED, emptySet())?.toSet() ?: emptySet()
      manualUnwatched =
        prefs.getStringSet(KEY_MANUAL_UNWATCHED, emptySet())?.toSet() ?: emptySet()
      _hiddenCatalogs.value =
        prefs.getStringSet(KEY_HIDDEN_CATALOGS, emptySet())?.toSet() ?: emptySet()
      _continueWatching.value = parseContinue(prefs.getString(KEY_CONTINUE, null))
      _lastUsedStreams.value = parseLastUsed(prefs.getString(KEY_LAST_USED, null))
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
        _lastUsedStreams.value = _lastUsedStreams.value + adopted
        persistLastUsed(context)
      }
      removedContinueKeys =
        prefs.getStringSet(KEY_REMOVED_CONTINUE, emptySet())?.toSet() ?: emptySet()
      _library.value = parseLibrary(prefs.getString(KEY_LIBRARY, null))
      loaded = true
    }
  }

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  // ---------------------------------------------------------- continue watching

  fun recordPlayed(context: Context, item: ContinueWatchingItem) {
    ensureLoaded(context)
    if (item.key in removedContinueKeys) {
      removedContinueKeys = removedContinueKeys - item.key
      prefs(context).edit().putStringSet(KEY_REMOVED_CONTINUE, removedContinueKeys).apply()
    }
    _continueWatching.value = (listOf(item) +
      _continueWatching.value.filterNot { it.key == item.key })
      .sortedByDescending { it.updatedAt }
      .take(MAX_CONTINUE)
    persistContinue(context)
  }

  fun removeContinue(context: Context, item: ContinueWatchingItem) {
    ensureLoaded(context)
    _continueWatching.value = _continueWatching.value.filterNot { it.key == item.key }
    removedContinueKeys = removedContinueKeys + item.key
    prefs(context).edit().putStringSet(KEY_REMOVED_CONTINUE, removedContinueKeys).apply()
    persistContinue(context)
  }

  /**
   * Adds played titles recovered from history (e.g. played before Continue
   * Watching existed, or removed when finished by older builds) without
   * duplicating existing entries or resurrecting user-removed ones.
   */
  fun backfillContinue(context: Context, items: List<ContinueWatchingItem>) {
    ensureLoaded(context)
    val existing = _continueWatching.value.map { it.key }.toSet()
    val fresh = items
      .filterNot { it.key in existing || it.key in removedContinueKeys }
      .distinctBy { it.key }
    if (fresh.isEmpty()) return
    _continueWatching.value = (_continueWatching.value + fresh)
      .sortedByDescending { it.updatedAt }
      .take(MAX_CONTINUE)
    persistContinue(context)
  }

  private fun persistContinue(context: Context) {
    val array = buildJsonArray {
      _continueWatching.value.forEach { item ->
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
    val updated = (_lastUsedStreams.value + (lastUsedKey(type, videoId) to entry))
      .entries.sortedByDescending { it.value.updatedAt }
      .take(MAX_LAST_USED)
      .associate { it.key to it.value }
    _lastUsedStreams.value = updated
    persistLastUsed(context)
  }

  private fun persistLastUsed(context: Context) {
    val array = buildJsonArray {
      _lastUsedStreams.value.forEach { (key, last) ->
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
    val exists = isInLibrary(preview)
    _library.value = if (exists) {
      _library.value.filterNot { it.type == preview.type && it.id == preview.id }
    } else {
      listOf(preview) + _library.value
    }
    persistLibrary(context)
    return !exists
  }

  fun removeFromLibrary(context: Context, preview: StremioMetaPreview) {
    _library.value =
      _library.value.filterNot { it.type == preview.type && it.id == preview.id }
    persistLibrary(context)
  }

  private fun persistLibrary(context: Context) {
    val array = buildJsonArray {
      _library.value.forEach { preview ->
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
    val key = watchedKey(type, id)
    if (!manual && watched && key in manualUnwatched) return
    if (manual) {
      val updated = if (watched) manualUnwatched - key else manualUnwatched + key
      if (updated != manualUnwatched) {
        manualUnwatched = updated
        prefs(context).edit()
          .putStringSet(KEY_MANUAL_UNWATCHED, manualUnwatched).apply()
      }
    }
    _watched.value = if (watched) _watched.value + key else _watched.value - key
    prefs(context).edit().putStringSet(KEY_WATCHED, _watched.value).apply()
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
    val key = catalogKey(addonBaseUrl, catalog)
    _hiddenCatalogs.value =
      if (hidden) _hiddenCatalogs.value + key else _hiddenCatalogs.value - key
    prefs(context).edit().putStringSet(KEY_HIDDEN_CATALOGS, _hiddenCatalogs.value).apply()
  }

  fun setSubtitleLanguage(context: Context, code: String) {
    ensureLoaded(context)
    _subtitleLanguage.value = code
    prefs(context).edit().putString(KEY_SUBTITLE_LANG, code).apply()
  }
}

private fun JsonObject.text(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
