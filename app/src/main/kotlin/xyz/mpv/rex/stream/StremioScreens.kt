package xyz.mpv.rex.stream

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import xyz.mpv.rex.database.entities.PlaybackStateEntity
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.presentation.components.amoledAwareCardBorder
import xyz.mpv.rex.presentation.components.amoledAwareCardColor
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.components.BrowserTopBar
import xyz.mpv.rex.ui.browser.components.ContentSurfaceContainer
import xyz.mpv.rex.ui.browser.components.rememberHeaderNestedScroll
import xyz.mpv.rex.ui.browser.states.EmptyState
import xyz.mpv.rex.ui.browser.states.LoadingState
import xyz.mpv.rex.ui.preferences.PreferencesScreen
import xyz.mpv.rex.ui.utils.LocalBackStack

// ------------------------------------------------------------------ routes

sealed interface StreamRoute {
  data object Home : StreamRoute
  data object Search : StreamRoute
  data object Settings : StreamRoute
  data class Configure(val addonBaseUrl: String) : StreamRoute
  data class CatalogAll(val addonBaseUrl: String, val catalogType: String, val catalogId: String) :
    StreamRoute
  data class Details(val preview: StremioMetaPreview) : StreamRoute
  data class Streams(
    val type: String,
    val id: String,
    val title: String,
    val preview: StremioMetaPreview? = null,
    val episodeLabel: String? = null,
  ) : StreamRoute
}

// ------------------------------------------------------------------ shared UI

/** New Stremio logo: blue-to-purple gradient diamond with a white play triangle. */
@Composable
internal fun StremioLogoIcon(modifier: Modifier = Modifier) {
  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    // Diamond (rotated square) with lightly rounded corners.
    val points = listOf(
      Offset(w * 0.50f, h * 0.02f),
      Offset(w * 0.98f, h * 0.50f),
      Offset(w * 0.50f, h * 0.98f),
      Offset(w * 0.02f, h * 0.50f),
    )
    val corner = w * 0.10f
    val diamond = Path().apply {
      for (i in points.indices) {
        val prev = points[(i + points.size - 1) % points.size]
        val curr = points[i]
        val next = points[(i + 1) % points.size]
        fun toward(from: Offset, to: Offset): Offset {
          val dx = to.x - from.x
          val dy = to.y - from.y
          val len = kotlin.math.hypot(dx, dy)
          return Offset(from.x + dx / len * corner, from.y + dy / len * corner)
        }
        val start = toward(curr, prev)
        val end = toward(curr, next)
        if (i == 0) moveTo(start.x, start.y) else lineTo(start.x, start.y)
        quadraticBezierTo(curr.x, curr.y, end.x, end.y)
      }
      close()
    }
    drawPath(
      diamond,
      brush = Brush.linearGradient(
        colors = listOf(Color(0xFF1155D9), Color(0xFF7B5BF5)),
        start = Offset(0f, 0f),
        end = Offset(w, h),
      ),
    )
    val triangle = Path().apply {
      moveTo(w * 0.41f, h * 0.35f)
      lineTo(w * 0.67f, h * 0.50f)
      lineTo(w * 0.41f, h * 0.65f)
      close()
    }
    drawPath(triangle, color = Color.White)
  }
}

@Composable
internal fun streamScaffoldColor(): Color =
  if (MaterialTheme.colorScheme.background == Color.Black) {
    Color.Black
  } else {
    MaterialTheme.colorScheme.surfaceContainer
  }

@Composable
internal fun streamSheetColor(): Color =
  if (MaterialTheme.colorScheme.background == Color.Black) {
    Color.Black
  } else {
    MaterialTheme.colorScheme.surface
  }

@Composable
internal fun StreamSectionHeader(title: String, modifier: Modifier = Modifier) {
  Text(
    text = title,
    style = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.primary,
    fontWeight = FontWeight.Bold,
    modifier = modifier
      .fillMaxWidth()
      .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
  )
}

@Composable
internal fun PosterImage(
  url: String?,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  contentScale: ContentScale = ContentScale.Crop,
) {
  val bitmap by produceState<android.graphics.Bitmap?>(null, url) {
    value = if (url.isNullOrBlank()) null else StremioClient.loadPoster(url)
  }
  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    val current = bitmap
    if (current != null) {
      Image(
        bitmap = current.asImageBitmap(),
        contentDescription = contentDescription,
        modifier = Modifier.fillMaxSize(),
        contentScale = contentScale,
      )
    } else {
      Icon(
        Icons.Filled.Movie,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(32.dp),
      )
    }
  }
}

/**
 * Title name logo for the details header. Shows the meta `logo` image when
 * the addon provides one; while it loads, or if it is missing/fails, the
 * title name is shown as large bold text instead.
 */
