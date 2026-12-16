package xyz.mpv.rex.telegram

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koin.compose.koinInject
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.preferences.FolderViewMode
import xyz.mpv.rex.preferences.MediaLayoutMode
import xyz.mpv.rex.preferences.SortOrder
import xyz.mpv.rex.preferences.VideoSortType
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.browser.dialogs.ContentToggle
import xyz.mpv.rex.ui.browser.dialogs.GridColumnSelector
import xyz.mpv.rex.ui.browser.dialogs.MultiViewModeSelector
import xyz.mpv.rex.ui.browser.dialogs.SortDialog
import xyz.mpv.rex.ui.browser.dialogs.ViewModeOption
import xyz.mpv.rex.ui.browser.dialogs.ViewModeSelector
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.components.BrowserTopBar
import xyz.mpv.rex.ui.browser.components.ContentSurfaceContainer
import xyz.mpv.rex.ui.browser.components.rememberHeaderNestedScroll
import xyz.mpv.rex.ui.browser.states.EmptyState
import xyz.mpv.rex.ui.browser.states.LoadingState
import xyz.mpv.rex.ui.preferences.PreferencesScreen
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

// ------------------------------------------------------------------ shared chrome
// Values mirror Home (FolderListScreen/UnifiedExplorerContent) and Network
// (NetworkStreamingScreen): surfaceContainer scaffold, 8.dp content sheet,
// 3.dp row gaps, flat 2.dp rows, section headers titleMedium/primary/bold
// with 8.dp horizontal + 12.dp vertical padding.

@Composable
private fun telegramScaffoldColor(): Color =
  if (MaterialTheme.colorScheme.background == Color.Black) {
    Color.Black
  } else {
    MaterialTheme.colorScheme.surfaceContainer
  }

@Composable
private fun telegramSheetColor(): Color =
  if (MaterialTheme.colorScheme.background == Color.Black) {
    Color.Black
  } else {
    MaterialTheme.colorScheme.surface
  }

