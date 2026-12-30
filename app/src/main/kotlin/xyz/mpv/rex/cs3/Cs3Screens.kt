package xyz.mpv.rex.cs3

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.mpv.rex.stream.PosterImage
import xyz.mpv.rex.stream.StreamMd3LoadingIndicator
import xyz.mpv.rex.stream.StreamErrorBanner
import xyz.mpv.rex.stream.StreamSectionHeader
import xyz.mpv.rex.stream.streamScaffoldColor
import xyz.mpv.rex.stream.streamSheetColor
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.components.BrowserTopBar
import xyz.mpv.rex.ui.browser.components.ContentSurfaceContainer
import xyz.mpv.rex.ui.browser.components.rememberHeaderNestedScroll
import xyz.mpv.rex.ui.player.PlayerActivity

/**
 * CS3 tab: home/search with real posters,
 * details/episodes, links with quality/language + subtitles -> MIX player.
 * Repository/plugin management lives in its own CS3 Settings section
 * (cloud icon button), grouped like StreaM Settings.
 */
private sealed interface Cs3Page {
  data object Home : Cs3Page
  data object Search : Cs3Page
  data object Settings : Cs3Page
  data class Details(val item: Cs3Item, val details: Cs3Details) : Cs3Page
  data class Links(
    val title: String,
    val providerClass: String,
    val data: String,
    val posterUrl: String?,
  ) : Cs3Page
}

/**
 * CloudStream icon: a cloud with a play triangle, drawn instead of using
 * the icon font (whose subset has no cloud glyph) so it reads differently
 * from StreaM's play_circle at a glance. Used by the CS3 nav tab (filled
 * when selected, outlined when not) and by the CS3 settings button in
 * the header (filled), same 24.dp slot as every other header/nav icon.
 */