@Composable
private fun TitleLogo(
  logoUrl: String?,
  title: String,
  modifier: Modifier = Modifier,
) {
  val logoState by produceState<Pair<Boolean, android.graphics.Bitmap?>>(
    false to null,
    logoUrl,
  ) {
    value = if (logoUrl.isNullOrBlank()) {
      true to null
    } else {
      true to StremioClient.loadPoster(logoUrl)
    }
  }
  val (logoLoaded, logoBitmap) = logoState
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    if (logoBitmap != null) {
      Image(
        bitmap = logoBitmap.asImageBitmap(),
        contentDescription = title,
        contentScale = ContentScale.Fit,
        alignment = Alignment.Center,
        modifier = Modifier
          .fillMaxWidth()
          .height(64.dp),
      )
    } else if (logoLoaded) {
      Text(
        text = title,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

/**
 * Watching is not watched: a saved position with time still remaining
 * is in progress and must never carry the watched tick, even when an
 * older auto/manual mark is still stored for the title.
 */
private fun PlaybackStateEntity?.isWatchingInProgress(): Boolean =
  this != null && lastPosition > 0 && timeRemaining > 0

/** Truly finished playback: reached the end, nothing remaining. */
private fun PlaybackStateEntity?.isFinishedPlayback(): Boolean =
  this != null && hasBeenWatched && timeRemaining <= 0

/** Watched keys (meta + video) whose playback is currently in progress. */
private fun inProgressWatchedKeys(
  items: List<ContinueWatchingItem>,
  progressByIdentity: Map<String, PlaybackStateEntity>,
): Set<String> = items
  .filter { progressByIdentity[it.identity].isWatchingInProgress() }
  .flatMap {
    listOf(
      StreamLibraryStore.watchedKey(it.type, it.metaId),
      StreamLibraryStore.watchedKey(it.type, it.videoId),
    )
  }
  .toSet()

/** In-progress watched keys for pages that do not already load them. */
@Composable
private fun rememberInProgressWatchedKeys(): Set<String> {
  val continueItems by StreamLibraryStore.continueWatching.collectAsState()
  val playbackRepository = koinInject<PlaybackStateRepository>()
  val playbackStates by playbackRepository.observeAllPlaybackStates()
    .collectAsState(initial = emptyList())
  return remember(continueItems, playbackStates) {
    inProgressWatchedKeys(
      continueItems,
      playbackStates.associateBy { it.mediaTitle },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MetaCard(
  preview: StremioMetaPreview,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  inProgress: Boolean = false,
  onClick: () -> Unit,
) {
  val watched by StreamLibraryStore.watched.collectAsState()
  Column(
    modifier = modifier.combinedClickable(
      onClick = onClick,
      onLongClick = onLongClick,
    ),
  ) {
    Box {
      PosterImage(
        url = preview.poster,
        contentDescription = preview.name,
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(2f / 3f)
          .clip(RoundedCornerShape(14.dp)),
      )
      // Year and rating as separate pills on the poster: rating gets
      // a gold star, both sit on a dark glass pill with a hairline
      // border so they stay readable on bright posters too.
      val year = preview.releaseInfo?.takeIf { it.isNotBlank() }
      val rating = preview.imdbRating?.takeIf { it.isNotBlank() }
      if (year != null || rating != null) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(start = 6.dp, top = 6.dp, end = 34.dp),
        ) {
          if (rating != null) {
            Text(
              text = "★ $rating",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color = Color(0xFFFFC94D),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
          if (year != null) {
            Text(
              text = year,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Medium,
              color = Color.White,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
      }
      if (!inProgress &&
        StreamLibraryStore.watchedKey(preview.type, preview.id) in watched
      ) {
        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .size(22.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(MaterialTheme.colorScheme.primary),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            Icons.Filled.Check,
            contentDescription = "Watched",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(14.dp),
          )
        }
      }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = preview.name,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      minLines = 2,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.fillMaxWidth().height(40.dp),
    )
  }
}

@Composable
internal fun StreamErrorBanner(message: String) {
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = MaterialTheme.colorScheme.errorContainer,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 3.dp),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onErrorContainer,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
  }
}

// ------------------------------------------------------------------ tab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamTabContent() {
  val context = LocalContext.current
  val backStack = LocalBackStack.current
  val navigationBarHeight = LocalNavigationBarHeight.current

  LaunchedEffect(Unit) {
    StremioStore.ensureLoaded(context)
    StreamLibraryStore.ensureLoaded(context)
  }
  val addons by StremioStore.addons.collectAsState()

  val stack = remember { mutableStateListOf<StreamRoute>(StreamRoute.Home) }
  val route = stack.last()
  // Double-tap guard: pushing the route already on top is a no-op, so a
  // fast double tap never stacks the same page twice.
  fun push(next: StreamRoute) {
    if (stack.lastOrNull() != next) stack.add(next)
  }
  var refreshTick by remember { mutableIntStateOf(0) }

  BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

  val title = when (route) {
    is StreamRoute.Home -> "StreaM"
    is StreamRoute.Search -> "Search"
    is StreamRoute.Settings -> "StreaM Settings"
    is StreamRoute.Configure -> {
      val addon = addons.firstOrNull { it.baseUrl == route.addonBaseUrl }
      if (addon != null) "Configure ${addon.manifest.name}" else "Configure addon"
    }
    is StreamRoute.CatalogAll -> {
      val addon = addons.firstOrNull { it.baseUrl == route.addonBaseUrl }
      addon?.manifest?.catalogs
        ?.firstOrNull { it.type == route.catalogType && it.id == route.catalogId }
        ?.name ?: "Catalog"
    }
    is StreamRoute.Details -> route.preview.name
    is StreamRoute.Streams -> "Streams"
  }

  val topAppBarState = rememberTopAppBarState()
  val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

  Scaffold(
    modifier = Modifier.nestedScroll(rememberHeaderNestedScroll(scrollBehavior)),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    containerColor = streamScaffoldColor(),
    topBar = {
      BrowserTopBar(
        title = title,
        scrollBehavior = scrollBehavior,
        isInSelectionMode = false,
        selectedCount = 0,
        totalCount = 0,
        onBackClick = if (stack.size > 1) {
          { stack.removeAt(stack.lastIndex) }
        } else {
          null
        },
        onCancelSelection = { },
        onSortClick = null,
        onSearchClick = if (route is StreamRoute.Home && addons.any { it.enabled }) {
          { push(StreamRoute.Search) }
        } else {
          null
        },
        // Only one settings entry per page: the Stremio logo opens StreaM
        // settings; the app Preferences gear shows only on that page.
        onSettingsClick = if (route is StreamRoute.Settings) {
          { backStack.add(PreferencesScreen) }
        } else {
          null
        },
        onDeleteClick = null,
        onRenameClick = null,
        isSingleSelection = false,
        onInfoClick = null,
        onPlayClick = null,
        onSelectAll = null,
        onInvertSelection = null,
        onDeselectAll = null,
        additionalActions = {
          if (route is StreamRoute.Home && addons.any { it.enabled }) {
            IconButton(onClick = { refreshTick++ }) {
              Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
          }
          if (route !is StreamRoute.Settings && route !is StreamRoute.Configure) {
            IconButton(onClick = { push(StreamRoute.Settings) }) {
              StremioLogoIcon(
                modifier = Modifier
                  .semantics { contentDescription = "StreaM settings" }
                  .size(32.dp),
              )
            }
          }
        },
      )
    },
  ) { padding ->
    ContentSurfaceContainer(
      navigationBarHeight = navigationBarHeight,
      modifier = Modifier.padding(
        PaddingValues(
          start = padding.calculateStartPadding(LocalLayoutDirection.current),
          top = padding.calculateTopPadding(),
          end = padding.calculateEndPadding(LocalLayoutDirection.current),
          bottom = 0.dp,
        ),
      ),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(streamSheetColor()),
      ) {
        when (route) {
          is StreamRoute.Home -> StreamHome(
            addons = addons,
            refreshTick = refreshTick,
            onOpenCatalog = { addon, catalog ->
              push(StreamRoute.CatalogAll(addon.baseUrl, catalog.type, catalog.id))
            },
            onOpenDetails = { push(StreamRoute.Details(it)) },
            onOpenSettings = { push(StreamRoute.Settings) },
            onOpenStreams = { item ->
              push(
                StreamRoute.Streams(
                  item.type, item.videoId, item.title, item.toPreview(), item.episodeLabel,
                ),
              )
            },
          )
          is StreamRoute.Search -> StreamSearch(
            addons = addons.filter { it.enabled },
            onOpenDetails = { push(StreamRoute.Details(it)) },
          )
          is StreamRoute.Settings -> StreamSettings(
            addons = addons,
            onConfigure = { push(StreamRoute.Configure(it.baseUrl)) },
          )
          is StreamRoute.Configure -> {
            val addon = addons.firstOrNull { it.baseUrl == route.addonBaseUrl }
            if (addon == null) {
              EmptyState(
                icon = Icons.Filled.Movie,
                title = "Addon not available",
                message = "This addon is no longer in your list.",
              )
            } else {
              StreamConfigure(
                addon = addon,
                onDone = { stack.removeAt(stack.lastIndex) },
              )
            }
          }
          is StreamRoute.CatalogAll -> {
            val addon = addons.firstOrNull { it.baseUrl == route.addonBaseUrl }
            val catalog = addon?.manifest?.catalogs
              ?.firstOrNull { it.type == route.catalogType && it.id == route.catalogId }
            if (addon == null || catalog == null) {
              EmptyState(
                icon = Icons.Filled.Movie,
                title = "Catalog not available",
                message = "This addon or catalog is no longer available.",
              )
            } else {
              StreamCatalogAll(
                addon = addon,
                catalog = catalog,
                onOpenDetails = { push(StreamRoute.Details(it)) },
              )
            }
          }
          is StreamRoute.Details -> StreamDetails(
            preview = route.preview,
            addons = addons.filter { it.enabled },
            onOpenStreams = { type, id, streamTitle, preview, episodeLabel ->
              push(StreamRoute.Streams(type, id, streamTitle, preview, episodeLabel))
            },
          )
          is StreamRoute.Streams -> StreamStreams(
            type = route.type,
            id = route.id,
            title = route.title,
            addons = addons.filter { it.enabled },
            preview = route.preview,
            episodeLabel = route.episodeLabel,
          )
        }
      }
    }
  }
}

// ------------------------------------------------------------------ home

private data class CatalogRow(
  val addon: StremioAddon,
  val catalog: StremioCatalogDef,
  val items: List<StremioMetaPreview>,
  val error: String?,
)

@Composable
private fun StreamHome(
  addons: List<StremioAddon>,
  refreshTick: Int,
  onOpenCatalog: (StremioAddon, StremioCatalogDef) -> Unit,
  onOpenDetails: (StremioMetaPreview) -> Unit,
  onOpenSettings: () -> Unit,
  onOpenStreams: (ContinueWatchingItem) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val enabledAddons = addons.filter { it.enabled }
  val hiddenCatalogs by StreamLibraryStore.hiddenCatalogs.collectAsState()
  val continueItems by StreamLibraryStore.continueWatching.collectAsState()
  val lastUsedLinks by StreamLibraryStore.lastUsedStreams.collectAsState()
  val libraryItems by StreamLibraryStore.library.collectAsState()
  val playbackRepository = koinInject<PlaybackStateRepository>()
  val playbackStates by playbackRepository.observeAllPlaybackStates()
    .collectAsState(initial = emptyList())
  val progressByIdentity = remember(playbackStates) {
    playbackStates.associateBy { it.mediaTitle }
  }
  val watchedKeys by StreamLibraryStore.watched.collectAsState()
  var starting by remember { mutableStateOf(false) }
  // Everything played in StreaM belongs in Continue Watching: recover
  // titles that only exist in history (played before this row existed,
  // or auto-removed when finished by older builds) from their saved
  // poster/title/playback identity.
  val recentlyPlayedRepository = koinInject<RecentlyPlayedRepository>()
  val historyEntries by recentlyPlayedRepository.observeRecentlyPlayed(100)
    .collectAsState(initial = emptyList())
  LaunchedEffect(historyEntries) {
    val recovered = historyEntries.mapNotNull { entry ->
      val key = entry.playbackKey ?: return@mapNotNull null
      if (!key.startsWith("stream_")) return@mapNotNull null
      val rest = key.removePrefix("stream_")
      val type = rest.substringBefore('_')
      val videoId = rest.substringAfter('_', "")
      if (type.isBlank() || videoId.isBlank()) return@mapNotNull null
      // Episode ids look like tt1234567:1:2; the series id drops the
      // season/episode tail. Movie ids are used as-is.
      val parts = videoId.split(':')
      val metaId = if (parts.size >= 3 &&
        parts[parts.size - 1].toIntOrNull() != null &&
        parts[parts.size - 2].toIntOrNull() != null
      ) {
        parts.dropLast(2).joinToString(":")
      } else {
        videoId
      }
      ContinueWatchingItem(
        metaId = metaId,
        type = type,
        videoId = videoId,
        title = entry.videoTitle?.takeIf { it.isNotBlank() } ?: entry.fileName,
        episodeLabel = entry.videoTitle?.takeIf { type == "series" && it.isNotBlank() },
        poster = entry.posterUrl,
        background = entry.posterUrl,
        streamUrl = entry.filePath.takeIf {
          it.startsWith("http://") || it.startsWith("https://")
        },
        streamName = null,
        addonBaseUrl = "",
        addonName = "",
        updatedAt = entry.timestamp,
      )
    }
    if (recovered.isNotEmpty()) {
      StreamLibraryStore.backfillContinue(context, recovered)
    }
  }
  // Finished titles stay in Continue Watching with a Watched mark;
  // only the user's long-press Remove takes them out. Watching (a
  // saved position with time remaining) is not watched: no tick on
  // the poster or the CW card, and any stale stored mark is cleared
  // until playback truly finishes.
  val inProgressKeys = remember(continueItems, progressByIdentity) {
    inProgressWatchedKeys(continueItems, progressByIdentity)
  }
  LaunchedEffect(continueItems, progressByIdentity) {
    continueItems.forEach { item ->
      val state = progressByIdentity[item.identity] ?: return@forEach
      if (state.isWatchingInProgress()) {
        if (StreamLibraryStore.isWatched(item.type, item.videoId)) {
          StreamLibraryStore.setWatched(context, item.type, item.videoId, false, manual = false)
        }
        if (item.metaId != item.videoId &&
          StreamLibraryStore.isWatched(item.type, item.metaId)
        ) {
          StreamLibraryStore.setWatched(context, item.type, item.metaId, false, manual = false)
        }
      } else if (state.isFinishedPlayback() &&
        !StreamLibraryStore.isWatched(item.type, item.videoId)
      ) {
        // Auto mark: a manual unwatch by the user blocks this.
        StreamLibraryStore.setWatched(context, item.type, item.videoId, true, manual = false)
        if (item.type != "series") {
          StreamLibraryStore.setWatched(context, item.type, item.metaId, true, manual = false)
        }
      }
    }
  }
  val catalogOrder by StreamLibraryStore.catalogOrder.collectAsState()
  val catalogPairs = remember(enabledAddons, hiddenCatalogs, catalogOrder) {
    val pairs = enabledAddons.flatMap { addon ->
      addon.manifest.catalogs
        .filter { it.isBrowsable }
        .filterNot { StreamLibraryStore.catalogKey(addon.baseUrl, it) in hiddenCatalogs }
        .map { addon to it }
    }
    StreamLibraryStore.sortByCatalogOrder(pairs, catalogOrder) { (addon, catalog) ->
      StreamLibraryStore.catalogKey(addon.baseUrl, catalog)
    }
  }
  var rows by remember { mutableStateOf<List<CatalogRow>?>(null) }
  var pendingRows by remember { mutableIntStateOf(0) }

  // Rows arrive one by one: a slow or dead addon must not hold the whole
  // home screen on a loading spinner until its timeout.
  var handledRefreshTick by remember { mutableIntStateOf(refreshTick) }
  LaunchedEffect(catalogPairs, refreshTick) {
    // Only a fresh tap on Refresh bypasses the catalog TTL cache; coming
    // back from Details or another tab reuses it instead of refetching
    // every catalog over the network.
    val forceRefresh = refreshTick != handledRefreshTick
    handledRefreshTick = refreshTick
    rows = null
    pendingRows = catalogPairs.size
    val slots = arrayOfNulls<CatalogRow>(catalogPairs.size)
    coroutineScope {
      catalogPairs.forEachIndexed { index, (addon, catalog) ->
        launch {
          slots[index] = try {
            CatalogRow(
              addon, catalog,
              StremioClient.fetchCatalog(
                addon, catalog,
                if ("genre" in catalog.requiredExtraNames) {
                  mapOf("genre" to catalog.genreOptions.first())
                } else {
                  emptyMap()
                },
                forceRefresh = forceRefresh,
              ),
              null,
            )
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            CatalogRow(addon, catalog, emptyList(), e.message ?: "Failed to load")
          }
          rows = slots.filterNotNull()
          pendingRows--
        }
      }
    }
    if (catalogPairs.isEmpty()) rows = emptyList()
  }

  if (addons.isEmpty() && continueItems.isEmpty() && libraryItems.isEmpty()) {
    Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(modifier = Modifier.weight(1f)) {
        EmptyState(
          icon = Icons.Filled.Movie,
          title = "No addons yet",
          message = "Add a Stremio addon manifest URL to browse catalogs and streams here.",
        )
      }
      Button(
        onClick = onOpenSettings,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .padding(bottom = 24.dp)
          .height(56.dp),
        shape = MaterialTheme.shapes.large,
      ) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("Add an addon")
      }
    }
    return
  }
  if (enabledAddons.isEmpty() && continueItems.isEmpty() && libraryItems.isEmpty()) {
    EmptyState(
      icon = Icons.Filled.Movie,
      title = "All addons are disabled",
      message = "Enable an addon in StreaM settings to see its catalogs.",
    )
    return
  }

  val currentRows = rows
  if ((currentRows == null || (currentRows.isEmpty() && pendingRows > 0)) &&
    continueItems.isEmpty() && libraryItems.isEmpty()
  ) {
    LoadingState(
      icon = Icons.Filled.Movie,
      title = "Loading catalogs",
      message = "Please wait",
    )
    return
  }
  val visibleRows = currentRows?.filter { it.items.isNotEmpty() } ?: emptyList()
  val failedRows = currentRows?.filter { it.error != null } ?: emptyList()
  if (visibleRows.isEmpty() && pendingRows == 0 &&
    continueItems.isEmpty() && libraryItems.isEmpty()
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      failedRows.forEach { row ->
        StreamErrorBanner("${row.addon.manifest.name} • ${row.catalog.name}: ${row.error}")
      }
      Box(modifier = Modifier.weight(1f)) {
        EmptyState(
          icon = Icons.Filled.Movie,
          title = "No catalogs loaded",
          message = "Your addons returned no catalog items. Check the addon or refresh.",
        )
      }
    }
    return
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    if (continueItems.isNotEmpty()) {
      item(key = "continue-watching") {
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "Continue Watching")
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
          ) {
            items(continueItems, key = { it.key }) { item ->
              val state = progressByIdentity[item.identity]
              val total = (state?.lastPosition ?: 0) + (state?.timeRemaining ?: 0)
              val progress = if (total > 0) {
                (state?.lastPosition ?: 0).toFloat() / total
              } else {
                0f
              }
              val finished = !state.isWatchingInProgress() &&
                (state.isFinishedPlayback() ||
                  StreamLibraryStore.watchedKey(item.type, item.videoId) in watchedKeys)
              ContinueCard(
                item = item,
                progress = if (finished) 1f else progress,
                remainingSeconds = if (finished) 0 else state?.timeRemaining ?: 0,
                resumeSeconds = if (finished) {
                  0
                } else {
                  state?.lastPosition?.takeIf { it > 3 } ?: 0
                },
                watched = finished,
                onClick = {
                  // The remembered last-used link wins: it carries the
                  // real stream addon/headers, the CW entry alone does not.
                  val lastUsed = lastUsedLinks[lastUsedKey(item.type, item.videoId)]
                  val url = lastUsed?.url ?: item.streamUrl
                  if (url.isNullOrBlank()) {
                    onOpenStreams(item)
                  } else if (!starting) {
                    // Double-tap guard: subtitle fetch can take seconds,
                    // a second tap must not launch the player twice.
                    starting = true
                    scope.launch {
                      try {
                        playStream(
                          context,
                          lastUsed?.toStream() ?: StremioStream(
                            url = url, ytId = null, externalUrl = null, infoHash = null,
                            name = item.streamName, title = null, description = null,
                            addonName = item.addonName,
                            addonBaseUrl = item.addonBaseUrl,
                            videoSizeBytes = null,
                            requestHeaders = item.requestHeaders,
                          ),
                          item.type, item.videoId, item.title,
                          enabledAddons, item.toPreview(), item.episodeLabel,
                        )
                      } finally {
                        starting = false
                      }
                    }
                  }
                },
                onRemove = { StreamLibraryStore.removeContinue(context, item) },
                onOpenStreams = { onOpenStreams(item) },
                onOpenDetails = { onOpenDetails(item.toPreview()) },
              )
            }
          }
          Spacer(modifier = Modifier.height(2.dp))
        }
      }
    }
    if (libraryItems.isNotEmpty()) {
      item(key = "library") {
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "Library")
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
          ) {
            items(libraryItems, key = { "${it.type}-${it.id}" }) { preview ->
              MetaCard(
                preview = preview,
                modifier = Modifier.width(110.dp),
                onLongClick = { StreamLibraryStore.removeFromLibrary(context, preview) },
                inProgress = StreamLibraryStore.watchedKey(preview.type, preview.id) in
                  inProgressKeys,
                onClick = { onOpenDetails(preview) },
              )
            }
          }
          Spacer(modifier = Modifier.height(2.dp))
        }
      }
    }
    failedRows.forEach { row ->
      item(key = "error-${row.addon.baseUrl}-${row.catalog.type}-${row.catalog.id}") {
        StreamErrorBanner("${row.addon.manifest.name} • ${row.catalog.name}: ${row.error}")
      }
    }
    items(
      visibleRows,
      key = { "${it.addon.baseUrl}-${it.catalog.type}-${it.catalog.id}" },
    ) { row ->
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          StreamSectionHeader(
            title = "${row.catalog.name} • ${row.addon.manifest.name}",
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = { onOpenCatalog(row.addon, row.catalog) }) {
            Text("See all")
          }
        }
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
          items(row.items, key = { "${it.type}-${it.id}" }) { preview ->
            MetaCard(
              preview = preview,
              modifier = Modifier.width(110.dp),
              inProgress = StreamLibraryStore.watchedKey(preview.type, preview.id) in
                inProgressKeys,
              onClick = { onOpenDetails(preview) },
            )
          }
        }
        Spacer(modifier = Modifier.height(2.dp))
      }
    }
  }
  // Continue Watching play tap: MD3 rotating indicator over the home
  // UI while the stream resolves and the player opens.
  StreamStartingOverlay(visible = starting)
}