@Composable
private fun TelegramSectionHeader(title: String, modifier: Modifier = Modifier) {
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


// ------------------------------------------------------------------ sort & view

/**
 * The Home Sort & View Options sheet (same SortDialog component), wired to
 * Telegram-only preferences so Telegram and Home never affect each other.
 */
@Composable
private fun TelegramSortViewDialog(isOpen: Boolean, onDismiss: () -> Unit) {
  val preferences = koinInject<BrowserPreferences>()
  val sortType by preferences.telegramSortType.collectAsState()
  val orderTitle by preferences.telegramSortOrderTitle.collectAsState()
  val orderDuration by preferences.telegramSortOrderDuration.collectAsState()
  val orderDate by preferences.telegramSortOrderDate.collectAsState()
  val orderSize by preferences.telegramSortOrderSize.collectAsState()
  val sortOrder = when (sortType) {
    VideoSortType.Title -> orderTitle
    VideoSortType.Duration -> orderDuration
    VideoSortType.Date -> orderDate
    VideoSortType.Size -> orderSize
  }
  val viewMode by preferences.telegramViewMode.collectAsState()
  val layoutMode by preferences.telegramLayoutMode.collectAsState()
  val showAudio by preferences.telegramShowAudioFiles.collectAsState()
  val showArchived by preferences.telegramShowArchivedChats.collectAsState()
  val showMuted by preferences.telegramShowMutedChats.collectAsState()
  val folderColumnsPortrait by preferences.telegramFolderGridColumnsPortrait.collectAsState()
  val folderColumnsLandscape by preferences.telegramFolderGridColumnsLandscape.collectAsState()
  val videoColumnsPortrait by preferences.telegramVideoGridColumnsPortrait.collectAsState()
  val videoColumnsLandscape by preferences.telegramVideoGridColumnsLandscape.collectAsState()

  val configuration = LocalConfiguration.current
  val isLandscape =
    configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  val folderColumns = if (isLandscape) folderColumnsLandscape else folderColumnsPortrait
  val videoColumns = if (isLandscape) videoColumnsLandscape else videoColumnsPortrait

  SortDialog(
    isOpen = isOpen,
    onDismiss = onDismiss,
    title = stringResource(R.string.sort_and_view_options),
    sortType = sortType.displayName,
    onSortTypeChange = { typeName ->
      VideoSortType.entries.find { it.displayName == typeName }?.let { newType ->
        if (newType == sortType) {
          val newOrder =
            if (sortOrder.isAscending) SortOrder.Descending else SortOrder.Ascending
          preferences.saveTelegramSortOrder(newType, newOrder)
        } else {
          preferences.telegramSortType.set(newType)
        }
      }
    },
    sortOrderAsc = sortOrder.isAscending,
    onSortOrderChange = { isAsc ->
      preferences.saveTelegramSortOrder(
        sortType,
        if (isAsc) SortOrder.Ascending else SortOrder.Descending,
      )
    },
    types = listOf(
      VideoSortType.Title.displayName,
      VideoSortType.Duration.displayName,
      VideoSortType.Date.displayName,
      VideoSortType.Size.displayName,
    ),
    typeLabels = listOf(
      stringResource(VideoSortType.Title.stringRes),
      stringResource(VideoSortType.Duration.stringRes),
      stringResource(VideoSortType.Date.stringRes),
      stringResource(VideoSortType.Size.stringRes),
    ),
    icons = listOf(
      Icons.Filled.Title,
      Icons.Filled.AccessTime,
      Icons.Filled.CalendarToday,
      Icons.Filled.SwapVert,
    ),
    viewModeSelector = MultiViewModeSelector(
      label = stringResource(R.string.view_mode),
      options = listOf(
        ViewModeOption(
          label = stringResource(R.string.view_mode_folder),
          icon = Icons.Filled.ViewModule,
          isSelected = viewMode == FolderViewMode.AlbumView,
          onClick = { preferences.telegramViewMode.set(FolderViewMode.AlbumView) },
        ),
        ViewModeOption(
          label = stringResource(R.string.view_mode_tree),
          icon = Icons.Filled.AccountTree,
          isSelected = viewMode == FolderViewMode.FileManager,
          onClick = { preferences.telegramViewMode.set(FolderViewMode.FileManager) },
        ),
        ViewModeOption(
          label = stringResource(R.string.view_mode_library),
          icon = Icons.Filled.VideoLibrary,
          isSelected = viewMode == FolderViewMode.MediaLibrary,
          onClick = { preferences.telegramViewMode.set(FolderViewMode.MediaLibrary) },
        ),
      ),
    ),
    layoutModeSelector = ViewModeSelector(
      label = stringResource(R.string.layout),
      firstOptionLabel = stringResource(R.string.layout_mode_list),
      secondOptionLabel = stringResource(R.string.layout_mode_grid),
      firstOptionIcon = Icons.AutoMirrored.Filled.ViewList,
      secondOptionIcon = Icons.Filled.GridView,
      isFirstOptionSelected = layoutMode == MediaLayoutMode.LIST,
      onViewModeChange = { isFirstOption ->
        preferences.telegramLayoutMode.set(
          if (isFirstOption) MediaLayoutMode.LIST else MediaLayoutMode.GRID,
        )
      },
    ),
    folderGridColumnSelector = if (layoutMode == MediaLayoutMode.GRID) {
      GridColumnSelector(
        currentValue = folderColumns,
        onValueChange = {
          if (isLandscape) {
            preferences.telegramFolderGridColumnsLandscape.set(it)
          } else {
            preferences.telegramFolderGridColumnsPortrait.set(it)
          }
        },
        valueRange = if (isLandscape) 3f..5f else 2f..4f,
        steps = 1,
      )
    } else {
      null
    },
    videoGridColumnSelector = if (layoutMode == MediaLayoutMode.GRID) {
      GridColumnSelector(
        currentValue = videoColumns,
        onValueChange = {
          if (isLandscape) {
            preferences.telegramVideoGridColumnsLandscape.set(it)
          } else {
            preferences.telegramVideoGridColumnsPortrait.set(it)
          }
        },
        valueRange = if (isLandscape) 3f..5f else 1f..3f,
        steps = 1,
      )
    } else {
      null
    },
    contentToggles = listOf(
      ContentToggle(
        label = stringResource(R.string.filter_audio_files),
        checked = showAudio,
        onCheckedChange = { preferences.telegramShowAudioFiles.set(it) },
      ),
      ContentToggle(
        label = "Archived Chats",
        checked = showArchived,
        onCheckedChange = { preferences.telegramShowArchivedChats.set(it) },
      ),
      ContentToggle(
        label = "Muted Chats",
        checked = showMuted,
        onCheckedChange = { preferences.telegramShowMutedChats.set(it) },
      ),
    ),
  )
}

/**
 * Folder sort: Title and Date (chat activity order) apply; Duration/Size
 * have no folder data and fall back to Date. Pinned folders stay first.
 */
private fun sortedTelegramFolders(
  folders: List<TelegramFolder>,
  sortType: VideoSortType,
  ascending: Boolean,
  locallyPinnedIds: Set<Long> = emptySet(),
): List<TelegramFolder> {
  val comparator = when (sortType) {
    VideoSortType.Title ->
      if (ascending) {
        compareBy<TelegramFolder> { it.title.lowercase() }
      } else {
        compareByDescending<TelegramFolder> { it.title.lowercase() }
      }
    else ->
      if (ascending) {
        compareBy<TelegramFolder> { it.order }.thenBy { it.title.lowercase() }
      } else {
        compareByDescending<TelegramFolder> { it.order }.thenBy { it.title.lowercase() }
      }
  }
  // Pinned first (Telegram-account pin or app-local pin); the chosen sort
  // applies inside the pinned group and inside the rest.
  return folders.sortedWith(
    compareByDescending<TelegramFolder> {
      it.isPinned || locallyPinnedIds.contains(it.chatId)
    }.then(comparator),
  )
}

/** Video/audio sort over the loaded items (same limitation as before). */
private fun sortedTelegramItems(
  items: List<TelegramVideoItem>,
  sortType: VideoSortType,
  ascending: Boolean,
): List<TelegramVideoItem> {
  val comparator = when (sortType) {
    VideoSortType.Title ->
      if (ascending) {
        compareBy<TelegramVideoItem> { it.title.lowercase() }
          .thenByDescending { it.dateSec }
      } else {
        compareByDescending<TelegramVideoItem> { it.title.lowercase() }
          .thenByDescending { it.dateSec }
      }
    VideoSortType.Duration ->
      if (ascending) {
        compareBy<TelegramVideoItem> { it.durationSec }.thenByDescending { it.dateSec }
      } else {
        compareByDescending<TelegramVideoItem> { it.durationSec }
          .thenByDescending { it.dateSec }
      }
    VideoSortType.Size ->
      if (ascending) {
        compareBy<TelegramVideoItem> { it.sizeBytes }.thenByDescending { it.dateSec }
      } else {
        compareByDescending<TelegramVideoItem> { it.sizeBytes }
          .thenByDescending { it.dateSec }
      }
    VideoSortType.Date ->
      if (ascending) {
        compareBy<TelegramVideoItem> { it.dateSec }
          .thenBy { it.chatId }
          .thenBy { it.messageId }
      } else {
        compareByDescending<TelegramVideoItem> { it.dateSec }
          .thenByDescending { it.chatId }
          .thenByDescending { it.messageId }
      }
  }
  return items.sortedWith(comparator)
}


/** Current Telegram sort direction for [sortType], as Compose state. */
@Composable
private fun rememberTelegramSortOrder(
  preferences: BrowserPreferences,
  sortType: VideoSortType,
): SortOrder {
  val orderTitle by preferences.telegramSortOrderTitle.collectAsState()
  val orderDuration by preferences.telegramSortOrderDuration.collectAsState()
  val orderDate by preferences.telegramSortOrderDate.collectAsState()
  val orderSize by preferences.telegramSortOrderSize.collectAsState()
  return when (sortType) {
    VideoSortType.Title -> orderTitle
    VideoSortType.Duration -> orderDuration
    VideoSortType.Date -> orderDate
    VideoSortType.Size -> orderSize
  }
}

// ------------------------------------------------------------------ tab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelegramTabContent() {
  val context = LocalContext.current
  val backStack = LocalBackStack.current
  val authState by TelegramManager.authState.collectAsState()
  val error by TelegramManager.error.collectAsState()
  val busy by TelegramManager.busy.collectAsState()
  val navigationBarHeight = LocalNavigationBarHeight.current
  var showSortDialog by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    TelegramManager.ensureStarted(context, explicit = true)
  }

  val topAppBarState = rememberTopAppBarState()
  val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

  Scaffold(
    modifier = Modifier.nestedScroll(rememberHeaderNestedScroll(scrollBehavior)),
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    containerColor = telegramScaffoldColor(),
    topBar = {
      BrowserTopBar(
        title = "Telegram",
        scrollBehavior = scrollBehavior,
        isInSelectionMode = false,
        selectedCount = 0,
        totalCount = 0,
        onBackClick = null,
        onCancelSelection = { },
        onSortClick = if (authState == TelegramAuthState.Ready) {
          { showSortDialog = true }
        } else {
          null
        },
        onSearchClick = null,
        onSettingsClick = { backStack.add(PreferencesScreen) },
        onDeleteClick = null,
        onRenameClick = null,
        isSingleSelection = false,
        onInfoClick = null,
        onPlayClick = null,
        onSelectAll = null,
        onInvertSelection = null,
        onDeselectAll = null,
        additionalActions = {
          if (authState == TelegramAuthState.Ready) {
            IconButton(onClick = { TelegramManager.refreshFolders() }) {
              Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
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
          .background(telegramSheetColor()),
      ) {
        Column(modifier = Modifier.fillMaxSize()) {
          val currentError = error
          if (currentError != null) {
            Surface(
              shape = RoundedCornerShape(2.dp),
              color = MaterialTheme.colorScheme.errorContainer,
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = currentError,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { TelegramManager.dismissError() }) {
                  Icon(Icons.Filled.Close, contentDescription = "Dismiss")
                }
              }
            }
          }

          when (val state = authState) {
            is TelegramAuthState.NoCredentials -> TelegramSetupForm()
            is TelegramAuthState.Connecting -> TelegramConnectingContent()
            is TelegramAuthState.LoggingOut -> TelegramCenteredProgress("Logging out...")
            is TelegramAuthState.Closed -> TelegramClosedContent()
            is TelegramAuthState.WaitPhone -> TelegramPhoneForm(busy)
            is TelegramAuthState.WaitCode -> TelegramCodeForm(
              state.phoneNumber, state.canResend, state.resendTimeoutSec, busy,
            )
            is TelegramAuthState.WaitPassword -> TelegramPasswordForm(state.hint, busy)
            is TelegramAuthState.Ready -> TelegramFolderList()
            is TelegramAuthState.Unsupported -> TelegramUnsupportedContent(
              state.message, state.canChangeNumber, busy,
            )
          }
        }
      }
    }
  }

  TelegramSortViewDialog(
    isOpen = showSortDialog && authState == TelegramAuthState.Ready,
    onDismiss = { showSortDialog = false },
  )
}

