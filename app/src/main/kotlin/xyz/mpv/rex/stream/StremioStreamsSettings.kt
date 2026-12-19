package xyz.mpv.rex.stream

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository
import xyz.mpv.rex.preferences.SubtitlesPreferences
import xyz.mpv.rex.ui.browser.states.EmptyState
import xyz.mpv.rex.ui.player.PlayerActivity

// ------------------------------------------------------- loading indicator

/**
 * Material 3 expressive rounded rotating indicator (shape-morphing
 * LoadingIndicator, same one the player buffering UI uses), in the
 * theme accent. Used wherever StreaM waits on addons or on a stream
 * starting, instead of the old pulsing icon / plain circular spinner.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StreamMd3LoadingIndicator(
  modifier: Modifier = Modifier,
  size: Dp = 64.dp,
  description: String = "Loading streams",
) {
  LoadingIndicator(
    modifier = modifier
      .size(size)
      .semantics {
        contentDescription = description
        liveRegion = LiveRegionMode.Polite
      },
    color = MaterialTheme.colorScheme.primary,
  )
}

/** Full-area streams loading: MD3 rotating indicator over the title. */
@Composable
private fun StreamsLoadingState(
  title: String = "Loading streams",
  message: String = "Asking your addons, please wait",
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 48.dp, vertical = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      StreamMd3LoadingIndicator(description = title)
      Spacer(modifier = Modifier.height(20.dp))
      Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * Overlay shown on top of the play UI after a stream tap, while
 * subtitles resolve and the player opens. Blocks further taps (the
 * starting guard already did); system Back behaviour is unchanged.
 */
@Composable
internal fun StreamStartingOverlay(visible: Boolean) {
  if (!visible) return
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
      .pointerInput(Unit) { detectTapGestures { } },
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 6.dp,
      shadowElevation = 8.dp,
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        StreamMd3LoadingIndicator(size = 56.dp, description = "Loading stream")
        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Loading stream",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

// ------------------------------------------------------------------ streams

@Composable
internal fun StreamStreams(
  type: String,
  id: String,
  title: String,
  addons: List<StremioAddon>,
  preview: StremioMetaPreview? = null,
  episodeLabel: String? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var streams by remember(type, id) { mutableStateOf<List<StremioStream>>(emptyList()) }
  var pendingAddons by remember(type, id) { mutableStateOf(0) }
  // (baseUrl, display name): identity is the baseUrl, two addons may
  // share one display name.
  var failedAddons by remember(type, id) {
    mutableStateOf<List<Pair<String, String>>>(emptyList())
  }
  var fetchGeneration by remember(type, id) { mutableStateOf(0) }
  var reloadKey by remember(type, id) { mutableStateOf(0) }
  var starting by remember { mutableStateOf(false) }

  val lastUsedLinks by StreamLibraryStore.lastUsedStreams.collectAsState()
  val lastUsed = lastUsedLinks[lastUsedKey(type, id)]
  val playbackRepository = koinInject<PlaybackStateRepository>()
  val playbackStates by playbackRepository.observeAllPlaybackStates()
    .collectAsState(initial = emptyList())
  val resumeState = playbackStates.firstOrNull { it.mediaTitle == streamIdentity(type, id) }
  val resumeSeconds = resumeState?.takeIf {
    it.lastPosition > 3 && !(it.hasBeenWatched && it.timeRemaining <= 0)
  }?.lastPosition

  val streamAddons = remember(addons, type, id) {
    addons.filter { it.manifest.hasResource("stream", type, id) }
  }

  // For an episode request, classify every stream against that episode.
  // Only matching links are shown; links for other episodes (some addons
  // return them all) are dropped outright.
  val episode = remember(type, id) {
    if (type == "series") requestedEpisode(id) else null
  }
  fun matchOf(stream: StremioStream): Pair<EpisodeMatch, String?> =
    episode?.let { episodeMatch(stream, it.first, it.second) }
      ?: (EpisodeMatch.UNKNOWN to null)

  // Progressive: each addon's streams appear as soon as it answers, so a
  // slow addon neither blocks the list nor loses its streams to a timeout
  // of the whole batch. Failures are named, with a retry.
  LaunchedEffect(type, id, streamAddons, reloadKey) {
    // Generation guard: a cancelled/superseded fetch must not write
    // into the new run's state (streams, failures, pending count).
    val generation = ++fetchGeneration
    streams = emptyList()
    failedAddons = emptyList()
    pendingAddons = streamAddons.size
    streamAddons.forEach { addon ->
      launch {
        try {
          // Explicit Retry bypasses the short stream cache; a normal
          // entry may reuse it instead of refetching every addon.
          val found = StremioClient.fetchStreams(
            addon, type, id, forceRefresh = reloadKey > 0,
          )
          if (generation == fetchGeneration && found.isNotEmpty()) {
            val known = streams.mapTo(mutableSetOf()) { streamDedupeKey(it) }
            streams = streams + found.filter { streamDedupeKey(it) !in known }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (generation == fetchGeneration &&
            failedAddons.none { it.first == addon.baseUrl }
          ) {
            failedAddons = failedAddons + (addon.baseUrl to addon.manifest.name)
          }
        } finally {
          if (generation == fetchGeneration) pendingAddons -= 1
        }
      }
    }
  }

  // Retry only the addons that failed, keeping links already on
  // screen. A full reload cleared the list and refetched addons that
  // had already answered fine.
  fun retryFailedAddons() {
    val failedUrls = failedAddons.map { it.first }.toSet()
    if (failedUrls.isEmpty() || pendingAddons > 0) return
    val generation = fetchGeneration
    failedAddons = emptyList()
    val retryAddons = streamAddons.filter { it.baseUrl in failedUrls }
    pendingAddons += retryAddons.size
    retryAddons.forEach { addon ->
      scope.launch {
        try {
          val found = StremioClient.fetchStreams(
            addon, type, id, forceRefresh = true,
          )
          if (generation == fetchGeneration && found.isNotEmpty()) {
            val known = streams.mapTo(mutableSetOf()) { streamDedupeKey(it) }
            streams = streams + found.filter { streamDedupeKey(it) !in known }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (generation == fetchGeneration &&
            failedAddons.none { it.first == addon.baseUrl }
          ) {
            failedAddons = failedAddons + (addon.baseUrl to addon.manifest.name)
          }
        } finally {
          if (generation == fetchGeneration) pendingAddons -= 1
        }
      }
    }
  }

  val current = streams
  when {
    streamAddons.isEmpty() -> EmptyState(
      icon = Icons.Filled.Movie,
      title = "No stream addons",
      message = "None of your enabled addons provide streams for this title. " +
        "Add a stream addon in StreaM settings.",
    )
    current.isEmpty() && pendingAddons > 0 -> StreamsLoadingState()
    current.isEmpty() -> Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      EmptyState(
        icon = Icons.Filled.Movie,
        title = "No streams found",
        message = if (failedAddons.isEmpty()) {
          "Your addons returned no streams for this title."
        } else {
          "No streams came back. Did not respond: " +
            "${failedAddons.joinToString(", ") { it.second }}."
        },
      )
      OutlinedButton(onClick = { reloadKey += 1 }) {
        Icon(Icons.Filled.Refresh, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("Retry")
      }
    }
    else -> {
      var addonFilter by remember(type, id) { mutableStateOf<String?>(null) }
      var qualityFilter by remember(type, id) { mutableStateOf<Int?>(null) }
      // Match/quality/last-used computed once per stream list, not again
      // in every filter, sort comparison and row recomposition.
      val matchByStream = remember(current, episode) {
        current.associateWith { matchOf(it) }
      }
      val qualityByStream = remember(current) {
        current.associateWith { qualityScore(it) }
      }
      // Exactly one link was last used: mark only the single best
      // match, never every mirror of the same file.
      val lastUsedStream = remember(current, lastUsed) {
        findLastUsedStream(current, lastUsed)
      }
      val lastUsedByStream = remember(current, lastUsedStream) {
        val map = java.util.IdentityHashMap<StremioStream, Boolean>()
        current.forEach { map[it] = it === lastUsedStream }
        map
      }
      // Mismatch links never show: only this episode's links, season
      // packs and unmarked links stay.
      val visible = remember(current, episode, matchByStream) {
        if (episode == null) current
        else current.filter {
          (matchByStream[it]?.first ?: EpisodeMatch.UNKNOWN) != EpisodeMatch.OTHER
        }
      }

      // Addons that actually returned visible streams, in the user's
      // order. Identity is baseUrl (names can repeat); the name is
      // carried along for display only.
      val addonCounts = remember(visible, streamAddons) {
        val counts = visible.groupingBy { it.addonBaseUrl }.eachCount()
        val nameByBaseUrl = visible.associate { it.addonBaseUrl to it.addonName }
        val ordered = streamAddons.map { it.baseUrl }.distinct()
          .filter { counts.containsKey(it) }
        (ordered + counts.keys.filterNot { it in ordered })
          .map { baseUrl ->
            Triple(baseUrl, nameByBaseUrl[baseUrl] ?: baseUrl, counts[baseUrl] ?: 0)
          }
      }
      // Same-name addons get a host suffix so chips/groups stay tellable.
      val duplicateNames = remember(addonCounts) {
        addonCounts.groupingBy { it.second }.eachCount()
          .filterValues { it > 1 }.keys
      }
      fun addonLabel(baseUrl: String, name: String): String =
        if (name in duplicateNames) {
          val host = try {
            java.net.URI(baseUrl).host
          } catch (e: Exception) {
            null
          }
          if (host.isNullOrBlank()) name else "$name ($host)"
        } else {
          name
        }
      val qualities = remember(visible, qualityByStream) {
        visible.map { qualityByStream[it] ?: 0 }.distinct().sortedDescending()
      }
      val filtered = remember(visible, addonFilter, qualityFilter, qualityByStream) {
        visible.filter { stream ->
          (addonFilter == null || stream.addonBaseUrl == addonFilter) &&
            (qualityFilter == null || (qualityByStream[stream] ?: 0) == qualityFilter)
        }
      }
      // All view groups by addon, streams in addon order inside each group.
      val groups = remember(
        filtered, addonCounts, matchByStream, lastUsedByStream,
      ) {
        val byAddon = filtered.groupBy { it.addonBaseUrl }
        addonCounts
          .filter { byAddon.containsKey(it.first) }
          .map { (baseUrl, name, _) ->
            Triple(baseUrl, name, sortStreams(byAddon.getValue(baseUrl))
              .sortedWith(
                compareBy<StremioStream> {
                  (matchByStream[it]?.first ?: EpisodeMatch.UNKNOWN).ordinal
                }.thenBy { if (lastUsedByStream[it] == true) 0 else 1 }
              ))
          }
      }
      Column(modifier = Modifier.fillMaxSize()) {
        StreamSectionHeader(title = title)
        if (lastUsed != null || resumeSeconds != null) {
          Text(
            text = listOfNotNull(
              resumeSeconds?.let { "Resume at ${formatResumePosition(it)}" },
              lastUsed?.let {
                "Last used: " + listOf(it.addonName, it.streamName)
                  .filter { part -> !part.isNullOrBlank() }
                  .joinToString(" • ")
              },
            ).joinToString("  •  "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
          )
        }
        if (pendingAddons > 0) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            StreamMd3LoadingIndicator(size = 24.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Loading streams from $pendingAddons more addon" +
                if (pendingAddons == 1) "" else "s",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
          }
        } else if (failedAddons.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Did not respond: ${failedAddons.joinToString(", ") { it.second }}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = "Retry",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.clickable { retryFailedAddons() }.padding(4.dp),
            )
          }
        }
        if (visible.isNotEmpty() && addonCounts.size > 1) {
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            item(key = "addon-all") {
              FilterChip(
                selected = addonFilter == null,
                onClick = { addonFilter = null },
                label = { Text("All (${visible.size})") },
              )
            }
            items(addonCounts, key = { it.first }) { (baseUrl, name, count) ->
              FilterChip(
                selected = addonFilter == baseUrl,
                onClick = {
                  addonFilter = if (addonFilter == baseUrl) null else baseUrl
                },
                label = { Text("${addonLabel(baseUrl, name)} ($count)") },
              )
            }
          }
        }
        if (visible.isNotEmpty() && qualities.size > 1) {
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            item(key = "quality-all") {
              FilterChip(
                selected = qualityFilter == null,
                onClick = { qualityFilter = null },
                label = { Text("All quality") },
              )
            }
            items(qualities, key = { it }) { quality ->
              FilterChip(
                selected = qualityFilter == quality,
                onClick = { qualityFilter = if (qualityFilter == quality) null else quality },
                label = { Text(qualityLabel(quality)) },
              )
            }
          }
        }
        if (visible.isEmpty() && pendingAddons > 0) {
          StreamsLoadingState(modifier = Modifier.fillMaxWidth().weight(1f))
        } else if (visible.isEmpty()) {
          // Every returned link was for another episode (or none for this
          // one yet). Say so plainly instead of showing wrong episodes.
          EmptyState(
            modifier = Modifier.fillMaxWidth().weight(1f),
            icon = Icons.Filled.Movie,
            title = "No links for this episode",
            message = "No links for this episode from your addons.",
          )
        } else if (filtered.isEmpty()) {
          EmptyState(
            icon = Icons.Filled.Movie,
            title = "No streams match",
            message = "No streams for this filter. Tap All to see every stream.",
          )
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            groups.forEach { (addonBaseUrl, addonName, groupStreams) ->
              if (addonFilter == null && groups.size > 1) {
                item(key = "group-$addonBaseUrl") {
                  StreamSectionHeader(
                    title = "${addonLabel(addonBaseUrl, addonName)} " +
                      "(${groupStreams.size})",
                  )
                }
              }
              itemsIndexed(groupStreams, key = { _, stream ->
                // Stable identity, no index: a late addon answer or a
                // resort must not reshuffle row state.
                streamDedupeKey(stream)
              }) { _, stream ->
                StreamRow(
                  stream = stream,
                  episodeBadge = matchByStream[stream]?.second,
                  isLastUsed = lastUsedByStream[stream] == true,
                  onClick = {
                    when {
                      stream.isPlayable -> {
                        if (starting) return@StreamRow
                        starting = true
                        scope.launch {
                          try {
                            playStream(context, stream, type, id, title, addons, preview, episodeLabel)
                          } finally {
                            starting = false
                          }
                        }
                      }
                      stream.ytId != null -> openExternal(
                        context,
                        "https://www.youtube.com/watch?v=${stream.ytId}",
                      )
                      stream.externalUrl != null &&
                        (stream.externalUrl.startsWith("http://", true) ||
                          stream.externalUrl.startsWith("https://", true)) ->
                        openExternal(context, stream.externalUrl)
                      stream.isTorrent -> Toast.makeText(
                        context,
                        "Torrent streams are not supported",
                        Toast.LENGTH_LONG,
                      ).show()
                      else -> Toast.makeText(
                        context,
                        "This stream cannot be played",
                        Toast.LENGTH_LONG,
                      ).show()
                    }
                  },
                )
              }
            }
          }
        }
      }
    }
  }
  // Play tap: MD3 rotating indicator over the streams UI while the
  // stream resolves (subtitle fetch) and the player opens.
  StreamStartingOverlay(visible = starting)
}