// ------------------------------------------------------------------ continue watching

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(
  item: ContinueWatchingItem,
  progress: Float,
  remainingSeconds: Int,
  resumeSeconds: Int = 0,
  watched: Boolean = false,
  onClick: () -> Unit,
  onRemove: () -> Unit,
  onOpenStreams: () -> Unit,
  onOpenDetails: () -> Unit,
) {
  var showMenu by remember { mutableStateOf(false) }
  Column(
    modifier = Modifier
      .width(150.dp)
      .combinedClickable(onClick = onClick, onLongClick = { showMenu = true }),
  ) {
    Box {
      PosterImage(
        url = item.background ?: item.poster,
        contentDescription = item.title,
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(16f / 9f)
          .clip(RoundedCornerShape(14.dp)),
      )
      Box(
        modifier = Modifier
          .align(Alignment.Center)
          .size(36.dp)
          .clip(androidx.compose.foundation.shape.CircleShape)
          .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          Icons.Filled.PlayArrow,
          contentDescription = "Resume",
          tint = Color.White,
          modifier = Modifier.size(22.dp),
        )
      }
      if (watched) {
        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .size(24.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Color.Black.copy(alpha = 0.55f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            Icons.Filled.Check,
            contentDescription = "Watched",
            tint = Color.White,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      if (progress > 0f) {
        LinearProgressIndicator(
          progress = { progress.coerceIn(0f, 1f) },
          modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .height(4.dp),
        )
      }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = item.episodeLabel ?: item.title,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (watched) {
      Text(
        text = "Watched",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        maxLines = 1,
      )
    } else if (resumeSeconds > 0 || remainingSeconds > 0) {
      Text(
        text = listOfNotNull(
          resumeSeconds.takeIf { it > 0 }
            ?.let { "Resume at ${formatResumePosition(it)}" },
          remainingSeconds.takeIf { it > 0 }
            ?.let { "${formatRemaining(it)} left" },
        ).joinToString("  •  "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        maxLines = 1,
      )
    }
  }
  if (showMenu) {
    AlertDialog(
      onDismissRequest = { showMenu = false },
      title = { Text(item.episodeLabel ?: item.title) },
      text = { Text("Resume, pick another stream, or remove this from Continue Watching.") },
      confirmButton = {
        TextButton(onClick = { showMenu = false; onClick() }) { Text("Resume") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { showMenu = false; onOpenDetails() }) { Text("Details") }
          TextButton(onClick = { showMenu = false; onOpenStreams() }) { Text("Streams") }
          TextButton(onClick = { showMenu = false; onRemove() }) { Text("Remove") }
        }
      },
    )
  }
}

private fun formatRemaining(seconds: Int): String {
  val hours = seconds / 3600
  val minutes = (seconds % 3600) / 60
  return when {
    hours > 0 -> "${hours}h ${minutes}m"
    minutes > 0 -> "${minutes}m"
    else -> "${seconds}s"
  }
}

// ------------------------------------------------------------------ catalog all

@Composable
private fun StreamCatalogAll(
  addon: StremioAddon,
  catalog: StremioCatalogDef,
  onOpenDetails: (StremioMetaPreview) -> Unit,
) {
  val inProgressKeys = rememberInProgressWatchedKeys()
  var items by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf<List<StremioMetaPreview>?>(null)
  }
  var error by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf<String?>(null)
  }
  var loadingMore by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf(false)
  }
  var canLoadMore by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf(false)
  }
  var reloadKey by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableIntStateOf(0)
  }
  var selectedGenre by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf(
      if ("genre" in catalog.requiredExtraNames) catalog.genreOptions.firstOrNull() else null
    )
  }
  val scope = rememberCoroutineScope()

  fun catalogExtras(skip: Int = 0): Map<String, String> = buildMap {
    selectedGenre?.let { put("genre", it) }
    if (skip > 0) put("skip", skip.toString())
  }

  LaunchedEffect(addon.baseUrl, catalog.type, catalog.id, selectedGenre, reloadKey) {
    items = null
    error = null
    try {
      val first = StremioClient.fetchCatalog(addon, catalog, catalogExtras())
      items = first
      canLoadMore = catalog.supportsSkip && first.isNotEmpty()
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      error = e.message ?: "Failed to load catalog"
      items = emptyList()
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    if (catalog.supportsGenre) {
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if ("genre" !in catalog.requiredExtraNames) {
          item(key = "genre-all") {
            FilterChip(
              selected = selectedGenre == null,
              onClick = { selectedGenre = null },
              label = { Text("All genres") },
            )
          }
        }
        items(catalog.genreOptions, key = { it }) { genre ->
          FilterChip(
            selected = selectedGenre == genre,
            onClick = { selectedGenre = genre },
            label = { Text(genre) },
          )
        }
      }
    }
    error?.let { StreamErrorBanner(it) }
    val current = items
    when {
      current == null -> LoadingState(
        icon = Icons.Filled.Movie,
        title = "Loading",
        message = "Please wait",
      )
      current.isEmpty() -> Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        EmptyState(
          icon = Icons.Filled.Movie,
          title = "Nothing here",
          message = if (error != null) {
            "This catalog could not be loaded."
          } else {
            "This catalog returned no items."
          },
        )
        if (error != null) {
          OutlinedButton(onClick = { reloadKey++ }) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Retry")
          }
        }
      }
      else -> {
        LazyVerticalGrid(
          columns = GridCells.Fixed(3),
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          gridItems(current, key = { "${it.type}-${it.id}" }) { preview ->
            MetaCard(
              preview = preview,
              inProgress = StreamLibraryStore.watchedKey(preview.type, preview.id) in
                inProgressKeys,
              onClick = { onOpenDetails(preview) },
            )
          }
        }
        if (canLoadMore) {
          Button(
            onClick = {
              if (loadingMore) return@Button
              loadingMore = true
              val genreAtStart = selectedGenre
              scope.launch {
                try {
                  val more = StremioClient.fetchCatalog(
                    addon,
                    catalog,
                    catalogExtras(skip = current.size),
                  )
                  // Genre changed (or list reloaded) meanwhile: the
                  // stale page must not append to the new list.
                  if (selectedGenre == genreAtStart && items == current) {
                    val merged = (current + more).distinctBy { "${it.type}-${it.id}" }
                    items = merged
                    canLoadMore = more.isNotEmpty() && merged.size > current.size
                  }
                } catch (e: kotlinx.coroutines.CancellationException) {
                  throw e
                } catch (e: Exception) {
                  if (selectedGenre == genreAtStart) {
                    error = e.message ?: "Failed to load more"
                  }
                } finally {
                  loadingMore = false
                }
              }
            },
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 12.dp)
              .height(52.dp),
            shape = MaterialTheme.shapes.large,
          ) {
            if (loadingMore) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = MaterialTheme.colorScheme.onPrimary,
              )
              Spacer(modifier = Modifier.width(8.dp))
            }
            Text("Load more")
          }
        }
      }
    }
  }
}