@Composable
private fun TelegramCenteredProgress(message: String) {
  LoadingState(
    icon = Icons.AutoMirrored.Filled.Send,
    title = message,
    message = "Please wait",
  )
}

@Composable
private fun TelegramUnsupportedContent(
  message: String,
  canChangeNumber: Boolean,
  busy: Boolean,
) {
  val context = LocalContext.current
  var changingNumber by remember { mutableStateOf(false) }
  if (changingNumber) {
    TelegramPhoneForm(busy = busy, onCancel = { changingNumber = false })
    return
  }
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 48.dp)
      .padding(bottom = 64.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(16.dp))
    if (canChangeNumber) {
      OutlinedButton(
        onClick = { changingNumber = true },
        shape = MaterialTheme.shapes.large,
      ) {
        Text("Change number")
      }
      Spacer(modifier = Modifier.height(8.dp))
    }
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Reset setup")
    }
  }
}

@Composable
private fun TelegramConnectingContent() {
  val context = LocalContext.current
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 48.dp)
      .padding(bottom = 64.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    CircularProgressIndicator()
    Spacer(modifier = Modifier.height(24.dp))
    Text(
      text = "Connecting to Telegram...",
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = "Please wait",
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(16.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Wrong api_id/api_hash? Reset setup")
    }
  }
}

@Composable
private fun TelegramClosedContent() {
  val context = LocalContext.current
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 48.dp)
      .padding(bottom = 64.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = "Telegram session is closed.",
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(16.dp))
    Button(
      onClick = { TelegramManager.ensureStarted(context, explicit = true) },
      modifier = Modifier.height(56.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Text("Reconnect")
    }
    Spacer(modifier = Modifier.height(8.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Reset setup")
    }
  }
}

