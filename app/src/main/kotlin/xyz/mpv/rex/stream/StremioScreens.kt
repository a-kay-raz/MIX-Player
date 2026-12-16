package xyz.mpv.rex.stream

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
  data class Streams(val type: String, val id: String, val title: String) : StreamRoute
}

// ------------------------------------------------------------------ shared UI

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
      .padding(horizontal = 8.dp, vertical = 12.dp),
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

@Composable
internal fun MetaCard(
  preview: StremioMetaPreview,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Column(
    modifier = modifier.clickable { onClick() },
  ) {
    PosterImage(
      url = preview.poster,
      contentDescription = preview.name,
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(2f / 3f)
        .clip(RoundedCornerShape(14.dp)),
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = preview.name,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    val metaLine = listOfNotNull(
      preview.releaseInfo,
      preview.imdbRating?.let { "★ $it" },
    ).joinToString("  •  ")
    if (metaLine.isNotBlank()) {
      Text(
        text = metaLine,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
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

  LaunchedEffect(Unit) { StremioStore.ensureLoaded(context) }
  val addons by StremioStore.addons.collectAsState()

  val stack = remember { mutableStateListOf<StreamRoute>(StreamRoute.Home) }
  val route = stack.last()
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
          { stack.add(StreamRoute.Search) }
        } else {
          null
        },
        // Only one settings entry per page: the red S avatar opens StreaM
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
            IconButton(onClick = { stack.add(StreamRoute.Settings) }) {
              // Profile-style avatar instead of a gear: red circle, white S.
              Box(
                modifier = Modifier
                  .semantics { contentDescription = "StreaM settings" }
                  .size(32.dp)
                  .clip(androidx.compose.foundation.shape.CircleShape)
                  .background(Color(0xFFE50914)),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "S",
                  color = Color.White,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
              }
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
              stack.add(StreamRoute.CatalogAll(addon.baseUrl, catalog.type, catalog.id))
            },
            onOpenDetails = { stack.add(StreamRoute.Details(it)) },
            onOpenSettings = { stack.add(StreamRoute.Settings) },
          )
          is StreamRoute.Search -> StreamSearch(
            addons = addons.filter { it.enabled },
            onOpenDetails = { stack.add(StreamRoute.Details(it)) },
          )
          is StreamRoute.Settings -> StreamSettings(
            addons = addons,
            onConfigure = { stack.add(StreamRoute.Configure(it.baseUrl)) },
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
                onOpenDetails = { stack.add(StreamRoute.Details(it)) },
              )
            }
          }
          is StreamRoute.Details -> StreamDetails(
            preview = route.preview,
            addons = addons.filter { it.enabled },
            onOpenStreams = { type, id, streamTitle ->
              stack.add(StreamRoute.Streams(type, id, streamTitle))
            },
          )
          is StreamRoute.Streams -> StreamStreams(
            type = route.type,
            id = route.id,
            title = route.title,
            addons = addons.filter { it.enabled },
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
) {
  val enabledAddons = addons.filter { it.enabled }
  val catalogPairs = remember(enabledAddons) {
    enabledAddons.flatMap { addon ->
      addon.manifest.catalogs.filter { it.isBrowsable }.map { addon to it }
    }
  }
  var rows by remember { mutableStateOf<List<CatalogRow>?>(null) }

  LaunchedEffect(catalogPairs, refreshTick) {
    rows = null
    rows = coroutineScope {
      catalogPairs.map { (addon, catalog) ->
        async {
          try {
            CatalogRow(addon, catalog, StremioClient.fetchCatalog(addon, catalog), null)
          } catch (e: Exception) {
            CatalogRow(addon, catalog, emptyList(), e.message ?: "Failed to load")
          }
        }
      }.awaitAll()
    }
  }

  if (addons.isEmpty()) {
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
  if (enabledAddons.isEmpty()) {
    EmptyState(
      icon = Icons.Filled.Movie,
      title = "All addons are disabled",
      message = "Enable an addon in StreaM settings to see its catalogs.",
    )
    return
  }

  val currentRows = rows
  if (currentRows == null) {
    LoadingState(
      icon = Icons.Filled.Movie,
      title = "Loading catalogs",
      message = "Please wait",
    )
    return
  }
  val visibleRows = currentRows.filter { it.items.isNotEmpty() }
  val failedRows = currentRows.filter { it.error != null }
  if (visibleRows.isEmpty()) {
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
              onClick = { onOpenDetails(preview) },
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }
}

// ------------------------------------------------------------------ catalog all

@Composable
private fun StreamCatalogAll(
  addon: StremioAddon,
  catalog: StremioCatalogDef,
  onOpenDetails: (StremioMetaPreview) -> Unit,
) {
  var items by remember(addon.baseUrl, catalog.type, catalog.id) {
    mutableStateOf<List<StremioMetaPreview>?>(null)
  }
  var error by remember { mutableStateOf<String?>(null) }
  var loadingMore by remember { mutableStateOf(false) }
  var canLoadMore by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()

  LaunchedEffect(addon.baseUrl, catalog.type, catalog.id) {
    try {
      val first = StremioClient.fetchCatalog(addon, catalog)
      items = first
      canLoadMore = catalog.supportsSkip && first.isNotEmpty()
    } catch (e: Exception) {
      error = e.message ?: "Failed to load catalog"
      items = emptyList()
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    error?.let { StreamErrorBanner(it) }
    val current = items
    when {
      current == null -> LoadingState(
        icon = Icons.Filled.Movie,
        title = "Loading",
        message = "Please wait",
      )
      current.isEmpty() -> EmptyState(
        icon = Icons.Filled.Movie,
        title = "Nothing here",
        message = "This catalog returned no items.",
      )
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
            MetaCard(preview = preview, onClick = { onOpenDetails(preview) })
          }
        }
        if (canLoadMore) {
          Button(
            onClick = {
              if (loadingMore) return@Button
              loadingMore = true
              scope.launch {
                try {
                  val more = StremioClient.fetchCatalog(
                    addon,
                    catalog,
                    mapOf("skip" to current.size.toString()),
                  )
                  val merged = (current + more).distinctBy { "${it.type}-${it.id}" }
                  items = merged
                  canLoadMore = more.isNotEmpty() && merged.size > current.size
                } catch (e: Exception) {
                  error = e.message ?: "Failed to load more"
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
  var submittedQuery by remember { mutableStateOf("") }
  var typeFilter by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val recentSearches by StremioStore.recentSearches.collectAsState()

  val searchCatalogs = remember(addons) {
    addons.flatMap { addon ->
      addon.manifest.catalogs.filter { it.supportsSearch }.map { addon to it }
    }
  }

  suspend fun fetchRanked(searchQuery: String): List<StremioMetaPreview> {
    val found = coroutineScope {
      searchCatalogs.map { (addon, catalog) ->
        async {
          try {
            StremioClient.fetchCatalog(addon, catalog, mapOf("search" to searchQuery))
          } catch (e: Exception) {
            emptyList()
          }
        }
      }.awaitAll().flatten()
    }
    return rankSearchResults(found, searchQuery)
  }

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
    suggestions = emptyList()
    StremioStore.addRecentSearch(context, trimmed)
    scope.launch {
      results = fetchRanked(trimmed)
      searching = false
    }
  }

  // Live suggestions while typing: debounced, ranked the same way as full
  // results, and cancelled as soon as the query changes again.
  var suggestionJob by remember { mutableStateOf<Job?>(null) }
  LaunchedEffect(query) {
    val trimmed = query.trim()
    if (trimmed.length < 2 || trimmed == submittedQuery || searchCatalogs.isEmpty()) {
      suggestions = emptyList()
      suggesting = false
      return@LaunchedEffect
    }
    suggesting = true
    delay(350)
    suggestionJob?.cancel()
    val job = scope.launch {
      val ranked = fetchRanked(trimmed)
      if (query.trim() == trimmed) {
        suggestions = ranked.take(8)
      }
      suggesting = false
    }
    suggestionJob = job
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
        title = "No results",
        message = "Nothing matched your search in your addons.",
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
              MetaCard(preview = preview, onClick = { onOpenDetails(preview) })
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
private fun StreamDetails(
  preview: StremioMetaPreview,
  addons: List<StremioAddon>,
  onOpenStreams: (type: String, id: String, title: String) -> Unit,
) {
  var meta by remember(preview.type, preview.id) { mutableStateOf<StremioMeta?>(null) }
  var loading by remember { mutableStateOf(true) }
  var selectedSeason by remember { mutableStateOf<Int?>(null) }

  LaunchedEffect(preview.type, preview.id, addons) {
    loading = true
    val candidates = addons
      .filter { it.manifest.hasResource("meta", preview.type, preview.id) }
      .sortedByDescending { it.baseUrl == preview.addonBaseUrl }
    var loaded: StremioMeta? = null
    for (addon in candidates) {
      try {
        loaded = StremioClient.fetchMeta(addon, preview.type, preview.id)
      } catch (e: Exception) {
        loaded = null
      }
      if (loaded != null) break
    }
    meta = loaded
    loading = false
  }

  val shown = meta?.preview ?: preview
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
        if (!shown.background.isNullOrBlank()) {
          PosterImage(
            url = shown.background,
            contentDescription = shown.name,
            modifier = Modifier
              .fillMaxWidth()
              .aspectRatio(16f / 9f)
              .clip(RoundedCornerShape(14.dp)),
          )
          Spacer(modifier = Modifier.height(12.dp))
        }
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
            CircularProgressIndicator(modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Loading details...", style = MaterialTheme.typography.bodyMedium)
          }
        }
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
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "About")
          Surface(
            shape = RoundedCornerShape(2.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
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

    val cast = meta?.cast ?: emptyList()
    if (cast.isNotEmpty()) {
      item(key = "cast") {
        Column(modifier = Modifier.fillMaxWidth()) {
          StreamSectionHeader(title = "Cast")
          LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
          ) {
            items(cast, key = { it.name }) { member ->
              Column(modifier = Modifier.width(84.dp)) {
                if (!member.photo.isNullOrBlank()) {
                  PosterImage(
                    url = member.photo,
                    contentDescription = member.name,
                    modifier = Modifier
                      .width(84.dp)
                      .aspectRatio(2f / 3f)
                      .clip(RoundedCornerShape(14.dp)),
                  )
                } else {
                  Box(
                    modifier = Modifier
                      .width(84.dp)
                      .aspectRatio(2f / 3f)
                      .clip(RoundedCornerShape(14.dp))
                      .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = member.name.trim().firstOrNull()?.uppercase() ?: "?",
                      style = MaterialTheme.typography.headlineMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      fontWeight = FontWeight.Bold,
                    )
                  }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = member.name,
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.Medium,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!member.character.isNullOrBlank()) {
                  Text(
                    text = member.character,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }
      }
    }

    if (!loading && videos.isEmpty()) {
      item(key = "streams-button") {
        Button(
          onClick = { onOpenStreams(shown.type, shown.id, shown.name) },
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
        Surface(
          shape = RoundedCornerShape(2.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier
            .fillMaxWidth()
            .clickable {
              val episodeLabel = buildString {
                append(shown.name)
                if (video.season != null && video.episode != null) {
                  append(" S${video.season}E${video.episode}")
                }
                append(" - ${video.title}")
              }
              onOpenStreams(shown.type, video.id, episodeLabel)
            },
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
            }
            Icon(
              Icons.Filled.PlayArrow,
              contentDescription = "Streams",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }
    }
  }
}