// ------------------------------------------------------------------ search

@Composable
private fun StreamSearch(
  addons: List<StremioAddon>,
  onOpenDetails: (StremioMetaPreview) -> Unit,
) {
  val context = LocalContext.current
  var query by remember { mutableStateOf("") }
  var searching by remember { mutableStateOf(false) }
  var suggesting by remember { mutableStateOf(false) }
  var suggestions by remember { mutableStateOf<List<StremioMetaPreview>>(emptyList()) }
  var results by remember { mutableStateOf<List<StremioMetaPreview>?>(null) }
  var searchError by remember { mutableStateOf<String?>(null) }
  var submittedQuery by remember { mutableStateOf("") }
  var typeFilter by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val inProgressKeys = rememberInProgressWatchedKeys()
  val recentSearches by StremioStore.recentSearches.collectAsState()

  val searchCatalogs = remember(addons) {
    addons.flatMap { addon ->
      addon.manifest.catalogs.filter { it.supportsSearch }.map { addon to it }
    }
  }

  /** Ranked results plus whether every search catalog failed. */
  suspend fun fetchRanked(
    searchQuery: String,
  ): Pair<List<StremioMetaPreview>, Boolean> {
    val outcomes = coroutineScope {
      searchCatalogs.map { (addon, catalog) ->
        async {
          try {
            // One dead addon must not hold the whole search for its
            // full retry budget; 10s per catalog, then it counts as
            // failed and the rest still show.
            val found = withTimeoutOrNull(10_000L) {
              StremioClient.fetchCatalog(
                addon, catalog, mapOf("search" to searchQuery),
              )
            }
            if (found == null) {
              emptyList<StremioMetaPreview>() to false
            } else {
              found to true
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            emptyList<StremioMetaPreview>() to false
          }
        }
      }.awaitAll()
    }
    val allFailed = outcomes.isNotEmpty() && outcomes.none { it.second }
    // Ranking normalizes every title; keep it off the main thread.
    val ranked = withContext(Dispatchers.Default) {
      rankSearchResults(outcomes.flatMap { it.first }, searchQuery)
    }
    return ranked to allFailed
  }

  // Generation + job guards: a slow earlier search/suggestion must
  // never overwrite a newer one's state.
  var searchJob by remember { mutableStateOf<Job?>(null) }
  var searchGeneration by remember { mutableStateOf(0) }
  var suggestionJob by remember { mutableStateOf<Job?>(null) }
  var suggestionGeneration by remember { mutableStateOf(0) }

  fun runSearch(searchQuery: String) {
    val trimmed = searchQuery.trim()
    if (trimmed.isEmpty()) return
    if (searchCatalogs.isEmpty()) {
      Toast.makeText(
        context,
        "None of your addons support search",
        Toast.LENGTH_LONG,
      ).show()
      return
    }
    query = trimmed
    submittedQuery = trimmed
    typeFilter = null
    searching = true
    searchError = null
    suggestions = emptyList()
    suggestionJob?.cancel()
    suggestionGeneration++
    StremioStore.addRecentSearch(context, trimmed)
    val generation = ++searchGeneration
    searchJob?.cancel()
    searchJob = scope.launch {
      val (ranked, allFailed) = fetchRanked(trimmed)
      if (generation == searchGeneration) {
        results = ranked
        searchError = if (allFailed) {
          "None of your addons responded. Check your connection and try again."
        } else {
          null
        }
        searching = false
      }
    }
  }

  // Live suggestions while typing: debounced, ranked the same way as full
  // results, and cancelled as soon as the query changes again.
  LaunchedEffect(query) {
    val trimmed = query.trim()
    if (trimmed.length < 2 || trimmed == submittedQuery || searchCatalogs.isEmpty()) {
      suggestionJob?.cancel()
      suggestionGeneration++
      suggestions = emptyList()
      suggesting = false
      return@LaunchedEffect
    }
    suggesting = true
    delay(350)
    suggestionJob?.cancel()
    val generation = ++suggestionGeneration
    suggestionJob = scope.launch {
      val (ranked, _) = fetchRanked(trimmed)
      if (generation == suggestionGeneration && query.trim() == trimmed) {
        suggestions = ranked.take(8)
        suggesting = false
      }
    }
  }

  val showSuggestions = query.trim().length >= 2 && query.trim() != submittedQuery
  val current = results
  val filtered = current?.filter { typeFilter == null || it.type == typeFilter }

  Column(modifier = Modifier.fillMaxSize()) {
    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = { Text("Search movies and series") },
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
      trailingIcon = if (query.isNotEmpty()) {
        {
          IconButton(onClick = {
            searchJob?.cancel()
            searchGeneration++
            suggestionJob?.cancel()
            suggestionGeneration++
            searching = false
            suggesting = false
            searchError = null
            query = ""
            submittedQuery = ""
            results = null
            suggestions = emptyList()
          }) {
            Icon(Icons.Filled.Close, contentDescription = "Clear search")
          }
        }
      } else {
        null
      },
      singleLine = true,
      shape = MaterialTheme.shapes.large,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 4.dp),
    )
    Button(
      onClick = { runSearch(query) },
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .height(52.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      if (searching) {
        CircularProgressIndicator(
          modifier = Modifier.size(20.dp),
          color = MaterialTheme.colorScheme.onPrimary,
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text("Search")
    }
    when {
      showSuggestions -> {
        if (suggesting && suggestions.isEmpty()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "Finding suggestions",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.outline,
            )
          }
        }
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          items(suggestions, key = { "${it.addonBaseUrl}-${it.type}-${it.id}" }) { preview ->
            SuggestionRow(
              preview = preview,
              onClick = {
                StremioStore.addRecentSearch(context, query.trim())
                onOpenDetails(preview)
              },
            )
          }
        }
      }
      query.isBlank() && current == null -> {
        if (recentSearches.isEmpty()) {
          EmptyState(
            icon = Icons.Filled.Search,
            title = "Search StreaM",
            message = "Search across your addons' catalogs.",
          )
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            item(key = "recent-header") {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                StreamSectionHeader(title = "Recent searches", modifier = Modifier.weight(1f))
                TextButton(onClick = { StremioStore.clearRecentSearches(context) }) {
                  Text("Clear")
                }
              }
            }
            items(recentSearches, key = { it }) { recent ->
              Surface(
                shape = RoundedCornerShape(2.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { runSearch(recent) },
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(20.dp),
                  )
                  Spacer(modifier = Modifier.width(12.dp))
                  Text(
                    text = recent,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
      searching && current == null -> LoadingState(
        icon = Icons.Filled.Search,
        title = "Searching",
        message = "Please wait",
      )
      current == null -> EmptyState(
        icon = Icons.Filled.Search,
        title = "Search StreaM",
        message = "Search across your addons' catalogs.",
      )
      current.isEmpty() -> EmptyState(
        icon = Icons.Filled.Search,
        title = if (searchError != null) "Search failed" else "No results",
        message = searchError ?: "Nothing matched your search in your addons.",
      )
      else -> Column(modifier = Modifier.fillMaxSize()) {
        val types = current.map { it.type }.distinct()
        if (types.size > 1) {
          LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            item(key = "all") {
              FilterChip(
                selected = typeFilter == null,
                onClick = { typeFilter = null },
                label = { Text("All") },
              )
            }
            items(types, key = { it }) { type ->
              FilterChip(
                selected = typeFilter == type,
                onClick = { typeFilter = type },
                label = { Text(type.replaceFirstChar { it.uppercase() }) },
              )
            }
          }
        }
        if (filtered.isNullOrEmpty()) {
          EmptyState(
            icon = Icons.Filled.Search,
            title = "No results",
            message = "Nothing of this type matched your search.",
          )
        } else {
          LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            gridItems(filtered, key = { "${it.addonBaseUrl}-${it.type}-${it.id}" }) { preview ->
              MetaCard(
                preview = preview,
                inProgress = StreamLibraryStore.watchedKey(preview.type, preview.id) in
                  inProgressKeys,
                onClick = { onOpenDetails(preview) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SuggestionRow(
  preview: StremioMetaPreview,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = MaterialTheme.colorScheme.surface,
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onClick() },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PosterImage(
        url = preview.poster,
        contentDescription = preview.name,
        modifier = Modifier
          .size(width = 36.dp, height = 54.dp)
          .clip(RoundedCornerShape(6.dp)),
      )
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = preview.name,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val metaLine = listOfNotNull(
          preview.type.replaceFirstChar { it.uppercase() },
          preview.releaseInfo,
          preview.imdbRating?.let { "★ $it" },
        ).joinToString("  •  ")
        Text(
          text = metaLine,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        if (preview.type == "series") Icons.Filled.Tv else Icons.Filled.Movie,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.outline,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

// ------------------------------------------------------------------ details

@Composable
/**
 * Primary-button label for a title/episode with a remembered last-used
 * link. Finished titles (watched, nothing remaining) play again from
 * the start — the player itself does not seek back into a finished
 * title — anything partly watched resumes at the saved position.
 */
private fun resumeButtonLabel(
  lastPosition: Int?,
  timeRemaining: Int?,
  hasBeenWatched: Boolean,
  suffix: String,
): String = when {
  hasBeenWatched && (timeRemaining ?: 0) <= 0 -> "Play again$suffix"
  (lastPosition ?: 0) > 3 ->
    "Resume$suffix at ${formatResumePosition(lastPosition ?: 0)}"
  else -> "Play$suffix"
}

/** One-tap resume of the last used link, with Streams kept one tap away. */
@Composable
private fun LastUsedResumeButtons(
  resumeLabel: String,
  streamsLabel: String,
  onResume: () -> Unit,
  onStreams: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Button(
      onClick = onResume,
      modifier = Modifier.fillMaxWidth().height(56.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Icon(Icons.Filled.PlayArrow, contentDescription = null)
      Spacer(modifier = Modifier.width(8.dp))
      Text(resumeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    OutlinedButton(
      onClick = onStreams,
      modifier = Modifier.fillMaxWidth().height(48.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Text(streamsLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

@Composable
private fun StreamDetails(
  preview: StremioMetaPreview,
  addons: List<StremioAddon>,
  onOpenStreams: (
    type: String, id: String, title: String,
    preview: StremioMetaPreview, episodeLabel: String?,
  ) -> Unit,
) {
  val context = LocalContext.current
  val libraryItems by StreamLibraryStore.library.collectAsState()
  val watchedKeys by StreamLibraryStore.watched.collectAsState()
  val continueItems by StreamLibraryStore.continueWatching.collectAsState()
  val lastUsedLinks by StreamLibraryStore.lastUsedStreams.collectAsState()
  val playbackRepository = koinInject<PlaybackStateRepository>()
  val playbackStates by playbackRepository.observeAllPlaybackStates()
    .collectAsState(initial = emptyList())
  val progressByIdentity = remember(playbackStates) {
    playbackStates.associateBy { it.mediaTitle }
  }
  val scope = rememberCoroutineScope()
  var meta by remember(preview.type, preview.id) { mutableStateOf<StremioMeta?>(null) }
  var loading by remember(preview.type, preview.id) { mutableStateOf(true) }
  var selectedSeason by remember { mutableStateOf<Int?>(null) }
  var metaReloadKey by remember(preview.type, preview.id) { mutableIntStateOf(0) }
  var starting by remember(preview.type, preview.id) { mutableStateOf(false) }

  // Key on the addon base URLs, not the addon objects: a background
  // manifest refresh replacing an addon object must not restart the
  // fetch and put the page back on the loading spinner.
  val addonKey = addons.joinToString(",") { it.baseUrl }
  LaunchedEffect(preview.type, preview.id, addonKey, metaReloadKey) {
    if (meta != null) {
      loading = false
      return@LaunchedEffect
    }
    loading = true
    try {
      // Ask every meta addon in parallel and merge: the first addon to
      // answer may be a catalog/stream addon whose meta has no episodes
      // or cast, while a real meta addon further down the list has both.
      // fetchBestMeta caps the wait, so this always terminates.
      // Progressive: the first addon answer shows at once (spinner
      // off), later answers only fill fields in the background. The
      // slowest addon no longer holds the whole page.
      val fetched = StremioClient.fetchBestMeta(
        addons = addons,
        type = preview.type,
        id = preview.id,
        preferredBaseUrl = preview.addonBaseUrl,
        onPartial = { partial ->
          meta = partial
          loading = false
        },
      )
      if (fetched != null) meta = fetched
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      meta = null
    } finally {
      loading = false
    }
  }

  // Cast photos from IMDb run fully in the background: details never
  // wait on them, and a miss only means initials stay.
  val baseMeta = meta
  LaunchedEffect(preview.type, preview.id, baseMeta) {
    val current = baseMeta ?: return@LaunchedEffect
    if (current.cast.isEmpty() ||
      current.cast.all { !it.photo.isNullOrBlank() }
    ) {
      return@LaunchedEffect
    }
    val enriched = StremioClient.enrichCastWithImdb(current)
    // Only apply if the page still shows this title's meta.
    if (enriched != current && meta == current) {
      meta = enriched
    }
  }

  // Meta wins, but never lose artwork/info the catalog preview already had.
  val shown = meta?.preview?.let { metaPreview ->
    metaPreview.copy(
      poster = metaPreview.poster ?: preview.poster,
      background = metaPreview.background ?: preview.background,
      logo = metaPreview.logo ?: preview.logo,
      description = metaPreview.description ?: preview.description,
      releaseInfo = metaPreview.releaseInfo ?: preview.releaseInfo,
      imdbRating = metaPreview.imdbRating ?: preview.imdbRating,
      genres = metaPreview.genres.ifEmpty { preview.genres },
    )
  } ?: preview
  // Double-tap guard for every resume entry point on this page:
  // subtitle fetch can take seconds before the player opens.
  fun resumeLastUsed(
    stream: StremioStream,
    videoId: String,
    label: String,
    episodeLabel: String?,
    shownPreview: StremioMetaPreview,
  ) {
    if (starting) return
    starting = true
    scope.launch {
      try {
        playStream(context, stream, shownPreview.type, videoId, label, addons,
          shownPreview, episodeLabel)
      } finally {
        starting = false
      }
    }
  }
  val videos = meta?.videos ?: emptyList()
  val seasons = videos.mapNotNull { it.season }.distinct().sorted()
  LaunchedEffect(seasons) {
    if (selectedSeason == null && seasons.isNotEmpty()) {
      selectedSeason = seasons.firstOrNull { it > 0 } ?: seasons.first()
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    item(key = "header") {
      Column(modifier = Modifier.fillMaxWidth()) {
        // Title name logo where the big backdrop banner used to be: the
        // meta logo image, or the title name as large text when the addon
        // provides no logo. The small poster block below stays as it was,
        // so the artwork never shows twice.
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF141414)),
          contentAlignment = Alignment.Center,
        ) {
          // Backdrop blurred behind the centred title logo; no backdrop
          // (or a failed load) keeps the plain header above.
          val backdrop by produceState<android.graphics.Bitmap?>(null, shown.background) {
            value = shown.background?.takeIf { it.isNotBlank() }
              ?.let { StremioClient.loadPoster(it) }
          }
          backdrop?.let { bitmap ->
            Image(
              bitmap = bitmap.asImageBitmap(),
              contentDescription = null,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().blur(18.dp),
            )
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(
                  Brush.verticalGradient(
                    listOf(
                      Color.Black.copy(alpha = 0.35f),
                      Color.Black.copy(alpha = 0.65f),
                    ),
                  ),
                ),
            )
          }
          TitleLogo(
            logoUrl = shown.logo,
            title = shown.name,
            modifier = Modifier
              .fillMaxWidth(0.75f)
              .padding(start = 16.dp, end = 16.dp),
          )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
          PosterImage(
            url = shown.poster,
            contentDescription = shown.name,
            modifier = Modifier
              .width(110.dp)
              .aspectRatio(2f / 3f)
              .clip(RoundedCornerShape(14.dp)),
          )
          Spacer(modifier = Modifier.width(16.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = shown.name,
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
            val infoLine = listOfNotNull(
              shown.releaseInfo,
              shown.imdbRating?.let { "★ $it" },
              meta?.runtime,
              shown.type.replaceFirstChar { it.uppercase() },
            ).joinToString("  •  ")
            if (infoLine.isNotBlank()) {
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = infoLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
              )
            }
            if (shown.genres.isNotEmpty()) {
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = shown.genres.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
              )
            }
          }
        }
        if (loading) {
          Spacer(modifier = Modifier.height(16.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            StreamMd3LoadingIndicator(size = 24.dp, description = "Loading details")
            Spacer(modifier = Modifier.width(8.dp))
            Text("Loading details...", style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    }

    item(key = "actions") {
      val inLibrary = libraryItems.any { it.type == shown.type && it.id == shown.id }
      val isWatched = StreamLibraryStore.watchedKey(shown.type, shown.id) in watchedKeys
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = inLibrary,
          onClick = {
            val added = StreamLibraryStore.toggleLibrary(context, shown)
            Toast.makeText(
              context,
              if (added) "Added to Library" else "Removed from Library",
              Toast.LENGTH_SHORT,
            ).show()
          },
          leadingIcon = {
            Icon(
              if (inLibrary) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          },
          label = { Text(if (inLibrary) "In Library" else "Add to Library") },
        )
        FilterChip(
          selected = isWatched,
          onClick = {
            StreamLibraryStore.setWatched(context, shown.type, shown.id, !isWatched)
          },
          leadingIcon = {
            Icon(
              Icons.Filled.CheckCircle,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          },
          label = { Text(if (isWatched) "Watched" else "Mark watched") },
        )
      }
    }

    val aboutRows = buildList {
      shown.description?.takeIf { it.isNotBlank() }?.let { add("About" to it) }
      add("Type" to shown.type.replaceFirstChar { it.uppercase() })
      shown.releaseInfo?.takeIf { it.isNotBlank() }?.let { add("Year" to it) }
      meta?.released?.take(10)?.takeIf { it.isNotBlank() }?.let { add("Release date" to it) }
      meta?.runtime?.takeIf { it.isNotBlank() }?.let { add("Runtime" to it) }
      shown.imdbRating?.takeIf { it.isNotBlank() }?.let { add("IMDb rating" to "★ $it") }
      if (shown.genres.isNotEmpty()) add("Genres" to shown.genres.joinToString(", "))
      meta?.director?.takeIf { it.isNotEmpty() }?.let { add("Director" to it.joinToString(", ")) }
      meta?.writer?.takeIf { it.isNotEmpty() }?.let { add("Writer" to it.joinToString(", ")) }
      meta?.country?.takeIf { it.isNotBlank() }?.let { add("Country" to it) }
      meta?.language?.takeIf { it.isNotBlank() }?.let { add("Language" to it) }
      meta?.awards?.takeIf { it.isNotBlank() }?.let { add("Awards" to it) }
    }
    if (aboutRows.isNotEmpty() || meta?.trailerYtId != null) {
      item(key = "about") {
        val context = LocalContext.current
        // Collapse/expand: default collapsed with a 2-line description
        // preview; state resets when the title changes.
        var aboutExpanded by remember(shown.type, shown.id) { mutableStateOf(false) }
        val chevronRotation by animateFloatAsState(
          targetValue = if (aboutExpanded) 180f else 0f,
          label = "about_chevron",
        )
        val description = shown.description?.takeIf { it.isNotBlank() }
        // Collapsed preview never sits empty: description, else a short
        // rows summary, else the trailer hint.
        val aboutPreview = description
          ?: aboutRows.take(3).joinToString("  •  ") { (label, value) -> "$label: $value" }
            .takeIf { it.isNotBlank() }
          ?: "Watch trailer"
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .fillMaxWidth()
              .clickable(
                onClickLabel = if (aboutExpanded) "Collapse About" else "Expand About",
              ) { aboutExpanded = !aboutExpanded }
              .semantics {
                contentDescription =
                  if (aboutExpanded) "About, expanded" else "About, collapsed"
              }
              .padding(horizontal = 8.dp, vertical = 12.dp),
          ) {
            Text(
              text = "About",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.weight(1f),
            )
            Icon(
              imageVector = Icons.Filled.KeyboardArrowDown,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
            )
          }
          Surface(
            shape = RoundedCornerShape(2.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
              if (!aboutExpanded) {
                  Text(
                    text = aboutPreview,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(
                      onClickLabel = "Expand About",
                    ) { aboutExpanded = true },
                  )
              } else {
              aboutRows.forEachIndexed { index, (label, value) ->
                if (index > 0) Spacer(modifier = Modifier.height(8.dp))
                if (label == "About") {
                  Text(text = value, style = MaterialTheme.typography.bodyMedium)
                } else {
                  Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                      text = label,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.outline,
                      modifier = Modifier.width(110.dp),
                    )
                    Text(
                      text = value,
                      style = MaterialTheme.typography.bodyMedium,
                      modifier = Modifier.weight(1f),
                    )
                  }
                }
              }
              val trailerYtId = meta?.trailerYtId
              if (trailerYtId != null) {
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(
                  onClick = {
                    openExternal(context, "https://www.youtube.com/watch?v=$trailerYtId")
                  },
                ) {
                  Icon(Icons.Filled.PlayArrow, contentDescription = null)
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("Watch trailer")
                }
              }
              }
            }
          }
        }
      }
    }

    val cast = meta?.cast ?: emptyList()
    if (cast.isNotEmpty()) {
      item(key = "cast") {
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "Cast")
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
          ) {
            items(cast, key = { it.name }) { member ->
              // Normal rounded cast card: same family as the poster cards
              // (14.dp photo radius), photo + name inside one rounded box.
              // AMOLED gets the lifted fill + border so the box stays
              // visible on pure black, like the settings rounded boxes.
              // Small uniform card: every box the same fixed size,
              // name/character areas reserved so rows never jump.
              // Vertically compact: 56.dp photo + tight gaps = 148.dp tall.
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = amoledAwareCardColor(MaterialTheme.colorScheme.surface),
                border = amoledAwareCardBorder(),
                modifier = Modifier.width(80.dp).height(148.dp),
              ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                  if (!member.photo.isNullOrBlank()) {
                    PosterImage(
                      url = member.photo,
                      contentDescription = member.name,
                      modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(56.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(10.dp)),
                    )
                  } else {
                    Box(
                      modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(56.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                      contentAlignment = Alignment.Center,
                    ) {
                      Text(
                        text = member.name.trim().firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                      )
                    }
                  }
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                    text = member.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(32.dp),
                  )
                  Text(
                    text = member.character ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(16.dp),
                  )
                }
              }
            }
          }
        }
      }
    }

    if (!loading && videos.isEmpty() && (shown.type == "series" || meta == null)) {
      item(key = "no-episodes-hint") {
        Surface(
          shape = RoundedCornerShape(2.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
          Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
              text = if (shown.type == "series") {
                "No episode list available"
              } else {
                "No extra details available"
              },
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = "Your addons did not provide " +
                (if (shown.type == "series") {
                  "seasons, episodes or cast"
                } else {
                  "cast and full details"
                }) +
                " for this title. Add a meta addon (for example Cinemeta) " +
                "in StreaM Settings to see them here. Streams still work below.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.outline,
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
              onClick = {
                // Force a fresh meta fetch (the effect skips when meta
                // is already set, so clear it first).
                meta = null
                metaReloadKey++
              },
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Retry")
            }
          }
        }
      }
    }

    // The preview already carries type+id, so a movie's Streams/Resume
    // button must not wait for meta: a slow addon would otherwise leave
    // the page with nothing tappable but the spinner. Series still wait,
    // their streams are per-episode.
    if (videos.isEmpty() && (!loading || shown.type != "series")) {
      item(key = "streams-button") {
        val lastUsed = lastUsedLinks[lastUsedKey(shown.type, shown.id)]
        if (lastUsed != null) {
          val state = progressByIdentity[streamIdentity(shown.type, shown.id)]
          LastUsedResumeButtons(
            resumeLabel = resumeButtonLabel(
              state?.lastPosition, state?.timeRemaining,
              state?.hasBeenWatched == true, "",
            ),
            streamsLabel = "Streams",
            onResume = {
              resumeLastUsed(lastUsed.toStream(), shown.id, shown.name, null, shown)
            },
            onStreams = { onOpenStreams(shown.type, shown.id, shown.name, shown, null) },
          )
        } else {
          Button(
            onClick = { onOpenStreams(shown.type, shown.id, shown.name, shown, null) },
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 8.dp, vertical = 16.dp)
              .height(56.dp),
            shape = MaterialTheme.shapes.large,
          ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Streams")
          }
        }
      }
    }

    val orderedVideos = videos.sortedWith(
      compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE }, { it.title })
    )
    val lastPlayed = continueItems.firstOrNull { it.metaId == shown.id }
    val nextEpisode = when {
      orderedVideos.isEmpty() -> null
      lastPlayed != null -> {
        val index = orderedVideos.indexOfFirst { it.id == lastPlayed.videoId }
        when {
          index < 0 -> orderedVideos.firstOrNull {
            StreamLibraryStore.watchedKey(shown.type, it.id) !in watchedKeys
          }
          StreamLibraryStore.watchedKey(shown.type, lastPlayed.videoId) in watchedKeys ->
            orderedVideos.getOrNull(index + 1)
          else -> orderedVideos[index]
        }
      }
      else -> orderedVideos.firstOrNull {
        StreamLibraryStore.watchedKey(shown.type, it.id) !in watchedKeys
      }
    }
    if (!loading && nextEpisode != null) {
      item(key = "next-episode") {
        val label = buildString {
          append(shown.name)
          if (nextEpisode.season != null && nextEpisode.episode != null) {
            append(" S${nextEpisode.season}E${nextEpisode.episode}")
          }
          append(" - ${nextEpisode.title}")
        }
        val isResume = lastPlayed?.videoId == nextEpisode.id &&
          StreamLibraryStore.watchedKey(shown.type, nextEpisode.id) !in watchedKeys
        val lastUsed = lastUsedLinks[lastUsedKey(shown.type, nextEpisode.id)]
        if (lastUsed != null) {
          val state = progressByIdentity[streamIdentity(shown.type, nextEpisode.id)]
          LastUsedResumeButtons(
            resumeLabel = resumeButtonLabel(
              state?.lastPosition, state?.timeRemaining,
              state?.hasBeenWatched == true, " ${episodeCode(nextEpisode)}",
            ),
            streamsLabel = "Streams ${episodeCode(nextEpisode)}",
            onResume = {
              resumeLastUsed(lastUsed.toStream(), nextEpisode.id, label, label, shown)
            },
            onStreams = {
              onOpenStreams(shown.type, nextEpisode.id, label, shown, label)
            },
          )
        } else {
          Button(
            onClick = { onOpenStreams(shown.type, nextEpisode.id, label, shown, label) },
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 8.dp, vertical = 12.dp)
              .height(56.dp),
            shape = MaterialTheme.shapes.large,
          ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              when {
                isResume -> "Continue ${episodeCode(nextEpisode)}"
                // Nothing watched yet: S1E1 is the start, not "next".
                nextEpisode.season == 1 && nextEpisode.episode == 1 ->
                  "Play ${episodeCode(nextEpisode)}"
                else -> "Next episode ${episodeCode(nextEpisode)}"
              },
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    if (seasons.isNotEmpty()) {
      item(key = "seasons") {
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "Seasons")
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          ) {
            items(seasons, key = { it }) { season ->
              val count = videos.count { it.season == season }
              FilterChip(
                selected = selectedSeason == season,
                onClick = { selectedSeason = season },
                label = {
                  Text(
                    if (season == 0) "Specials ($count)" else "Season $season ($count)"
                  )
                },
              )
            }
          }
        }
      }
    }

    val shownVideos = if (seasons.isEmpty()) {
      videos
    } else {
      videos.filter { it.season == selectedSeason }
        .sortedWith(compareBy({ it.episode ?: Int.MAX_VALUE }, { it.title }))
    }
    if (shownVideos.isNotEmpty()) {
      item(key = "episodes-header") {
        val groupTitle = when {
          seasons.isEmpty() -> "Episodes"
          selectedSeason == 0 -> "Specials"
          else -> "Season $selectedSeason"
        }
        StreamSectionHeader(
          title = "$groupTitle  •  ${shownVideos.size} " +
            if (shownVideos.size == 1) "episode" else "episodes"
        )
      }
      items(shownVideos, key = { it.id }) { video ->
        val episodeWatched =
          StreamLibraryStore.watchedKey(shown.type, video.id) in watchedKeys
        val isNext = nextEpisode?.id == video.id
        var showEpisodeMenu by remember(video.id) { mutableStateOf(false) }
        val episodeLabel = buildString {
          append(shown.name)
          if (video.season != null && video.episode != null) {
            append(" S${video.season}E${video.episode}")
          }
          append(" - ${video.title}")
        }
        Surface(
          shape = RoundedCornerShape(2.dp),
          color = if (isNext) {
            MaterialTheme.colorScheme.primaryContainer
          } else {
            MaterialTheme.colorScheme.surface
          },
          modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
              onClick = { onOpenStreams(shown.type, video.id, episodeLabel, shown, episodeLabel) },
              onLongClick = { showEpisodeMenu = true },
            ),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            PosterImage(
              url = video.thumbnail ?: shown.poster,
              contentDescription = video.title,
              modifier = Modifier
                .width(96.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp)),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = buildString {
                  if (video.season != null && video.episode != null) {
                    append("S${video.season}E${video.episode}  ")
                  } else if (video.episode != null) {
                    append("${video.episode}. ")
                  }
                  append(video.title)
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              val subLine = listOfNotNull(
                video.released?.take(10)?.takeIf { it.isNotBlank() },
                video.runtime?.takeIf { it.isNotBlank() },
              ).joinToString("  •  ")
              if (subLine.isNotBlank()) {
                Text(
                  text = subLine,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.outline,
                )
              }
              if (!video.overview.isNullOrBlank()) {
                Text(
                  text = video.overview,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.outline,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              val epState = progressByIdentity[streamIdentity(shown.type, video.id)]
              val epResume = epState?.takeIf {
                it.lastPosition > 3 && !(it.hasBeenWatched && it.timeRemaining <= 0)
              }?.lastPosition
              val epLastUsed = lastUsedLinks[lastUsedKey(shown.type, video.id)]
              if (epResume != null || epLastUsed != null) {
                Text(
                  text = listOfNotNull(
                    epResume?.let { "Resume at ${formatResumePosition(it)}" },
                    epLastUsed?.let { "Last used link saved" },
                  ).joinToString("  •  "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            if (episodeWatched) {
              Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Watched",
                tint = MaterialTheme.colorScheme.primary,
              )
            } else {
              Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Streams",
                tint = MaterialTheme.colorScheme.primary,
              )
            }
          }
        }
        if (showEpisodeMenu) {
          AlertDialog(
            onDismissRequest = { showEpisodeMenu = false },
            title = { Text(episodeLabel) },
            text = {
              Text(
                if (episodeWatched) {
                  "This episode is marked watched."
                } else {
                  "Mark this episode as watched, or open its streams."
                }
              )
            },
            confirmButton = {
              Row {
                val epLastUsed = lastUsedLinks[lastUsedKey(shown.type, video.id)]
                if (epLastUsed != null) {
                  TextButton(
                    onClick = {
                      showEpisodeMenu = false
                      resumeLastUsed(
                        epLastUsed.toStream(), video.id, episodeLabel,
                        episodeLabel, shown,
                      )
                    },
                  ) { Text("Resume") }
                }
                TextButton(
                  onClick = {
                    showEpisodeMenu = false
                    onOpenStreams(shown.type, video.id, episodeLabel, shown, episodeLabel)
                  },
                ) { Text("Streams") }
              }
            },
            dismissButton = {
              TextButton(
                onClick = {
                  showEpisodeMenu = false
                  StreamLibraryStore.setWatched(
                    context, shown.type, video.id, !episodeWatched,
                  )
                },
              ) { Text(if (episodeWatched) "Mark unwatched" else "Mark watched") }
            },
          )
        }
      }
    }
  }
  // Resume play tap: MD3 rotating indicator over the details UI while
  // the stream resolves and the player opens.
  StreamStartingOverlay(visible = starting)
}

private fun episodeCode(video: StremioVideo): String =
  if (video.season != null && video.episode != null) {
    "S${video.season}E${video.episode}"
  } else {
    video.title
  }