@Composable
private fun TelegramSetupForm() {
  val context = LocalContext.current
  var apiIdText by rememberSaveable { mutableStateOf("") }
  var apiHashText by remember { mutableStateOf("") }
  var localError by rememberSaveable { mutableStateOf<String?>(null) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
  ) {
    item {
      Text(
        text = "First-time setup",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(vertical = 12.dp),
      )
      Text(
        text = "Log in at my.telegram.org, open \"API development tools\" and create " +
          "your api_id and api_hash, then enter them here. They are stored encrypted " +
          "on your phone only and are not hardcoded in the app.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(16.dp))
      OutlinedTextField(
        value = apiIdText,
        onValueChange = { apiIdText = it.filter { ch -> ch.isDigit() } },
        label = { Text("api_id") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(modifier = Modifier.height(12.dp))
      OutlinedTextField(
        value = apiHashText,
        onValueChange = { apiHashText = it.trim() },
        label = { Text("api_hash") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
      )
      val shownError = localError
      if (shownError != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = shownError,
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
        )
      }
      Spacer(modifier = Modifier.height(16.dp))
      Button(
        onClick = {
          val apiId = apiIdText.toIntOrNull()
          if (apiId == null || apiId <= 0 || apiHashText.isBlank()) {
            localError = "Enter a valid api_id (number) and api_hash."
          } else if (!TelegramManager.saveCredentials(context, apiId, apiHashText)) {
            localError = "Could not save the credentials securely. Try again."
          } else {
            localError = null
          }
        },
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = MaterialTheme.shapes.large,
      ) {
        Text("Save and continue")
      }
    }
  }
}

@Composable
private fun TelegramPhoneForm(
  busy: Boolean,
  onCancel: (() -> Unit)? = null,
  initialPhone: String = "+91",
) {
  val context = LocalContext.current
  var phone by rememberSaveable(initialPhone) { mutableStateOf(initialPhone) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
  ) {
    Text(
      text = "Telegram login",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(vertical = 12.dp),
    )
    Text(
      text = "Enter your Telegram phone number with country code. The OTP will arrive in the Telegram app or by SMS.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(16.dp))
    OutlinedTextField(
      value = phone,
      onValueChange = { phone = it },
      label = { Text("Phone number") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
      shape = MaterialTheme.shapes.large,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(16.dp))
    Button(
      onClick = { TelegramManager.submitPhoneNumber(phone) },
      enabled = !busy && phone.trim().length >= 8,
      modifier = Modifier.fillMaxWidth().height(56.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Text(if (busy) "Sending..." else "Send OTP")
    }
    Spacer(modifier = Modifier.height(8.dp))
    if (onCancel != null) {
      TextButton(onClick = onCancel) {
        Text("Cancel")
      }
    }
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Change api_id/api_hash (reset setup)")
    }
  }
}

@Composable
private fun TelegramCodeForm(
  phoneNumber: String,
  canResend: Boolean,
  resendTimeoutSec: Int,
  busy: Boolean,
) {
  val context = LocalContext.current
  var code by remember { mutableStateOf("") }
  var changingNumber by remember { mutableStateOf(false) }
  // Server timeout before TDLib accepts a resend; counts down locally.
  // A resend produces a fresh WaitCode (new timeout), which re-keys this.
  var resendInSec by remember(phoneNumber, resendTimeoutSec) {
    mutableStateOf(resendTimeoutSec)
  }
  LaunchedEffect(phoneNumber, resendTimeoutSec) {
    while (resendInSec > 0) {
      delay(1_000L)
      resendInSec--
    }
  }

  if (changingNumber) {
    TelegramPhoneForm(
      busy = busy,
      onCancel = { changingNumber = false },
      initialPhone = phoneNumber.ifBlank { "+91" },
    )
    return
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
  ) {
    Text(
      text = "OTP code",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(vertical = 12.dp),
    )
    Text(
      text = if (phoneNumber.isNotBlank()) {
        "Enter the code sent to $phoneNumber."
      } else {
        "Enter the code sent by Telegram."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(16.dp))
    OutlinedTextField(
      value = code,
      onValueChange = { code = it.filter { ch -> ch.isDigit() } },
      label = { Text("Code") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      shape = MaterialTheme.shapes.large,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(16.dp))
    Button(
      onClick = { TelegramManager.submitCode(code) },
      enabled = !busy && code.length >= 4,
      modifier = Modifier.fillMaxWidth().height(56.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Text(if (busy) "Checking..." else "Verify")
    }
    Spacer(modifier = Modifier.height(8.dp))
    if (canResend) {
      OutlinedButton(
        onClick = {
          // Restart the local countdown even if the fresh WaitCode
          // carries the same timeout value as the previous one.
          resendInSec = resendTimeoutSec
          TelegramManager.resendCode()
        },
        enabled = !busy && resendInSec <= 0,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = MaterialTheme.shapes.large,
      ) {
        Text(
          if (resendInSec > 0) "Resend code in ${resendInSec}s" else "Resend code",
        )
      }
      Spacer(modifier = Modifier.height(8.dp))
    }
    TextButton(onClick = { changingNumber = true }) {
      Text("Change number")
    }
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Reset setup (start over)")
    }
  }
}

@Composable
private fun TelegramPasswordForm(hint: String, busy: Boolean) {
  val context = LocalContext.current
  var password by remember { mutableStateOf("") }
  var changingNumber by remember { mutableStateOf(false) }

  if (changingNumber) {
    TelegramPhoneForm(busy = busy, onCancel = { changingNumber = false })
    return
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
  ) {
    Text(
      text = "2FA password",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(vertical = 12.dp),
    )
    Text(
      text = if (hint.isNotBlank()) {
        "Hint: $hint"
      } else {
        "Enter your Telegram two-step verification password."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(16.dp))
    OutlinedTextField(
      value = password,
      onValueChange = { password = it },
      label = { Text("Password") },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
      shape = MaterialTheme.shapes.large,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(16.dp))
    Button(
      onClick = { TelegramManager.submitPassword(password) },
      enabled = !busy && password.isNotEmpty(),
      modifier = Modifier.fillMaxWidth().height(56.dp),
      shape = MaterialTheme.shapes.large,
    ) {
      Text(if (busy) "Checking..." else "Log in")
    }
    Spacer(modifier = Modifier.height(8.dp))
    TextButton(onClick = { changingNumber = true }) {
      Text("Change number")
    }
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Reset setup (start over)")
    }
  }
}

@Composable
private fun TelegramFolderList() {
  val context = LocalContext.current
  val backStack = LocalBackStack.current
  val preferences = koinInject<BrowserPreferences>()
  val folders by TelegramManager.folders.collectAsState()
  val loading by TelegramManager.foldersLoading.collectAsState()
  val meName by TelegramManager.meName.collectAsState()
  val cacheSize by TelegramManager.cacheSizeBytes.collectAsState()
  val busy by TelegramManager.busy.collectAsState()
  val sortType by preferences.telegramSortType.collectAsState()
  val sortOrder = rememberTelegramSortOrder(preferences, sortType)
  val viewMode by preferences.telegramViewMode.collectAsState()
  val layoutMode by preferences.telegramLayoutMode.collectAsState()
  val showArchived by preferences.telegramShowArchivedChats.collectAsState()
  val showMuted by preferences.telegramShowMutedChats.collectAsState()
  val folderColumnsPortrait by preferences.telegramFolderGridColumnsPortrait.collectAsState()
  val folderColumnsLandscape by preferences.telegramFolderGridColumnsLandscape.collectAsState()
  var query by rememberSaveable { mutableStateOf("") }
  var showSettings by rememberSaveable { mutableStateOf(false) }
  val pinnedChatIdStrings by preferences.telegramPinnedChatIds.collectAsState()
  val locallyPinnedIds = remember(pinnedChatIdStrings) {
    pinnedChatIdStrings.mapNotNull { it.toLongOrNull() }.toSet()
  }

  fun toggleLocalPin(folder: TelegramFolder) {
    val id = folder.chatId.toString()
    val updated = if (pinnedChatIdStrings.contains(id)) {
      pinnedChatIdStrings - id
    } else {
      pinnedChatIdStrings + id
    }
    preferences.telegramPinnedChatIds.set(updated)
  }

  LaunchedEffect(showArchived) {
    TelegramManager.setIncludeArchivedChats(showArchived)
  }

  val isLandscape = LocalConfiguration.current.orientation ==
    android.content.res.Configuration.ORIENTATION_LANDSCAPE
  val folderColumns = if (isLandscape) folderColumnsLandscape else folderColumnsPortrait

  val visibleFolders =
    remember(folders, query, showArchived, showMuted, sortType, sortOrder, locallyPinnedIds) {
      val filtered = folders.filter { folder ->
        (showArchived || !folder.isArchived) &&
          (showMuted || !folder.isMuted) &&
          (query.isBlank() || folder.title.contains(query.trim(), ignoreCase = true))
      }
      sortedTelegramFolders(filtered, sortType, sortOrder.isAscending, locallyPinnedIds)
    }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = meName?.takeIf { it.isNotBlank() }?.let { "Logged in: $it" } ?: "Logged in",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      IconButton(onClick = { showSettings = !showSettings }) {
        Icon(Icons.Filled.Settings, contentDescription = "Telegram settings")
      }
    }

    if (showSettings) {
      Surface(
        shape = RoundedCornerShape(2.dp),
        color = telegramSheetColor(),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
          Text(
            text = "Telegram settings",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = "Cache size: ${cacheSize?.let { formatBytes(it) } ?: "—"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(12.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = { TelegramManager.clearCache() },
              enabled = !busy,
              shape = MaterialTheme.shapes.large,
            ) {
              Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Clear cache")
            }
            OutlinedButton(onClick = { TelegramManager.refreshCacheSize() }, shape = MaterialTheme.shapes.large) {
              Text("Refresh size")
            }
          }
          Spacer(modifier = Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { TelegramManager.logout() }, shape = MaterialTheme.shapes.large) {
              Icon(
                Icons.AutoMirrored.Filled.Logout,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Logout")
            }
            TextButton(onClick = { TelegramManager.resetAll(context) }) {
              Text("Reset setup")
            }
          }
        }
      }
    }

    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = {
        Text(
          text = if (viewMode == FolderViewMode.MediaLibrary) {
            "Search all videos"
          } else {
            "Search channels and groups"
          },
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      singleLine = true,
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
      shape = MaterialTheme.shapes.large,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 4.dp),
    )

    if (viewMode == FolderViewMode.MediaLibrary) {
      TelegramLibraryContent(query = query)
      return@Column
    }

    TelegramSectionHeader(title = "Channels and groups")

    when {
      loading && folders.isEmpty() -> TelegramCenteredProgress("Loading channels and groups...")
      visibleFolders.isEmpty() -> {
        EmptyState(
          icon = Icons.Filled.Folder,
          title = if (folders.isEmpty()) "No channels or groups" else "No results",
          message = if (folders.isEmpty()) {
            "No channels or groups found."
          } else {
            "Nothing matches your search or filters."
          },
        )
      }
      else -> {
        val sections: List<Pair<String?, List<TelegramFolder>>> =
          if (viewMode == FolderViewMode.FileManager) {
            listOf(
              "Channels" to visibleFolders.filter { it.kind == TelegramFolderKind.CHANNEL },
              "Groups" to visibleFolders.filter { it.kind == TelegramFolderKind.GROUP },
              "Saved Messages" to visibleFolders.filter { it.kind == TelegramFolderKind.SAVED },
            ).filter { it.second.isNotEmpty() }
          } else {
            listOf(null to visibleFolders)
          }

        if (layoutMode == MediaLayoutMode.GRID) {
          LazyVerticalGrid(
            columns = GridCells.Fixed(folderColumns.coerceAtLeast(1)),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            for ((sectionTitle, sectionFolders) in sections) {
              if (sectionTitle != null) {
                item(
                  key = "section-$sectionTitle",
                  span = { GridItemSpan(maxLineSpan) },
                ) {
                  TelegramSectionHeader(title = sectionTitle)
                }
              }
              gridItems(sectionFolders, key = { it.chatId }) { folder ->
                TelegramFolderGridCard(
                  folder = folder,
                  isPinned = folder.isPinned || locallyPinnedIds.contains(folder.chatId),
                  isLocallyPinned = locallyPinnedIds.contains(folder.chatId),
                  onTogglePin = { toggleLocalPin(folder) },
                ) {
                  backStack.add(TelegramFolderScreen(folder.chatId, folder.title))
                }
              }
            }
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            for ((sectionTitle, sectionFolders) in sections) {
              if (sectionTitle != null) {
                item(key = "section-$sectionTitle") {
                  TelegramSectionHeader(title = sectionTitle)
                }
              }
              items(sectionFolders, key = { it.chatId }) { folder ->
                TelegramFolderRow(
                  folder = folder,
                  isPinned = folder.isPinned || locallyPinnedIds.contains(folder.chatId),
                  isLocallyPinned = locallyPinnedIds.contains(folder.chatId),
                  onTogglePin = { toggleLocalPin(folder) },
                ) {
                  backStack.add(TelegramFolderScreen(folder.chatId, folder.title))
                }
              }
            }
          }
        }
      }
    }
  }
}

private fun telegramFolderKindLabel(folder: TelegramFolder, isPinned: Boolean = false): String {
  val kind = when (folder.kind) {
    TelegramFolderKind.CHANNEL -> "Channel"
    TelegramFolderKind.GROUP -> "Group"
    TelegramFolderKind.SAVED -> "Saved Messages"
  }
  val flags = ArrayList<String>()
  if (isPinned) flags.add("Pinned")
  if (folder.isArchived) flags.add("Archived")
  if (folder.isMuted) flags.add("Muted")
  return if (flags.isEmpty()) kind else "$kind  •  ${flags.joinToString("  •  ")}"
}

/**
 * Long-press Pin/Unpin menu for a folder. The pin is app-local only; it
 * never changes the Telegram account's pinned chats.
 */
@Composable
private fun TelegramFolderPinMenu(
  expanded: Boolean,
  isLocallyPinned: Boolean,
  onDismiss: () -> Unit,
  onTogglePin: () -> Unit,
) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    DropdownMenuItem(
      text = { Text(if (isLocallyPinned) "Unpin" else "Pin to top") },
      leadingIcon = {
        Icon(Icons.Filled.PushPin, contentDescription = null)
      },
      onClick = {
        onDismiss()
        onTogglePin()
      },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramFolderRow(
  folder: TelegramFolder,
  isPinned: Boolean,
  isLocallyPinned: Boolean,
  onTogglePin: () -> Unit,
  onClick: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  Box {
    Surface(
      shape = RoundedCornerShape(2.dp),
      color = telegramSheetColor(),
      modifier = Modifier
        .fillMaxWidth()
        .combinedClickable(
          onClick = onClick,
          onLongClick = { menuExpanded = true },
        ),
    ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TelegramThumbnail(
        fileId = folder.photoFileId,
        minithumbnail = folder.minithumbnail,
        modifier = Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(14.dp)),
      )
      Spacer(modifier = Modifier.width(16.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = folder.title,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = telegramFolderKindLabel(folder, isPinned),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Filled.Folder,
        contentDescription = if (isPinned) "Pinned" else null,
        tint = if (isPinned) {
          MaterialTheme.colorScheme.primary
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.size(20.dp),
      )
    }
    }
    TelegramFolderPinMenu(
      expanded = menuExpanded,
      isLocallyPinned = isLocallyPinned,
      onDismiss = { menuExpanded = false },
      onTogglePin = onTogglePin,
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TelegramFolderGridCard(
  folder: TelegramFolder,
  isPinned: Boolean,
  isLocallyPinned: Boolean,
  onTogglePin: () -> Unit,
  onClick: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  Box {
    Surface(
      shape = RoundedCornerShape(2.dp),
      color = telegramSheetColor(),
      modifier = Modifier
        .fillMaxWidth()
        .combinedClickable(
          onClick = onClick,
          onLongClick = { menuExpanded = true },
        ),
    ) {
    Column {
      Box {
        TelegramThumbnail(
          fileId = folder.photoFileId,
          minithumbnail = folder.minithumbnail,
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp)),
        )
        if (isPinned) {
          Icon(
            imageVector = Icons.Filled.PushPin,
            contentDescription = "Pinned",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(6.dp)
              .size(22.dp)
              .background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                RoundedCornerShape(50),
              )
              .padding(4.dp),
          )
        }
      }
      Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(
          text = folder.title,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = telegramFolderKindLabel(folder, isPinned),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    }
    TelegramFolderPinMenu(
      expanded = menuExpanded,
      isLocallyPinned = isLocallyPinned,
      onDismiss = { menuExpanded = false },
      onTogglePin = onTogglePin,
    )
  }
}

// ------------------------------------------------------------------ library

@Composable
private fun TelegramLibraryContent(query: String) {
  val preferences = koinInject<BrowserPreferences>()
  val scope = rememberCoroutineScope()
  val sortType by preferences.telegramSortType.collectAsState()
  val sortOrder = rememberTelegramSortOrder(preferences, sortType)
  val includeAudio by preferences.telegramShowAudioFiles.collectAsState()
  val includeArchived by preferences.telegramShowArchivedChats.collectAsState()

  var items by remember { mutableStateOf<List<TelegramVideoItem>>(emptyList()) }
  var cursor by remember { mutableStateOf(TelegramLibraryCursor()) }
  var loading by remember { mutableStateOf(false) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var loadJob by remember { mutableStateOf<Job?>(null) }
  var loadGeneration by remember { mutableStateOf(0) }

  fun loadPage(reset: Boolean) {
    if (loading && !reset) return
    if (reset) loadJob?.cancel()
    loading = true
    loadError = null
    val myGeneration = ++loadGeneration
    val startCursor = if (reset) TelegramLibraryCursor() else cursor
    val querySnapshot = query.trim()
    loadJob = scope.launch {
      try {
        val page = withContext(Dispatchers.IO) {
          TelegramManager.loadLibraryPage(
            querySnapshot,
            startCursor,
            includeAudio,
            includeArchived,
          )
        }
        cursor = page.nextCursor
        items = if (reset) {
          page.items
        } else {
          val merged = LinkedHashMap<String, TelegramVideoItem>()
          for (item in items) merged["${item.chatId}:${item.messageId}"] = item
          for (item in page.items) {
            val key = "${item.chatId}:${item.messageId}"
            if (!merged.containsKey(key)) merged[key] = item
          }
          merged.values.toList()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (myGeneration == loadGeneration) {
          loadError = e.message ?: "Could not load videos"
        }
      } finally {
        // A superseded job must not clear the newer job's spinner.
        if (myGeneration == loadGeneration) loading = false
      }
    }
  }

  LaunchedEffect(query, includeAudio, includeArchived) {
    if (query.isNotBlank()) delay(450)
    items = emptyList()
    cursor = TelegramLibraryCursor()
    loadPage(reset = true)
  }

  val displayed = remember(items, sortType, sortOrder) {
    sortedTelegramItems(items, sortType, sortOrder.isAscending)
  }

  TelegramSectionHeader(title = "All videos")

  val shownError = loadError
  if (shownError != null) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = shownError,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = { loadPage(reset = true) }) {
        Text("Retry")
      }
    }
  }

  TelegramVideoList(
    displayed = displayed,
    loading = loading,
    exhausted = cursor.exhausted,
    emptyMessage = "No videos found.",
    showChatTitle = true,
    onLoadMore = { loadPage(reset = false) },
  )
}

// ------------------------------------------------------------------ video list

@Composable
private fun TelegramVideoList(
  displayed: List<TelegramVideoItem>,
  loading: Boolean,
  exhausted: Boolean,
  emptyMessage: String,
  showChatTitle: Boolean,
  onLoadMore: () -> Unit,
) {
  val context = LocalContext.current
  val preferences = koinInject<BrowserPreferences>()
  val fileStates by TelegramManager.fileStates.collectAsState()
  val explicitDownloadIds by TelegramManager.explicitDownloadIds.collectAsState()
  // Manager-owned: the download survives leaving this screen, and its
  // state comes back from the manager flow when the screen returns.
  val downloadingIds by TelegramManager.downloadingIds.collectAsState()
  val layoutMode by preferences.telegramLayoutMode.collectAsState()
  val videoColumnsPortrait by preferences.telegramVideoGridColumnsPortrait.collectAsState()
  val videoColumnsLandscape by preferences.telegramVideoGridColumnsLandscape.collectAsState()

  val isLandscape = LocalConfiguration.current.orientation ==
    android.content.res.Configuration.ORIENTATION_LANDSCAPE
  val videoColumns = if (isLandscape) videoColumnsLandscape else videoColumnsPortrait

  // After Load more, scroll to the first newly loaded item so the new
  // videos are visible instead of appearing silently below the fold.
  val listState = rememberLazyListState()
  val gridState = rememberLazyGridState()
  var previousCount by remember { mutableStateOf(0) }
  LaunchedEffect(displayed.size) {
    val previous = previousCount
    previousCount = displayed.size
    if (previous > 0 && displayed.size > previous) {
      if (layoutMode == MediaLayoutMode.GRID) {
        gridState.animateScrollToItem(previous)
      } else {
        listState.animateScrollToItem(previous)
      }
    }
  }

  fun startDownload(item: TelegramVideoItem) {
    if (downloadingIds.contains(item.fileId)) return
    TelegramManager.startExplicitDownload(context, item) { result ->
      result
        .onSuccess { location ->
          Toast.makeText(context, "Downloaded: $location", Toast.LENGTH_LONG).show()
        }
        .onFailure { error ->
          Toast.makeText(
            context,
            "Download failed: ${error.message}",
            Toast.LENGTH_LONG,
          ).show()
        }
    }
  }

  when {
    loading && displayed.isEmpty() -> TelegramCenteredProgress("Loading videos...")
    displayed.isEmpty() -> {
      Column(modifier = Modifier.fillMaxSize()) {
        EmptyState(
          icon = Icons.Filled.Folder,
          title = "No videos",
          message = emptyMessage,
          modifier = Modifier.weight(1f),
        )
        if (!exhausted) {
          TelegramLoadMoreFooter(loading = loading, onLoadMore = onLoadMore)
        }
      }
    }
    layoutMode == MediaLayoutMode.GRID -> {
      LazyVerticalGrid(
        columns = GridCells.Fixed(videoColumns.coerceAtLeast(1)),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        gridItemsIndexed(
          displayed,
          key = { _, item -> "${item.chatId}:${item.messageId}" },
        ) { index, item ->
          TelegramVideoGridCard(
            item = item,
            fileState = fileStates[item.fileId],
            isDownloading = downloadingIds.contains(item.fileId),
            isExplicitDownload = explicitDownloadIds.contains(item.fileId),
            showChatTitle = showChatTitle,
            onClick = { TelegramPlayback.playItems(context, displayed, index) },
            onDownload = { startDownload(item) },
          )
        }
        if (!exhausted) {
          item(span = { GridItemSpan(maxLineSpan) }) {
            TelegramLoadMoreFooter(loading = loading, onLoadMore = onLoadMore)
          }
        }
      }
    }
    else -> {
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        itemsIndexed(
          displayed,
          key = { _, item -> "${item.chatId}:${item.messageId}" },
        ) { index, item ->
          TelegramVideoRow(
            item = item,
            fileState = fileStates[item.fileId],
            isDownloading = downloadingIds.contains(item.fileId),
            isExplicitDownload = explicitDownloadIds.contains(item.fileId),
            showChatTitle = showChatTitle,
            onClick = { TelegramPlayback.playItems(context, displayed, index) },
            onDownload = { startDownload(item) },
          )
        }
        if (!exhausted) {
          item {
            TelegramLoadMoreFooter(loading = loading, onLoadMore = onLoadMore)
          }
        }
      }
    }
  }
}

@Composable
private fun TelegramLoadMoreFooter(loading: Boolean, onLoadMore: () -> Unit) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (loading) {
      CircularProgressIndicator()
    } else {
      OutlinedButton(onClick = onLoadMore, shape = MaterialTheme.shapes.large) {
        Text("Load more videos")
      }
    }
  }
}

@Composable
private fun TelegramVideoRow(
  item: TelegramVideoItem,
  fileState: org.drinkless.tdlib.TdApi.File?,
  isDownloading: Boolean,
  isExplicitDownload: Boolean,
  showChatTitle: Boolean,
  onClick: () -> Unit,
  onDownload: () -> Unit,
) {
  val local = fileState?.local
  // Play-only streaming must not look like a download: badge and progress
  // belong to explicit Download-button downloads only.
  val isDownloaded = isExplicitDownload && local?.isDownloadingCompleted == true
  val downloading = !isDownloaded &&
    (isDownloading || (isExplicitDownload && local?.isDownloadingActive == true))
  val progress = if (item.sizeBytes > 0L && local != null) {
    ((local.downloadedSize * 100L) / item.sizeBytes).toInt().coerceIn(0, 100)
  } else {
    0
  }
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = telegramSheetColor(),
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onClick() },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(contentAlignment = Alignment.Center) {
        TelegramThumbnail(
          fileId = item.thumbnailFileId,
          minithumbnail = item.minithumbnail,
          modifier = Modifier
            .width(104.dp)
            .height(60.dp)
            .clip(RoundedCornerShape(14.dp)),
        )
        Icon(
          imageVector = if (item.isAudio) Icons.Filled.MusicNote else Icons.Filled.PlayArrow,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier
            .size(30.dp)
            .background(
              MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
              RoundedCornerShape(50),
            )
            .padding(4.dp),
        )
      }
      Spacer(modifier = Modifier.width(16.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = buildVideoMeta(item, showChatTitle),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (downloading && !isDownloaded) {
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = "Downloading $progress%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }
      if (isDownloaded) {
        Icon(
          imageVector = Icons.Filled.CheckCircle,
          contentDescription = "Downloaded",
          tint = MaterialTheme.colorScheme.primary,
        )
      } else {
        IconButton(onClick = onDownload) {
          if (downloading) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp))
          } else {
            Icon(Icons.Filled.Download, contentDescription = "Download")
          }
        }
      }
    }
  }
}