@Composable
internal fun Cs3CloudIcon(
  contentDescription: String,
  filled: Boolean,
  tint: Color,
  modifier: Modifier = Modifier.size(24.dp),
) {
  Canvas(
    modifier = modifier.then(
      Modifier.semantics { this.contentDescription = contentDescription }
    )
  ) {
    val s = size.minDimension / 24f
    val cloud = Path().apply {
      moveTo(6.8f * s, 18.4f * s)
      lineTo(17.0f * s, 18.4f * s)
      cubicTo(19.3f * s, 18.4f * s, 20.9f * s, 16.8f * s, 20.9f * s, 14.9f * s)
      cubicTo(20.9f * s, 13.1f * s, 19.6f * s, 11.8f * s, 18.0f * s, 11.5f * s)
      cubicTo(17.6f * s, 9.1f * s, 15.6f * s, 7.4f * s, 13.2f * s, 7.4f * s)
      cubicTo(11.2f * s, 7.4f * s, 9.5f * s, 8.6f * s, 8.6f * s, 10.3f * s)
      cubicTo(6.6f * s, 10.6f * s, 5.1f * s, 12.1f * s, 5.1f * s, 14.1f * s)
      cubicTo(5.1f * s, 16.4f * s, 5.9f * s, 18.4f * s, 6.8f * s, 18.4f * s)
      close()
    }
    val play = Path().apply {
      moveTo(10.7f * s, 11.3f * s)
      lineTo(10.7f * s, 15.7f * s)
      lineTo(14.5f * s, 13.5f * s)
      close()
    }
    // The cloud's ink is narrower than the other glyphs' 20-unit span, so
    // scale it up around its centre to sit at the same visual weight.
    withTransform({ scale(1.18f, 1.18f, pivot = center) }) {
      if (filled) {
        // Even-odd fill knocks the triangle out of the filled cloud, so
        // the background shows through it on every surface.
        val filledPath = Path().apply {
          fillType = PathFillType.EvenOdd
          addPath(cloud)
          addPath(play)
        }
        drawPath(filledPath, color = tint)
      } else {
        drawPath(
          cloud,
          color = tint,
          style = Stroke(width = 1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(play, color = tint)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun Cs3TabContent() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  // Same back stack as StreaM: system back pops one page (Links ->
  // Details -> Search/Home, Settings -> previous) instead of falling
  // through to MainActivity, which sent the whole app to background.
  val stack = remember { mutableStateListOf<Cs3Page>(Cs3Page.Home) }
  val page = stack.last()
  fun push(next: Cs3Page) {
    if (stack.lastOrNull() != next) stack.add(next)
  }
  fun pop() {
    if (stack.size > 1) stack.removeAt(stack.lastIndex)
  }
  BackHandler(enabled = stack.size > 1) { pop() }
  var busy by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var repoUrl by remember { mutableStateOf("") }
  var repos by remember { mutableStateOf(Cs3Runtime.savedRepos(context)) }
  var plugins by remember { mutableStateOf(Cs3Runtime.cachedPlugins(context)) }
  var installed by remember { mutableStateOf(Cs3Runtime.installed(context)) }
  var providers by remember { mutableStateOf<List<String>>(emptyList()) }
  var providerEntries by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
  var selectedProvider by remember { mutableStateOf<String?>(null) }
  var query by remember { mutableStateOf("") }
  var searchedQuery by remember { mutableStateOf<String?>(null) }
  var sections by remember { mutableStateOf<List<Pair<String, List<Cs3Item>>>>(emptyList()) }
  var results by remember { mutableStateOf<List<Cs3Item>>(emptyList()) }
  var linksResult by remember { mutableStateOf(Cs3LinksResult(emptyList(), emptyList())) }
  var reposExpanded by remember { mutableStateOf(true) }
  var installedExpanded by remember { mutableStateOf(true) }
  var availableExpanded by remember { mutableStateOf(plugins.isNotEmpty()) }

  fun refreshState() {
    repos = Cs3Runtime.savedRepos(context)
    installed = Cs3Runtime.installed(context)
    providers = Cs3Runtime.providerNames()
    providerEntries = Cs3Runtime.providerEntries()
    if (selectedProvider == null || providerEntries.none { it.first == selectedProvider }) {
      selectedProvider = providerEntries.firstOrNull()?.first
    }
  }

  // Available plugins are cached on disk and merged per repository:
  // refreshing one repo replaces only its own entries, the rest stay,
  // and the list survives tab switches / app restarts instead of
  // vanishing after a while.
  fun mergeFetched(fetched: List<Cs3PluginEntry>, repo: String) {
    val normalized = Cs3Runtime.normalizeRepoUrl(repo)
    plugins = (plugins.filter { it.repoUrl != normalized } + fetched)
      .sortedBy { it.name.lowercase() }
    Cs3Runtime.saveCachedPlugins(context, plugins)
    availableExpanded = true
  }

  fun run(label: String, showError: Boolean = true, block: suspend () -> Unit) {
    scope.launch {
      busy = label
      error = null
      runCatching { block() }
        .onFailure {
          // Raw error goes to Advanced > Dump logs (logcat); the home
          // banner only shows a plain line, and only for a user action
          // that really failed -- never for silent startup loading.
          android.util.Log.e("Cs3Host", "$label failed", it)
          if (showError) {
            error = "Something failed. Details are in Advanced > Dump logs."
          }
        }
      refreshState()
      busy = null
    }
  }

  fun openDetails(item: Cs3Item) {
    run("Loading details") { push(Cs3Page.Details(item, Cs3Runtime.details(item))) }
  }

  fun openLinks(title: String, providerClass: String, data: String, posterUrl: String?) {
    linksResult = Cs3LinksResult(emptyList(), emptyList())
    push(Cs3Page.Links(title, providerClass, data, posterUrl))
    run("Fetching links") { linksResult = Cs3Runtime.links(providerClass, data) }
  }

  LaunchedEffect(Unit) {
    run("Loading installed providers", showError = false) {
      Cs3Runtime.loadInstalled(context)
      refreshState()
      if (providers.isNotEmpty()) sections = Cs3Runtime.mainPage(selectedProvider)
    }
  }

  // Same shell as StreaM: Scaffold + BrowserTopBar (status-bar inset
  // handled by the top bar, title never overlaps the clock) and the
  // rounded content sheet with the same side padding as every tab.
  val navigationBarHeight = LocalNavigationBarHeight.current
  val topAppBarState = rememberTopAppBarState()
  val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
  Scaffold(
    modifier = Modifier.nestedScroll(rememberHeaderNestedScroll(scrollBehavior)),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    containerColor = streamScaffoldColor(),
    topBar = {
      BrowserTopBar(
        title = when (val current = page) {
          is Cs3Page.Search -> "Search"
          is Cs3Page.Settings -> "CloudStream Settings"
          is Cs3Page.Details -> current.details.title
          is Cs3Page.Links -> "Links"
          else -> "CloudStream"
        },
        scrollBehavior = scrollBehavior,
        isInSelectionMode = false,
        selectedCount = 0,
        totalCount = 0,
        onBackClick = if (stack.size > 1) {
          { pop() }
        } else {
          null
        },
        onCancelSelection = { },
        onSortClick = null,
        // Search sits in the CloudStream header row, right before the
        // settings button, so both move up/down together as the header
        // collapses/expands on scroll.
        onSearchClick = if (page is Cs3Page.Home) {
          { push(Cs3Page.Search) }
        } else {
          null
        },
        onSettingsClick = null,
        onDeleteClick = null,
        onRenameClick = null,
        isSingleSelection = false,
        onInfoClick = null,
        onPlayClick = null,
        onSelectAll = null,
        onInvertSelection = null,
        onDeselectAll = null,
        additionalActions = {
          if (page !is Cs3Page.Settings) {
            IconButton(onClick = { push(Cs3Page.Settings) }) {
              Cs3CloudIcon(
                contentDescription = "CloudStream Settings",
                filled = true,
                tint = MaterialTheme.colorScheme.secondary,
                // 32.dp like the StreaM logo button: the cloud ink is
                // shorter than a gear glyph in the same slot.
                modifier = Modifier.size(32.dp),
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
        Column(Modifier.fillMaxSize()) {
    // Links page has its own MD3 loading state below; the generic
    // busy row is removed there so only one loading shows.
    busy?.takeIf { page !is Cs3Page.Links }?.let {
      // Loading text centred on every page (home, search, details,
      // settings) -- compact so it does not cover the catalogs.
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(6.dp))
        Text(
          it,
          style = MaterialTheme.typography.labelSmall,
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    error?.let { StreamErrorBanner(it) }

    when (val current = page) {
      is Cs3Page.Home -> LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        if (providerEntries.size > 1) {
          item {
            LazyRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
              items(providerEntries, key = { it.first }) { (providerClass, name) ->
                FilterChip(
                  selected = selectedProvider == providerClass,
                  enabled = busy == null,
                  onClick = {
                    if (selectedProvider != providerClass) {
                      selectedProvider = providerClass
                      results = emptyList()
                      searchedQuery = null
                      run("Loading $name") {
                        sections = Cs3Runtime.mainPage(providerClass)
                      }
                    }
                  },
                  label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
              }
            }
          }
        }
        if (providers.isEmpty()) {
          item {
            Spacer(Modifier.height(12.dp))
            Text(
              "No provider loaded yet. Open CloudStream Settings to add a repository and install a provider.",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(8.dp))
            Button(
              onClick = { push(Cs3Page.Settings) },
              modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("Open CloudStream Settings") }
          }
        }
        sections.forEach { (title, items) ->
          item {
            Column(modifier = Modifier.fillMaxWidth()) {
              StreamSectionHeader(title = title)
              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
              ) {
                items(items, key = { it.providerClass + it.url }) { item ->
                  Cs3PosterCard(item) { openDetails(item) }
                }
              }
              Spacer(modifier = Modifier.height(2.dp))
            }
          }
        }
      }

      is Cs3Page.Search -> LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        item {
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search CloudStream") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
              onSearch = {
                if (query.isNotBlank() && providers.isNotEmpty()) {
                  val searched = query
                  query = ""
                  searchedQuery = searched
                  results = emptyList()
                  run("Searching") { results = Cs3Runtime.search(searched, selectedProvider) }
                }
              },
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
          )
          Button(
            enabled = busy == null && query.isNotBlank() && providers.isNotEmpty(),
            onClick = {
              val searched = query
              query = ""
              searchedQuery = searched
              results = emptyList()
              run("Searching") { results = Cs3Runtime.search(searched, selectedProvider) }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp),
            shape = MaterialTheme.shapes.large,
          ) { Text("Search") }
          if (providers.isEmpty()) {
            Text(
              "No provider loaded yet. Open CloudStream Settings to add a repository and install a provider.",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(horizontal = 8.dp),
            )
          }
        }
        if (busy == null && results.isEmpty() && searchedQuery != null) {
          item {
            Text(
              "No results for \"${searchedQuery}\"",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.outline,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
          }
        }
        if (results.isNotEmpty()) {
          item { StreamSectionHeader(title = "Search results") }
          items(results, key = { "s" + it.providerClass + it.url }) { item ->
            Cs3ItemRow(item) { openDetails(item) }
          }
        }
      }

      is Cs3Page.Settings -> LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        // Grouped expandable options, same pattern as StreaM Settings
        // (Catalogs / Subtitles): one row per group with a summary,
        // tap to expand the controls inside.
        item(key = "repos-option") {
          Cs3SettingsGroup(
            title = "Repositories",
            summary = when {
              repos.isEmpty() -> "No repository added yet"
              repos.size == 1 -> "1 repository"
              else -> "${repos.size} repositories"
            },
            expanded = reposExpanded,
            onToggle = { reposExpanded = !reposExpanded },
          )
        }
        if (reposExpanded) {
          item {
            Column(Modifier.padding(horizontal = 8.dp)) {
            OutlinedTextField(
              value = repoUrl,
              onValueChange = { repoUrl = it },
              label = { Text("Repository URL (repo.json)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Button(
              enabled = busy == null && repoUrl.isNotBlank(),
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = MaterialTheme.shapes.large,
              onClick = {
                val adding = repoUrl
                run("Fetching repository") {
                  mergeFetched(Cs3Runtime.fetchPlugins(adding), adding)
                  Cs3Runtime.saveRepo(context, adding)
                  repoUrl = ""
                }
              },
            ) {
              Icon(Icons.Filled.Add, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text("Add repository")
            }
            }
          }
          items(repos, key = { "repo$it" }) { saved ->
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                saved,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              IconButton(
                enabled = busy == null,
                onClick = {
                  // Refresh updates in place only -- the saved link is
                  // never pasted into the add-repository box.
                  run("Fetching repository") {
                    mergeFetched(Cs3Runtime.fetchPlugins(saved), saved)
                  }
                },
              ) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh repository") }
              IconButton(onClick = {
                Cs3Runtime.removeRepo(context, saved)
                plugins = plugins.filter { it.repoUrl != saved }
                Cs3Runtime.saveCachedPlugins(context, plugins)
                refreshState()
              }) { Icon(Icons.Filled.Delete, contentDescription = "Remove repository") }
            }
          }
        }
        item(key = "installed-option") {
          Cs3SettingsGroup(
            title = "Installed plugins",
            summary = when {
              installed.isEmpty() -> "No plugin installed yet"
              else -> "${installed.size} installed \u2022 " +
                "${installed.count { it.enabled }} enabled"
            },
            expanded = installedExpanded,
            onToggle = { installedExpanded = !installedExpanded },
          )
        }
        if (installedExpanded) {
          if (installed.isEmpty()) {
            item(key = "installed-empty") {
              Text(
                "No plugin installed yet. Add a repository above, then install from Available plugins.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
              )
            }
          }
            items(installed, key = { "inst" + it.internalName }) { record ->
              val available = plugins.firstOrNull { it.internalName == record.internalName }
              val updateAvailable = available != null && available.version > record.version
              Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                  .padding(12.dp),
              ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(record.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                      listOfNotNull(
                        "v${record.version}",
                        if (Cs3Runtime.isLoaded(record.internalName)) "loaded" else "not loaded",
                        if (updateAvailable) "update v${available.version} available" else null,
                      ).joinToString(" · "),
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                  Switch(
                    checked = record.enabled,
                    enabled = busy == null,
                    onCheckedChange = { enabled ->
                      run(if (enabled) "Enabling ${record.name}" else "Disabling ${record.name}") {
                        Cs3Runtime.setEnabled(context, record.internalName, enabled)
                        if (providers.isNotEmpty()) sections = Cs3Runtime.mainPage(selectedProvider)
                      }
                    },
                  )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  if (Cs3Runtime.hasSettings(record.internalName)) {
                    OutlinedButton(
                      enabled = busy == null,
                      onClick = {
                        // Real Activity context: plugin settings build dialogs /
                        // ComposeViews that need the activity + host Material3 theme.
                        val failure = Cs3Runtime.openPluginSettings(context, record.internalName)
                        if (failure != null) {
                          Toast.makeText(context, failure, Toast.LENGTH_LONG).show()
                        }
                      },
                    ) {
                      Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text("Settings")
                    }
                  }
                  if (updateAvailable && available != null) {
                    Button(
                      enabled = busy == null,
                      onClick = {
                        run("Updating ${available.name}") {
                          Cs3Runtime.installAndLoad(context, available)
                          sections = Cs3Runtime.mainPage(selectedProvider)
                        }
                      },
                    ) {
                      Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text("Update")
                    }
                  }
                  OutlinedButton(
                    enabled = busy == null,
                    onClick = {
                      Cs3Runtime.removePlugin(context, record.internalName)
                      refreshState()
                      run("Refreshing home") { sections = Cs3Runtime.mainPage(selectedProvider) }
                    },
                  ) { Text("Remove") }
                }
              }
            }
        }
        item(key = "available-option") {
          Cs3SettingsGroup(
            title = "Available plugins",
            summary = when {
              plugins.isEmpty() -> "Add or refresh a repository to see plugins"
              else -> "${plugins.size} plugins available"
            },
            expanded = availableExpanded,
            onToggle = { availableExpanded = !availableExpanded },
          )
        }
        if (availableExpanded) {
          if (plugins.isEmpty()) {
            item(key = "available-empty") {
              Text(
                "No plugins fetched yet. Add a repository above or refresh a saved one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
              )
            }
          }
            items(plugins, key = { "avail" + it.internalName }) { entry ->
              val record = installed.firstOrNull { it.internalName == entry.internalName }
              Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                  .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                PosterImage(
                  url = entry.iconUrl,
                  contentDescription = entry.name,
                  modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                  Text(entry.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(
                    listOfNotNull(entry.language, "v${entry.version}", entry.description)
                      .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                Button(
                  enabled = busy == null && record == null,
                  onClick = {
                    run("Installing ${entry.name}") {
                      val names = Cs3Runtime.installAndLoad(context, entry)
                      if (names.isEmpty()) error = "Installed, but no provider registered"
                      sections = Cs3Runtime.mainPage(selectedProvider)
                    }
                  },
                ) { Text(if (record != null) "Installed" else "Install") }
              }
            }
        }
      }

      is Cs3Page.Details -> {
        var seasonFilter by remember(current.item.url) { mutableStateOf<Int?>(null) }
        val seasons = current.details.episodes.mapNotNull { it.season }.distinct().sorted()
        val shownEpisodes = if (seasonFilter == null) {
          current.details.episodes
        } else {
          current.details.episodes.filter { it.season == seasonFilter }
        }
        LazyColumn(
          Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          item {
            Column(Modifier.padding(horizontal = 8.dp)) {
            (current.details.backgroundUrl ?: current.details.posterUrl)?.let { backdrop ->
              PosterImage(
                url = backdrop,
                contentDescription = current.details.title,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                  .clip(RoundedCornerShape(14.dp)),
              )
              Spacer(Modifier.height(10.dp))
            }
            Row {
              PosterImage(
                url = current.details.posterUrl,
                contentDescription = current.details.title,
                modifier = Modifier.width(96.dp).aspectRatio(2f / 3f)
                  .clip(RoundedCornerShape(12.dp)),
              )
              Spacer(Modifier.width(12.dp))
              Column(Modifier.weight(1f)) {
                Text(current.details.title, style = MaterialTheme.typography.titleLarge)
                Text(
                  listOfNotNull(
                    current.item.providerName,
                    current.details.year?.toString(),
                    current.details.duration?.let { "$it min" },
                    current.item.type,
                  ).joinToString(" · "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                )
                if (current.details.tags.isNotEmpty()) {
                  Text(
                    current.details.tags.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
            current.details.plot?.let {
              Spacer(Modifier.height(8.dp))
              Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            if (current.details.actors.isNotEmpty()) {
              Spacer(Modifier.height(8.dp))
              Text(
                "Cast: " + current.details.actors.take(12).joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
              )
            }
            if (current.details.episodes.isEmpty()) {
              Spacer(Modifier.height(14.dp))
              Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Button(
                  enabled = busy == null,
                  onClick = {
                    openLinks(
                      current.details.title,
                      current.item.providerClass,
                      current.details.dataUrl,
                      current.details.posterUrl,
                    )
                  },
                  modifier = Modifier.widthIn(min = 240.dp).height(52.dp),
                  contentPadding = PaddingValues(horizontal = 36.dp, vertical = 12.dp),
                ) {
                  Icon(Icons.Filled.PlayArrow, contentDescription = null)
                  Spacer(Modifier.width(8.dp))
                  Text("Get Links", textAlign = TextAlign.Center)
                }
              }
            }
            }
          }
          if (seasons.size > 1) {
            item {
              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
              ) {
                item {
                  FilterChip(
                    selected = seasonFilter == null,
                    onClick = { seasonFilter = null },
                    label = { Text("All seasons") },
                  )
                }
                items(seasons) { season ->
                  FilterChip(
                    selected = seasonFilter == season,
                    onClick = { seasonFilter = season },
                    label = { Text("Season $season") },
                  )
                }
              }
            }
          }
          items(shownEpisodes, key = { it.data }) { episode ->
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(enabled = busy == null) {
                  openLinks(
                    "${current.details.title} ${episode.name}",
                    current.item.providerClass,
                    episode.data,
                    episode.posterUrl ?: current.details.posterUrl,
                  )
                }
                .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              PosterImage(
                url = episode.posterUrl ?: current.details.posterUrl,
                contentDescription = episode.name,
                modifier = Modifier.width(64.dp).aspectRatio(16f / 9f)
                  .clip(RoundedCornerShape(8.dp)),
              )
              Spacer(Modifier.width(10.dp))
              Column(Modifier.weight(1f)) {
                Text(
                  listOfNotNull(
                    episode.season?.let { "S$it" },
                    episode.episode?.let { "E$it" },
                    episode.name,
                  ).joinToString(" · "),
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                  episode.runTime?.let { "$it min" },
                  episode.description,
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                  Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              Icon(Icons.Filled.PlayArrow, contentDescription = "Links")
            }
          }
          if (current.details.recommendations.isNotEmpty()) {
            item {
              Column(modifier = Modifier.fillMaxWidth()) {
                StreamSectionHeader(title = "More like this")
                LazyRow(
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                  contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                  items(
                    current.details.recommendations,
                    key = { "rec" + it.providerClass + it.url },
                  ) { item ->
                    Cs3PosterCard(item) { openDetails(item) }
                  }
                }
                Spacer(modifier = Modifier.height(2.dp))
              }
            }
          }
          }
      }

      is Cs3Page.Links -> LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        item {
          Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
          Text(current.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
          if (linksResult.subtitles.isNotEmpty()) {
            Text(
              "Subtitles: " + linksResult.subtitles.joinToString(", ") { it.lang },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          }
        }
        if (busy != null) {
          // MD3 loading while the link sheet opens (same expressive
          // rotating indicator as StreaM streams), old busy row gone.
          item {
            Column(
              modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 48.dp, vertical = 24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              StreamMd3LoadingIndicator(description = "Loading links")
              Spacer(modifier = Modifier.height(20.dp))
              Text(
                text = "Loading links",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = "Asking the provider, please wait",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        if (busy == null && linksResult.links.isEmpty()) {
          item {
            Text(
              "No playable links returned",
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
        items(linksResult.links, key = { it.url }) { link ->
          Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .clickable {
                playCs3Link(context, current.title, current.providerClass, current.data, current.posterUrl, link, linksResult.subtitles)
              }
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f)) {
              Text(link.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
              // Badges: quality, size, language, link source.
              val badges = listOfNotNull(
                link.quality?.let { "${it}p" },
                Cs3Runtime.sizeLabel(link),
                Cs3Runtime.languageLabel(link),
                link.source.takeIf { it.isNotBlank() && it != link.name },
                link.type.takeIf { it.isNotBlank() && !it.equals("VIDEO", true) },
              )
              if (badges.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  badges.forEach { badge -> Cs3LinkBadge(badge) }
                }
              }
            }
            Icon(
              Icons.Filled.PlayArrow,
              contentDescription = "Play",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }
    }
        }
      }
    }
  }
}

/** Small pill badge on a link row (quality / size / language / source). */
@Composable
private fun Cs3LinkBadge(text: String) {
  Surface(
    shape = RoundedCornerShape(999.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
  ) {
    Text(
      text,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

/**
 * One grouped settings option row, mirroring StreaM Settings
 * (Catalogs / Subtitles): title + summary, chevron, tap to expand.
 */
@Composable
private fun Cs3SettingsGroup(
  title: String,
  summary: String,
  expanded: Boolean,
  onToggle: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = MaterialTheme.colorScheme.surface,
    modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        Text(
          title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
        )
        Text(
          summary,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
        )
      }
      Icon(
        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
        contentDescription = if (expanded) "Collapse $title" else "Expand $title",
      )
    }
  }
}

@Composable
private fun Cs3PosterCard(item: Cs3Item, onClick: () -> Unit) {
  Column(Modifier.width(110.dp).clickable(onClick = onClick)) {
    PosterImage(
      url = item.posterUrl,
      contentDescription = item.title,
      modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)),
    )
    Spacer(Modifier.height(6.dp))
    Text(
      item.title,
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
private fun Cs3ItemRow(item: Cs3Item, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .clickable(onClick = onClick)
      .padding(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PosterImage(
      url = item.posterUrl,
      contentDescription = item.title,
      modifier = Modifier.width(44.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)),
    )
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Text(item.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(
        listOfNotNull(item.providerName, item.type, item.quality).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

private fun playCs3Link(
  context: Context,
  title: String,
  providerClass: String,
  data: String,
  posterUrl: String?,
  link: Cs3Link,
  subtitles: List<Cs3Subtitle>,
) {
  val uri = Uri.parse(link.url)
  val intent = Intent(Intent.ACTION_VIEW, uri)
  intent.setClass(context, PlayerActivity::class.java)
  intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
  intent.putExtra("internal_launch", true)
  intent.putExtra("launch_source", "cs3")
  // Stable identity + poster: history / resume / Continue Watching work
  // through the same player path StreaM uses.
  intent.putExtra("stream_identity", Cs3Runtime.identity(providerClass, data))
  intent.putExtra("title", title)
  posterUrl?.let { intent.putExtra("poster_url", it) }
  val headers = buildMap {
    putAll(link.headers)
    link.referer?.let { put("Referer", it) }
  }
  if (headers.isNotEmpty()) {
    intent.putExtra("headers", headers.entries.flatMap { listOf(it.key, it.value) }.toTypedArray())
  }
  if (subtitles.isNotEmpty()) {
    intent.putExtra("subs", subtitles.map { Uri.parse(it.url) }.toTypedArray())
  }
  intent.setDataAndType(uri, "video/*")
  if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  runCatching { context.startActivity(intent) }
    .onFailure { Toast.makeText(context, "Could not start playback", Toast.LENGTH_LONG).show() }
}