private fun qualityLabel(quality: Int): String = when (quality) {
  2160 -> "4K"
  0 -> "Other"
  else -> "${quality}p"
}

@Composable
private fun StreamRow(
  stream: StremioStream,
  episodeBadge: String? = null,
  isLastUsed: Boolean = false,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = if (isLastUsed) {
      MaterialTheme.colorScheme.primaryContainer
    } else {
      MaterialTheme.colorScheme.surface
    },
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onClick() },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stream.displayName,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        val detail = stream.displayTitle
        if (!detail.isNullOrBlank() && detail != stream.displayName) {
          Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
        }
        val language = remember(stream) { streamLanguageLabel(stream) }
        val badges = buildList {
          if (isLastUsed) add("Last used")
          episodeBadge?.let { add(it) }
          add(stream.addonName)
          stream.videoSizeBytes?.let { if (it > 0) add(formatBytes(it)) }
          language?.let { add(it) }
          if (stream.isTorrent) add("Torrent - not supported")
          if (stream.ytId != null) add("YouTube - opens externally")
          if (stream.externalUrl != null && stream.url == null) add("Opens externally")
        }
        Text(
          text = badges.joinToString("  •  "),
          style = MaterialTheme.typography.bodySmall,
          color = if (stream.isTorrent) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.primary
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (stream.isPlayable) {
        Icon(
          Icons.Filled.PlayArrow,
          contentDescription = "Play",
          tint = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

internal fun openExternal(context: Context, url: String) {
  try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
  } catch (e: Exception) {
    Toast.makeText(context, "Could not open link: ${e.message}", Toast.LENGTH_LONG).show()
  }
}

/**
 * Plays an HTTP stream in the app player. Subtitles are fetched from every
 * enabled addon that declares the subtitles resource and handed to the
 * player through its existing "subs" intent extra; stream request headers
 * (behaviorHints.proxyHeaders) go through the "headers" extra.
 */
internal suspend fun playStream(
  context: Context,
  stream: StremioStream,
  type: String,
  id: String,
  title: String,
  addons: List<StremioAddon>,
  preview: StremioMetaPreview? = null,
  episodeLabel: String? = null,
) {
  // Only http(s) reaches the player, whatever the addon (or an old
  // remembered link) carries: file://, intent://, magnet: never launch.
  val url = stream.url?.trim()?.takeIf {
    it.startsWith("http://", true) || it.startsWith("https://", true)
  }
  if (url == null) {
    Toast.makeText(context, "This stream cannot be played", Toast.LENGTH_LONG).show()
    return
  }
  // Subtitle behaviour is controlled from the main app's Subtitles
  // settings (single source of truth): auto-load OFF there means no
  // addon subtitles are fetched or attached here either. The player's
  // manual subtitle picker still works.
  val mainSubtitlePrefs = org.koin.java.KoinJavaComponent
    .get<SubtitlesPreferences>(SubtitlesPreferences::class.java)
  val autoLoadSubtitles = mainSubtitlePrefs.autoloadMatchingSubtitles.get()
  val subtitleAddons = if (autoLoadSubtitles) {
    addons.filter { it.manifest.hasResource("subtitles", type, id) }
  } else {
    emptyList()
  }
  val subtitles = if (subtitleAddons.isEmpty()) {
    emptyList()
  } else {
    // Deadline, not all-or-nothing: fast addons' subtitles are kept
    // even when one addon hangs past the budget.
    StremioClient.forAddonsParallel(subtitleAddons, deadlineMs = 6_000L) { addon ->
      StremioClient.fetchSubtitles(addon, type, id)
    }
  }

  StreamLibraryStore.ensureLoaded(context)
  // Preferred language: the main app's preferred-languages preference
  // wins (first entry); the old StreaM-only choice is the fallback so
  // an existing selection is never lost in the merge.
  val preferredLanguage = mainSubtitlePrefs.preferredLanguages.get()
    .split(",").firstOrNull()?.let { normalizeSubtitleLanguageCode(it) }
    ?.takeIf { it.isNotEmpty() }
    ?: StreamLibraryStore.subtitleLanguage.value
  // Preferred language first, then capped: a hostile or broken addon
  // returning thousands of subtitles must not bloat the intent.
  val orderedSubtitles = orderSubtitles(
    subtitles.filter {
      it.url.startsWith("http://", true) || it.url.startsWith("https://", true)
    },
    preferredLanguage,
  ).distinctBy { it.url }.take(50)
  // Headers capped the same way: at most 20 entries, trimmed, no
  // control characters, overlong keys/values cut.
  val cappedHeaders = stream.requestHeaders.entries
    .mapNotNull { (key, value) ->
      val cleanKey = key.trim().take(256)
      val cleanValue = value.trim()
        .replace("\r", "").replace("\n", "").take(4096)
      if (cleanKey.isEmpty() || cleanKey.any { it.isWhitespace() || it == ':' }) {
        null
      } else {
        cleanKey to cleanValue
      }
    }
    .distinctBy { it.first.lowercase() }
    .take(20)
    .toMap()

  val uri = Uri.parse(url)
  val intent = Intent(Intent.ACTION_VIEW, uri)
  intent.setClass(context, PlayerActivity::class.java)
  intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
  intent.putExtra("internal_launch", true)
  intent.putExtra("launch_source", "stream")
  intent.putExtra("stream_identity", streamIdentity(type, id))
  intent.putExtra("title", title)
  (preview?.background ?: preview?.poster)?.let { intent.putExtra("poster_url", it) }
  if (cappedHeaders.isNotEmpty()) {
    val flattened = cappedHeaders.entries
      .flatMap { listOf(it.key, it.value) }
      .toTypedArray()
    intent.putExtra("headers", flattened)
  }
  if (orderedSubtitles.isNotEmpty()) {
    val subUris = orderedSubtitles.map { Uri.parse(it.url) }.toTypedArray()
    intent.putExtra("subs", subUris)
    // When the user picked a subtitle language and a matching sub
    // actually exists, enable it explicitly: "auto" subs race the
    // player's track selector and an embedded track can win over the
    // preferred-language addon sub. No match = do not force-enable an
    // unrelated language.
    if (preferredLanguage.isNotBlank() &&
      !mainSubtitlePrefs.disableSubtitlesByDefault.get() &&
      orderedSubtitles.any { subtitleMatchesLanguage(it.lang, preferredLanguage) }
    ) {
      intent.putExtra("subs.enable", arrayOf(subUris.first()))
    }
  }
  intent.setDataAndType(uri, "video/*")
  if (context !is Activity) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
  try {
    context.startActivity(intent)
  } catch (e: Exception) {
    // Nothing was recorded yet, so a failed launch leaves no phantom
    // Continue Watching / last-used entry behind.
    Toast.makeText(
      context,
      "Could not start playback: ${e.message ?: "unknown error"}",
      Toast.LENGTH_LONG,
    ).show()
    return
  }
  // Launch succeeded: now remember this exact link for the
  // title/episode so reopening it resumes the same link at the saved
  // position, and put the title in Continue Watching.
  try {
    StreamLibraryStore.recordLastUsed(
      context, type, id, stream.copy(url = url, requestHeaders = cappedHeaders),
    )
    if (preview != null) {
      StreamLibraryStore.recordPlayed(
        context,
        preview.toContinueItem(
          videoId = id,
          title = title,
          episodeLabel = episodeLabel,
          streamUrl = url,
          streamName = stream.displayName,
          requestHeaders = cappedHeaders,
        ),
      )
    }
  } catch (e: Exception) {
    // Playback already started; a store failure must not crash it.
  }
}

// ------------------------------------------------------------------ settings

@Composable
internal fun StreamSettings(addons: List<StremioAddon>, onConfigure: (StremioAddon) -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var urlInput by remember { mutableStateOf("") }
  var adding by remember { mutableStateOf(false) }
  var addError by remember { mutableStateOf<String?>(null) }
  var refreshing by remember { mutableStateOf(false) }
  var catalogsExpanded by remember { mutableStateOf(false) }
  val savedTmdbKey by StreamLibraryStore.tmdbApiKey.collectAsState()
  var tmdbKeyInput by remember(savedTmdbKey) { mutableStateOf(savedTmdbKey) }
  var tmdbStatus by remember {
    mutableStateOf<StremioClient.TmdbConnection?>(null)
  }
  var tmdbChecking by remember { mutableStateOf(false) }
  var subtitlesExpanded by remember { mutableStateOf(false) }
  val addonStatus by StremioStore.addonStatus.collectAsState()
  val catalogOrder by StreamLibraryStore.catalogOrder.collectAsState()
  val hiddenCatalogs by StreamLibraryStore.hiddenCatalogs.collectAsState()
  val mainSubtitlePrefs = koinInject<SubtitlesPreferences>()
  val autoLoadSubtitles by mainSubtitlePrefs.autoloadMatchingSubtitles.collectAsState()
  val disableSubsByDefault by mainSubtitlePrefs.disableSubtitlesByDefault.collectAsState()
  val mainPreferredLanguages by mainSubtitlePrefs.preferredLanguages.collectAsState()
  val legacySubtitleLanguage by StreamLibraryStore.subtitleLanguage.collectAsState()
  val effectiveSubtitleLanguage = mainPreferredLanguages
    .split(",").firstOrNull()?.let { normalizeSubtitleLanguageCode(it) }
    ?.takeIf { it.isNotEmpty() }
    ?: legacySubtitleLanguage
  val effectiveLanguageName = SUBTITLE_LANGUAGES
    .firstOrNull { it.first == effectiveSubtitleLanguage }?.second
    ?: effectiveSubtitleLanguage.ifBlank { "No preference" }
  fun addAddon() {
    val baseUrl = StremioClient.normalizeBaseUrl(urlInput)
    if (baseUrl == null) {
      addError = "Enter a valid addon manifest URL, for example " +
        "https://example.com/manifest.json"
      return
    }
    if (adding) return
    adding = true
    addError = null
    scope.launch {
      try {
        val (manifest, manifestJson) = StremioClient.fetchManifest(baseUrl)
        StremioStore.addOrReplace(
          context,
          StremioAddon(baseUrl = baseUrl, manifest = manifest, manifestJson = manifestJson),
        )
        StremioStore.recordStatus(context, baseUrl, true)
        urlInput = ""
        Toast.makeText(context, "Added ${manifest.name}", Toast.LENGTH_SHORT).show()
        if (manifest.configurationRequired) {
          Toast.makeText(
            context,
            "${manifest.name} needs configuration before it works. " +
              "Tap the gear on its row below to configure it.",
            Toast.LENGTH_LONG,
          ).show()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        addError = "Could not add addon: ${e.message ?: "unknown error"}"
      } finally {
        adding = false
      }
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    item(key = "add-header") {
      StreamSectionHeader(title = "Add addon")
    }
    item(key = "add-form") {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp),
      ) {
        OutlinedTextField(
          value = urlInput,
          onValueChange = { urlInput = it },
          placeholder = { Text("https://example.com/manifest.json") },
          label = { Text("Addon manifest URL") },
          singleLine = true,
          shape = MaterialTheme.shapes.large,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
          onClick = { addAddon() },
          modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
          shape = MaterialTheme.shapes.large,
        ) {
          if (adding) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Checking manifest...")
          } else {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Add addon")
          }
        }
        addError?.let { message ->
          Spacer(modifier = Modifier.height(8.dp))
          StreamErrorBanner(message)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Paste the manifest URL of any Stremio addon. " +
            "No Stremio account is needed.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
        )
      }
    }

    item(key = "addons-header") {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        StreamSectionHeader(
          title = "Your addons",
          modifier = Modifier.weight(1f),
        )
        if (addons.isNotEmpty()) {
          IconButton(
            onClick = {
              if (refreshing) return@IconButton
              refreshing = true
              scope.launch {
                // Parallel: one slow addon must not block refreshing the rest.
                val results = coroutineScope {
                  addons.map { addon ->
                    async {
                      try {
                        val (manifest, manifestJson) =
                          StremioClient.fetchManifest(addon.baseUrl)
                        // Removed while refreshing: do not resurrect it.
                        val updated = StremioStore.updateIfPresent(
                          context,
                          addon.copy(manifest = manifest, manifestJson = manifestJson),
                        )
                        if (updated) {
                          StremioStore.recordStatus(context, addon.baseUrl, true)
                        }
                        true
                      } catch (e: CancellationException) {
                        throw e
                      } catch (e: Exception) {
                        StremioStore.recordStatus(context, addon.baseUrl, false)
                        false
                      }
                    }
                  }.awaitAll()
                }
                val failed = results.count { !it }
                refreshing = false
                Toast.makeText(
                  context,
                  if (failed == 0) {
                    "Addons refreshed"
                  } else {
                    "$failed addon(s) could not be refreshed"
                  },
                  Toast.LENGTH_SHORT,
                ).show()
              }
            },
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh addons")
          }
        }
      }
    }

    if (addons.isEmpty()) {
      item(key = "addons-empty") {
        Text(
          text = "No addons added yet.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.outline,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
      }
    }

    itemsIndexed(addons, key = { _, addon -> addon.baseUrl }) { index, addon ->
      Surface(
        shape = RoundedCornerShape(2.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            PosterImage(
              url = addon.manifest.logo,
              contentDescription = addon.manifest.name,
              modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp)),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = addon.manifest.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val summary = buildList {
                if (StremioStore.isBuiltIn(addon)) {
                  add("Built-in")
                }
                if (addon.manifest.version.isNotBlank()) {
                  add("v${addon.manifest.version}")
                }
                if (addon.manifest.catalogs.isNotEmpty()) {
                  add("${addon.manifest.catalogs.size} catalogs")
                }
                if (addon.manifest.resourceNames.isNotEmpty()) {
                  add(addon.manifest.resourceNames.joinToString(", "))
                }
              }.joinToString("  •  ")
              if (summary.isNotBlank()) {
                Text(
                  text = summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.outline,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = addon.baseUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              addonStatus[addon.baseUrl]?.let { (ok, at) ->
                val time = java.text.SimpleDateFormat(
                  "d MMM, h:mm a", java.util.Locale.getDefault(),
                ).format(java.util.Date(at))
                Text(
                  text = if (ok) "Connected • checked $time"
                  else "Not responding • checked $time",
                  style = MaterialTheme.typography.bodySmall,
                  color = if (ok) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.error,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (addon.manifest.configurationRequired) {
                Text(
                  text = "Needs configuration - tap the gear to set it up",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            Switch(
              checked = addon.enabled,
              onCheckedChange = { StremioStore.setEnabled(context, addon.baseUrl, it) },
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (addon.manifest.isConfigurable) {
              IconButton(onClick = { onConfigure(addon) }) {
                Icon(
                  Icons.Filled.Settings,
                  contentDescription = "Configure addon",
                )
              }
            }
            IconButton(
              onClick = { StremioStore.move(context, addon.baseUrl, -1) },
              enabled = index > 0,
            ) {
              Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
            }
            IconButton(
              onClick = { StremioStore.move(context, addon.baseUrl, 1) },
              enabled = index < addons.lastIndex,
            ) {
              Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
            }
            IconButton(
              onClick = { StremioStore.remove(context, addon.baseUrl) },
            ) {
              Icon(
                Icons.Filled.Delete,
                contentDescription = "Remove addon",
                tint = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }
    }


    item(key = "tmdb-header") {
      StreamSectionHeader(title = "Cast photos (TMDB)")
    }
    item(key = "tmdb-key-form") {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp),
      ) {
        OutlinedTextField(
          value = tmdbKeyInput,
          onValueChange = { tmdbKeyInput = it },
          placeholder = { Text("TMDB API key") },
          label = { Text("TMDB API key") },
          singleLine = true,
          shape = MaterialTheme.shapes.large,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
          onClick = {
            if (tmdbChecking) return@Button
            val keyToSave = tmdbKeyInput.trim()
            StreamLibraryStore.setTmdbApiKey(context, keyToSave)
            if (keyToSave.isBlank()) {
              tmdbStatus = StremioClient.TmdbConnection.NOT_CONNECTED
              Toast.makeText(
                context, "TMDB key removed", Toast.LENGTH_SHORT,
              ).show()
            } else {
              tmdbChecking = true
              tmdbStatus = null
              scope.launch {
                try {
                  tmdbStatus = StremioClient.validateTmdbKey(keyToSave)
                } finally {
                  tmdbChecking = false
                }
              }
            }
          },
          enabled = !tmdbChecking,
          modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
          shape = MaterialTheme.shapes.large,
        ) {
          if (tmdbChecking) {
            StreamMd3LoadingIndicator(size = 24.dp, description = "Checking TMDB")
            Spacer(modifier = Modifier.width(8.dp))
            Text("Checking TMDB...")
          } else {
            Text("Save TMDB key")
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          val status = when {
            tmdbChecking -> null
            tmdbStatus != null -> tmdbStatus
            savedTmdbKey.isBlank() ->
              StremioClient.TmdbConnection.NOT_CONNECTED
            else -> null
          }
          when {
            tmdbChecking -> {
              StreamMd3LoadingIndicator(size = 20.dp, description = "Checking TMDB")
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Checking TMDB connection...",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
            status == StremioClient.TmdbConnection.CONNECTED -> {
              Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Connected",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            status == StremioClient.TmdbConnection.INVALID_KEY -> {
              Icon(
                Icons.Filled.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Disconnected — invalid TMDB key",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
              )
            }
            status == StremioClient.TmdbConnection.DISCONNECTED -> {
              Icon(
                Icons.Filled.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Disconnected — TMDB did not respond",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
              )
            }
            status == StremioClient.TmdbConnection.NOT_CONNECTED -> {
              Icon(
                Icons.Filled.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Not connected",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
              )
            }
            else -> {
              Icon(
                Icons.Filled.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                "Key saved — tap Save to check connection",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
              )
            }
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Optional. With your own free TMDB API key " +
            "(themoviedb.org), cast photos load on details pages " +
            "when addons give names only. Empty = initials only.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
        )
      }
    }

    // All subtitle controls grouped under one option. Auto-load and
    // disable-by-default are the main app's own Subtitles preferences
    // (single source of truth): toggling here changes them there too,
    // and changing them in main settings applies here.
    item(key = "subtitles-option") {
      Surface(
        shape = RoundedCornerShape(2.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
          .fillMaxWidth()
          .clickable { subtitlesExpanded = !subtitlesExpanded },
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Subtitles",
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = "Auto-load " + (if (autoLoadSubtitles) "on" else "off") +
                "  \u2022  " + effectiveLanguageName,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
          }
          Icon(
            if (subtitlesExpanded) {
              Icons.Filled.KeyboardArrowUp
            } else {
              Icons.Filled.KeyboardArrowDown
            },
            contentDescription = if (subtitlesExpanded) {
              "Collapse subtitles"
            } else {
              "Expand subtitles"
            },
          )
        }
      }
    }
    if (subtitlesExpanded) {
      item(key = "subtitles-hint") {
        Text(
          text = "These are the main app's subtitle settings: changing " +
            "them here changes them there too. Auto-load off means " +
            "addon subtitles are not loaded for streams; you can still " +
            "pick subtitles manually in the player.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
      item(key = "subtitles-autoload") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Auto-load subtitles",
              style = MaterialTheme.typography.bodyMedium,
            )
            Text(
              text = "Load addon subtitles automatically when a stream plays",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
          }
          Switch(
            checked = autoLoadSubtitles,
            onCheckedChange = { mainSubtitlePrefs.autoloadMatchingSubtitles.set(it) },
          )
        }
      }
      item(key = "subtitles-disable-default") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Disable subtitles by default",
              style = MaterialTheme.typography.bodyMedium,
            )
            Text(
              text = "Start playback with subtitles off",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
          }
          Switch(
            checked = disableSubsByDefault,
            onCheckedChange = { mainSubtitlePrefs.disableSubtitlesByDefault.set(it) },
          )
        }
      }
      item(key = "subtitle-language") {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(
            text = "Preferred language",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
          )
          Text(
            text = "Preferred language subtitles are loaded first when " +
              "you play a stream. This is the main app's preferred " +
              "subtitle language.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
          )
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(SUBTITLE_LANGUAGES, key = { it.first }) { (code, name) ->
              FilterChip(
                selected = effectiveSubtitleLanguage == code,
                onClick = {
                  // Write through to the main preference: chosen
                  // language first, other main entries kept after it.
                  // The old StreaM-only key mirrors the choice so an
                  // existing selection survives either way.
                  if (code.isNotEmpty()) {
                    val rest = mainPreferredLanguages.split(",")
                      .map { it.trim() }
                      .filter {
                        it.isNotEmpty() &&
                          normalizeSubtitleLanguageCode(it) != code
                      }
                    mainSubtitlePrefs.preferredLanguages
                      .set((listOf(code) + rest).joinToString(","))
                  }
                  StreamLibraryStore.setSubtitleLanguage(context, code)
                },
                leadingIcon = if (effectiveSubtitleLanguage == code) {
                  {
                    Icon(
                      Icons.Filled.Check,
                      contentDescription = null,
                      modifier = Modifier.size(16.dp),
                    )
                  }
                } else {
                  null
                },
                label = { Text(name) },
              )
            }
          }
        }
      }
    }

    // All catalogs grouped under one option: tap to expand the list,
    // switch rows on/off and move them up/down. Order and switches are
    // persisted and drive the StreaM home rows.
    val catalogEntries = StreamLibraryStore.sortByCatalogOrder(
      addons.filter { it.enabled }.flatMap { addon ->
        addon.manifest.catalogs.filter { it.isBrowsable }.map { addon to it }
      },
      catalogOrder,
    ) { (addon, catalog) -> StreamLibraryStore.catalogKey(addon.baseUrl, catalog) }
    val catalogKeys = catalogEntries.map { (addon, catalog) ->
      StreamLibraryStore.catalogKey(addon.baseUrl, catalog)
    }
    item(key = "catalogs-option") {
      val shownCount = catalogKeys.count { it !in hiddenCatalogs }
      Surface(
        shape = RoundedCornerShape(2.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
          .fillMaxWidth()
          .clickable { catalogsExpanded = !catalogsExpanded },
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Catalogs",
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
            )
            Text(
              text = if (catalogEntries.isEmpty()) {
                "No catalogs from enabled addons"
              } else {
                "${catalogEntries.size} catalogs  \u2022  $shownCount shown on home"
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
          }
          Icon(
            if (catalogsExpanded) {
              Icons.Filled.KeyboardArrowUp
            } else {
              Icons.Filled.KeyboardArrowDown
            },
            contentDescription = if (catalogsExpanded) "Collapse catalogs" else "Expand catalogs",
          )
        }
      }
    }
    if (catalogsExpanded) {
      item(key = "catalogs-hint") {
        Text(
          text = "Choose which catalog rows appear on the StreaM home " +
            "screen and move them up or down to reorder.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
      if (catalogEntries.isEmpty()) {
        item(key = "catalogs-empty") {
          Text(
            text = "No catalogs from enabled addons.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
          )
        }
      }
      itemsIndexed(
        catalogEntries,
        key = { _, (addon, catalog) ->
          StreamLibraryStore.catalogKey(addon.baseUrl, catalog)
        },
      ) { index, (addon, catalog) ->
        val key = StreamLibraryStore.catalogKey(addon.baseUrl, catalog)
        val hidden = key in hiddenCatalogs
        Surface(
          shape = RoundedCornerShape(2.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = catalog.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "${addon.manifest.name}  \u2022  ${catalog.type}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            IconButton(
              onClick = { StreamLibraryStore.moveCatalog(context, catalogKeys, key, -1) },
              enabled = index > 0,
            ) {
              Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
            }
            IconButton(
              onClick = { StreamLibraryStore.moveCatalog(context, catalogKeys, key, 1) },
              enabled = index < catalogEntries.lastIndex,
            ) {
              Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
            }
            Switch(
              checked = !hidden,
              onCheckedChange = { show ->
                StreamLibraryStore.setCatalogHidden(context, addon.baseUrl, catalog, !show)
              },
            )
          }
        }
      }
    }

    item(key = "cache-header") {
      StreamSectionHeader(title = "Cache")
    }
    item(key = "cache-clear") {
      OutlinedButton(
        onClick = {
          StremioClient.clearPosterCache()
          Toast.makeText(context, "Poster cache cleared", Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp)
          .height(52.dp),
        shape = MaterialTheme.shapes.large,
      ) {
        Text("Clear poster cache")
      }
    }

  }
}