@Composable
private fun TelegramVideoGridCard(
  item: TelegramVideoItem,
  fileState: org.drinkless.tdlib.TdApi.File?,
  isDownloading: Boolean,
  isExplicitDownload: Boolean,
  showChatTitle: Boolean,
  onClick: () -> Unit,
  onDownload: () -> Unit,
) {
  val local = fileState?.local
  // Play-only streaming must not look like a download: badge and progress
  // belong to explicit Download-button downloads only.
  val isDownloaded = isExplicitDownload && local?.isDownloadingCompleted == true
  val downloading = !isDownloaded &&
    (isDownloading || (isExplicitDownload && local?.isDownloadingActive == true))
  Surface(
    shape = RoundedCornerShape(2.dp),
    color = telegramSheetColor(),
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onClick() },
  ) {
    Column {
      Box {
        TelegramThumbnail(
          fileId = item.thumbnailFileId,
          minithumbnail = item.minithumbnail,
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp)),
        )
        if (item.durationSec > 0) {
          Text(
            text = formatDuration(item.durationSec),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier
              .align(Alignment.BottomEnd)
              .padding(6.dp)
              .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
              .padding(horizontal = 7.dp, vertical = 2.dp),
          )
        }
        if (isDownloaded) {
          Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = "Downloaded",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(6.dp)
              .size(22.dp),
          )
        } else {
          IconButton(
            onClick = onDownload,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(2.dp)
              .size(36.dp),
          ) {
            if (downloading) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp))
            } else {
              Icon(
                Icons.Filled.Download,
                contentDescription = "Download",
                tint = Color.White,
                modifier = Modifier
                  .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50))
                  .padding(4.dp),
              )
            }
          }
        }
      }
      Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(
          text = item.title,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = buildVideoMeta(item, showChatTitle),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}


// ------------------------------------------------------------------ folder detail

@Serializable
data class TelegramFolderScreen(
  val chatId: Long,
  val title: String,
) : Screen {

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val context = LocalContext.current
    val backStack = LocalBackStack.current
    val scope = rememberCoroutineScope()
    val preferences = koinInject<BrowserPreferences>()
    val sortType by preferences.telegramSortType.collectAsState()
    val sortOrder = rememberTelegramSortOrder(preferences, sortType)
    val includeAudio by preferences.telegramShowAudioFiles.collectAsState()
    var showSortDialog by rememberSaveable { mutableStateOf(false) }

    var items by remember(chatId) { mutableStateOf<List<TelegramVideoItem>>(emptyList()) }
    var cursor by remember(chatId) { mutableStateOf(TelegramVideoCursor()) }
    var loading by remember(chatId) { mutableStateOf(false) }
    var loadError by remember(chatId) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(chatId) { mutableStateOf("") }
    var loadJob by remember(chatId) { mutableStateOf<Job?>(null) }
    var loadGeneration by remember(chatId) { mutableStateOf(0) }

    fun loadPage(reset: Boolean, querySnapshot: String = query) {
      if (loading && !reset) return
      if (reset) loadJob?.cancel()
      loading = true
      loadError = null
      val myGeneration = ++loadGeneration
      val startCursor = if (reset) TelegramVideoCursor() else cursor
      val audioSnapshot = includeAudio
      loadJob = scope.launch {
        try {
          val page = withContext(Dispatchers.IO) {
            TelegramManager.loadVideoPage(
              chatId,
              querySnapshot.trim(),
              startCursor,
              audioSnapshot,
            )
          }
          cursor = page.nextCursor
          items = if (reset) {
            page.items
          } else {
            val merged = LinkedHashMap<Long, TelegramVideoItem>()
            for (item in items) merged[item.messageId] = item
            for (item in page.items) {
              if (!merged.containsKey(item.messageId)) merged[item.messageId] = item
            }
            merged.values.toList()
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (myGeneration == loadGeneration) {
            loadError = e.message ?: "Could not load videos"
          }
        } finally {
          // A superseded job must not clear the newer job's spinner.
          if (myGeneration == loadGeneration) loading = false
        }
      }
    }

    // Process-death restore can land straight on this screen without the
    // Telegram tab ever starting TDLib.
    LaunchedEffect(Unit) {
      TelegramManager.ensureStarted(context)
    }

    LaunchedEffect(chatId, query, includeAudio) {
      if (query.isNotBlank()) delay(450)
      // Wait for a cold TDLib start to reach Ready instead of failing the
      // first page load; login-needed states return at once.
      if (!TelegramManager.awaitReady(25_000L)) {
        loadError = "Telegram login is not ready. Check login in the Telegram tab."
        return@LaunchedEffect
      }
      items = emptyList()
      cursor = TelegramVideoCursor()
      loadPage(reset = true)
    }

    // Login finished (in the Telegram tab) after this screen already
    // failed to load: reload instead of leaving the error up forever.
    val authState by TelegramManager.authState.collectAsState()
    LaunchedEffect(authState) {
      if (authState == TelegramAuthState.Ready && loadError != null && !loading) {
        loadError = null
        loadPage(reset = true)
      }
    }

    val displayed = remember(items, sortType, sortOrder) {
      sortedTelegramItems(items, sortType, sortOrder.isAscending)
    }

    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

    Scaffold(
      modifier = Modifier.nestedScroll(rememberHeaderNestedScroll(scrollBehavior)),
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      containerColor = telegramScaffoldColor(),
      topBar = {
        BrowserTopBar(
          title = title,
          scrollBehavior = scrollBehavior,
          isInSelectionMode = false,
          selectedCount = 0,
          totalCount = 0,
          onBackClick = { backStack.navigateBack() },
          onCancelSelection = { },
          onSortClick = { showSortDialog = true },
          onSearchClick = null,
          onSettingsClick = { backStack.add(PreferencesScreen) },
          onDeleteClick = null,
          onRenameClick = null,
          isSingleSelection = false,
          onInfoClick = null,
          onPlayClick = null,
          onSelectAll = null,
          onInvertSelection = null,
          onDeselectAll = null,
          additionalActions = {
            IconButton(onClick = { loadPage(reset = true) }) {
              Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
          },
        )
      },
    ) { padding ->
      ContentSurfaceContainer(
        navigationBarHeight = LocalNavigationBarHeight.current,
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
            .background(telegramSheetColor()),
        ) {
          Column(modifier = Modifier.fillMaxSize()) {
            OutlinedTextField(
              value = query,
              onValueChange = { query = it },
              placeholder = {
                Text(
                  text = "Search videos in this folder",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              },
              singleLine = true,
              leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
              shape = MaterialTheme.shapes.large,
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )

            val shownError = loadError
            if (shownError != null) {
              Text(
                text = shownError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
              )
            }

            TelegramVideoList(
              displayed = displayed,
              loading = loading,
              exhausted = cursor.exhausted,
              emptyMessage = "No videos found in this folder.",
              showChatTitle = false,
              onLoadMore = { loadPage(reset = false) },
            )
          }
        }
      }
    }

    TelegramSortViewDialog(
      isOpen = showSortDialog,
      onDismiss = { showSortDialog = false },
    )
  }
}

// ------------------------------------------------------------------ shared UI helpers

@Composable
private fun TelegramThumbnail(
  fileId: Int?,
  minithumbnail: ByteArray?,
  modifier: Modifier = Modifier,
) {
  // Collect only this file's state: collecting the whole map recomposed
  // every visible thumbnail on every file update anywhere (download
  // progress ticks included), which kept CPU busy while browsing.
  val fileStateFlow = remember(fileId) {
    TelegramManager.fileStates
      .map { states -> if (fileId != null) states[fileId] else null }
      .distinctUntilChanged()
  }
  val fileState by fileStateFlow.collectAsState(initial = null)
  val local = fileState?.local
  val localPath = local?.path
  val prefix = local?.downloadedPrefixSize ?: 0L
  val completed = local?.isDownloadingCompleted == true &&
    !localPath.isNullOrBlank()
  val downloading = local?.isDownloadingActive == true
  var thumbAttempts by remember(fileId) { mutableStateOf(0) }

  // Re-runs when a download ends: success (completed) stops here, failure
  // (not completed, no longer downloading) retries - bounded, so a
  // permanently failing thumbnail cannot loop re-requests. thumbAttempts
  // is an effect key: a request that fails without ever flipping
  // `downloading` still re-runs this effect for the next attempt instead
  // of stopping after one try. The delay gives a slow download start
  // time to flip `downloading` before another attempt is spent; the
  // manager also dedupes requests for an already-downloading file.
  LaunchedEffect(fileId, completed, downloading, thumbAttempts) {
    if (fileId != null && !completed && !downloading && thumbAttempts < 3) {
      if (thumbAttempts > 0) delay(3_000L)
      thumbAttempts++
      TelegramManager.requestThumbnail(fileId)
    }
  }

  // Key on "has any downloaded prefix", not the prefix size itself: the
  // size changes on every progress update and re-decoded the bitmap each
  // time. The partial file only needs decoding once, then again when the
  // download completes.
  val bitmap by produceState<android.graphics.Bitmap?>(
    initialValue = null,
    fileId, localPath, prefix > 0L, completed, minithumbnail,
  ) {
    value = withContext(Dispatchers.IO) {
      var decoded: Bitmap? = null
      if (!localPath.isNullOrBlank() && (completed || prefix > 0L)) {
        decoded = decodeSampledThumbnailFile(localPath)
      }
      if (decoded == null && minithumbnail != null && minithumbnail.isNotEmpty()) {
        decoded = decodeSampledThumbnailBytes(minithumbnail)
      }
      decoded
    }
  }

  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    val currentBitmap = bitmap
    if (currentBitmap != null) {
      Image(
        bitmap = currentBitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        imageVector = Icons.Filled.Folder,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * Decodes a thumbnail file downsampled towards ~256 px instead of at
 * full size: a large/corrupt thumbnail file must not OOM the list.
 * Returns null on any failure, including OutOfMemoryError.
 */
private fun decodeSampledThumbnailFile(path: String): Bitmap? {
  return try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
      null
    } else {
      val options = BitmapFactory.Options().apply {
        inSampleSize = thumbnailSampleSize(bounds.outWidth, bounds.outHeight)
      }
      BitmapFactory.decodeFile(path, options)
    }
  } catch (e: Throwable) {
    null
  }
}

private fun decodeSampledThumbnailBytes(bytes: ByteArray): Bitmap? {
  return try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
      null
    } else {
      val options = BitmapFactory.Options().apply {
        inSampleSize = thumbnailSampleSize(bounds.outWidth, bounds.outHeight)
      }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
  } catch (e: Throwable) {
    null
  }
}

/** Power-of-two sample size bringing both dimensions under ~512 px. */
private fun thumbnailSampleSize(width: Int, height: Int): Int {
  var sampleSize = 1
  while (
    width / (sampleSize * 2) >= THUMBNAIL_TARGET_PX ||
    height / (sampleSize * 2) >= THUMBNAIL_TARGET_PX
  ) {
    sampleSize *= 2
  }
  return sampleSize
}

private const val THUMBNAIL_TARGET_PX = 256

private fun buildVideoMeta(item: TelegramVideoItem, showChatTitle: Boolean = false): String {
  val parts = ArrayList<String>()
  if (showChatTitle && item.chatTitle.isNotBlank()) parts.add(item.chatTitle)
  if (item.durationSec > 0) parts.add(formatDuration(item.durationSec))
  if (item.sizeBytes > 0L) parts.add(formatBytes(item.sizeBytes))
  if (item.width > 0 && item.height > 0) parts.add("${item.width}x${item.height}")
  if (item.dateSec > 0) parts.add(formatDate(item.dateSec))
  return parts.joinToString("  •  ")
}

internal fun formatDuration(totalSec: Int): String {
  val hours = totalSec / 3600
  val minutes = (totalSec % 3600) / 60
  val seconds = totalSec % 60
  return if (hours > 0) {
    String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(Locale.US, "%d:%02d", minutes, seconds)
  }
}

internal fun formatBytes(bytes: Long): String {
  if (bytes < 1024L) return "$bytes B"
  val kb = bytes / 1024.0
  if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
  val mb = kb / 1024.0
  if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
  val gb = mb / 1024.0
  return String.format(Locale.US, "%.2f GB", gb)
}

private fun formatDate(dateSec: Int): String {
  val format = SimpleDateFormat("dd MMM yyyy", Locale.US)
  return format.format(Date(dateSec.toLong() * 1000L))
}
