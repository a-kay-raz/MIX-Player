package xyz.mpv.rex.ui.browser

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.icons.RexIcon
import xyz.mpv.rex.ui.icons.RexIcons
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.browser.folderlist.FolderListScreen
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkStreamingScreen
import xyz.mpv.rex.ui.browser.playlist.PlaylistScreen
import xyz.mpv.rex.stream.StreamTabContent
import xyz.mpv.rex.cs3.Cs3TabContent
import xyz.mpv.rex.telegram.TelegramTabContent
import xyz.mpv.rex.ui.browser.recentlyplayed.RecentlyPlayedScreen
import xyz.mpv.rex.ui.browser.shorts.ShortsScreen
import xyz.mpv.rex.ui.browser.you.YouScreen
import xyz.mpv.rex.ui.browser.selection.SelectionManager
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayer
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerDefaults
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.ui.motion.RexMotion
import xyz.mpv.rex.ui.motion.RexPress
import xyz.mpv.rex.ui.browser.components.softFloatingShadow
import xyz.mpv.rex.ui.theme.MpvexShortsTheme
import xyz.mpv.rex.ui.theme.pillShape

@Serializable
object MainScreen : Screen {
  // Use a companion object to store state more persistently
  private var persistentSelectedTab: Int = 0
  private var persistentPreviousTab: Int = 0
  
  private val _tabRequest = MutableSharedFlow<Int>(extraBufferCapacity = 1)
  val tabRequest = _tabRequest.asSharedFlow()

  private val _scrollToTopRequest = MutableSharedFlow<String>(extraBufferCapacity = 1)
  val scrollToTopRequest = _scrollToTopRequest.asSharedFlow()

  fun requestTab(tab: Int) {
    _tabRequest.tryEmit(tab)
  }
  
  fun requestPreviousTab() {
    _tabRequest.tryEmit(persistentPreviousTab)
  }

  // Shared state that can be updated by FileSystemBrowserScreen
  private val _isInSelectionModeShared = MutableStateFlow(false)
  val isInSelectionModeShared = _isInSelectionModeShared.asStateFlow()
  
  private val _shouldHideNavigationBar = MutableStateFlow(false)
  val shouldHideNavigationBar = _shouldHideNavigationBar.asStateFlow()

  /**
   * Height of the navigation bar + device inset currently painted under the browser, as seen by
   * anything composed *outside* this screen — in practice the mini player sheet, which lives in the
   * activity window so its page can cover pushed screens and therefore cannot read this tree's
   * composition locals.
   *
   * `null` means "no answer": this screen has not composed yet, or has been pushed over. The sheet
   * then docks on the window edge instead of on a bar that may not be painted.
   */
  private val _miniPlayerBottomChromeHeight = MutableStateFlow<Dp?>(null)
  val miniPlayerBottomChromeHeight = _miniPlayerBottomChromeHeight.asStateFlow()
  
  private val _isBrowserBottomBarVisible = MutableStateFlow(false)
  val isBrowserBottomBarVisible = _isBrowserBottomBarVisible.asStateFlow()
  
  private val _sharedVideoSelectionManager = MutableStateFlow<Any?>(null)
  val sharedVideoSelectionManager = _sharedVideoSelectionManager.asStateFlow()
  
  // Check if the selection contains only videos and update navigation bar visibility accordingly
  private val _onlyVideosSelected = MutableStateFlow(false)
  val onlyVideosSelected = _onlyVideosSelected.asStateFlow()
  
  // Track when permission denied screen is showing to hide FAB
  private val _isPermissionDenied = MutableStateFlow(false)
  val isPermissionDenied = _isPermissionDenied.asStateFlow()
  
  /**
   * Update selection state and navigation bar visibility
   * This method should be called whenever selection changes
   */
  fun updateSelectionState(
    isInSelectionMode: Boolean,
    isOnlyVideosSelected: Boolean,
    selectionManager: Any?
  ) {
    _isInSelectionModeShared.value = isInSelectionMode
    _onlyVideosSelected.value = isOnlyVideosSelected
    _sharedVideoSelectionManager.value = selectionManager
    
    // Only hide navigation bar when videos are selected AND in selection mode
    // This fixes the issue where bottom bar disappears when only videos are selected
    _shouldHideNavigationBar.value = isInSelectionMode && isOnlyVideosSelected
  }
  
  /**
   * Update permission state to control FAB visibility
   */
  fun updatePermissionState(isDenied: Boolean) {
    _isPermissionDenied.value = isDenied
  }

  /**
   * Get current permission denied state
   */
  fun getPermissionDeniedState(): Boolean = _isPermissionDenied.value

  /**
   * Update bottom navigation bar visibility based on floating bottom bar state
   */
  fun updateBottomBarVisibility(shouldShow: Boolean) {
    // Hide bottom navigation when floating bottom bar is visible
    _shouldHideNavigationBar.value = !shouldShow
  }

  @Composable
  @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
  override fun Content() {
    var selectedTab by remember {
      mutableIntStateOf(persistentSelectedTab)
    }
    
    var previousTab by remember {
      mutableIntStateOf(persistentPreviousTab)
    }

    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val browserPreferences = koinInject<BrowserPreferences>()
    val appearancePreferences = koinInject<AppearancePreferences>()
    val miniPlayerStateManager = koinInject<MiniPlayerStateManager>()
    val miniPlayerState by miniPlayerStateManager.state.collectAsState()
    val isShortsEnabled by browserPreferences.enableShorts.collectAsState()
    val enableTabYou by browserPreferences.enableTabYou.collectAsState()
    val enableTabRecents by browserPreferences.enableTabRecents.collectAsState()
    val enableTabPlaylists by browserPreferences.enableTabPlaylists.collectAsState()
    val enableTabNetwork by browserPreferences.enableTabNetwork.collectAsState()
    val enableTabTelegram by browserPreferences.enableTabTelegram.collectAsState()
    val enableTabStream by browserPreferences.enableTabStream.collectAsState()
    val enableTabCs3 by browserPreferences.enableTabCs3.collectAsState()
    val bottomNavOrder by browserPreferences.bottomNavOrder.collectAsState()
    val motionPreset by appearancePreferences.navigationMotionStyle.collectAsState()
    val showNavigationBarNames by appearancePreferences.showNavigationBarNames.collectAsState()
    // Names hidden = icons only, so the pill slims down; content reserve and
    // the mini player dock follow the same total so no extra gap opens up.
    val glassNavBarHeight = if (showNavigationBarNames) GlassNavBarHeight else GlassNavBarHeightNoNames
    val glassNavTotalHeight = glassNavBarHeight + GlassNavBottomMargin
    val customProfileImagePath by appearancePreferences.customProfileImagePath.collectAsState()

    val customAvatarBitmap = remember(customProfileImagePath) {
      if (customProfileImagePath.isNotBlank()) {
        val file = java.io.File(customProfileImagePath)
        if (file.exists()) {
          try {
            android.graphics.BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
          } catch (e: Exception) {
            null
          }
        } else null
      } else null
    }

    val homeLabel = stringResource(R.string.home)
    val shortsLabel = stringResource(R.string.shorts)
    val youLabel = stringResource(R.string.you)
    val recentsLabel = stringResource(R.string.recents)
    val playlistsLabel = stringResource(R.string.playlists)
    val networkLabel = stringResource(R.string.network)
    val telegramLabel = stringResource(R.string.telegram)
    val streamLabel = stringResource(R.string.stream_tab)

    val visibleTabs = remember(
      isShortsEnabled, enableTabYou, enableTabRecents, enableTabPlaylists, enableTabNetwork,
      enableTabTelegram, enableTabStream, enableTabCs3,
      bottomNavOrder,
      homeLabel, shortsLabel, youLabel, recentsLabel, playlistsLabel, networkLabel, telegramLabel,
      streamLabel
    ) {
      val rawTabs = buildList {
        add(
          VisibleTab("home", homeLabel, Icons.Filled.Home, RexIcons.Home) {
            FolderListScreen.Content()
          }
        )
        if (isShortsEnabled) {
          add(
            VisibleTab("shorts", shortsLabel, Icons.Outlined.VideoLibrary, RexIcons.VideoLibrary) {
              ShortsScreen().Content()
            }
          )
        }
        if (!enableTabYou) {
          if (enableTabRecents) {
            add(
              VisibleTab("recents", recentsLabel, Icons.Filled.History, RexIcons.History) {
                RecentlyPlayedScreen.Content()
              }
            )
          }
          if (enableTabPlaylists) {
            add(
              VisibleTab("playlists", playlistsLabel, Icons.AutoMirrored.Filled.PlaylistPlay, RexIcons.PlaylistPlay) {
                PlaylistScreen.Content()
              }
            )
          }
        }
        if (enableTabNetwork) {
          add(
            VisibleTab("network", networkLabel, Icons.Filled.Language, RexIcons.Language) {
              NetworkStreamingScreen.Content()
            }
          )
        }
        if (enableTabTelegram) {
          add(
            VisibleTab("telegram", telegramLabel, Icons.AutoMirrored.Filled.Send, RexIcons.Telegram) {
              TelegramTabContent()
            }
          )
        }
        if (enableTabStream) {
          add(
            VisibleTab("stream", streamLabel, Icons.Filled.PlayCircle, RexIcons.Stream) {
              StreamTabContent()
            }
          )
        }
        if (enableTabCs3) {
          add(
            VisibleTab("cs3", "CS3", Icons.Filled.PlayCircle, null) {
              Cs3TabContent()
            }
          )
        }
        if (enableTabYou) {
          add(
            VisibleTab("you", youLabel, Icons.Filled.AccountCircle, RexIcons.Person) {
              YouScreen.Content()
            }
          )
        }
      }

      val orderList = browserPreferences.getBottomNavOrder()
      rawTabs.sortedBy { tab ->
        val idx = orderList.indexOf(tab.id)
        if (idx == -1) Int.MAX_VALUE else idx
      }
    }

    // Keep the selected tab stable by id: if the selected tab is hidden
    // (e.g. Telegram turned off in Appearance while it was open), fall back
    // to Home instead of landing on whichever tab took its index.
    var selectedTabId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(visibleTabs, selectedTab) {
      val currentId = visibleTabs.getOrNull(selectedTab)?.id
      when {
        currentId != null && (selectedTabId == null || currentId == selectedTabId) ->
          selectedTabId = currentId
        selectedTabId != null && visibleTabs.none { it.id == selectedTabId } -> {
          val homeIdx = visibleTabs.indexOfFirst { it.id == "home" }
          selectedTab = if (homeIdx != -1) homeIdx else 0
          selectedTabId = visibleTabs.getOrNull(selectedTab)?.id
        }
        else -> {
          // Tab order changed under the same index: follow the selected id.
          val idx = visibleTabs.indexOfFirst { it.id == selectedTabId }
          if (idx != -1) selectedTab = idx else selectedTabId = currentId
        }
      }
    }

    // Intercept back button when on Shorts tab to return to Home or previous tab
    val shortsIdx = visibleTabs.indexOfFirst { it.id == "shorts" }
    val homeIdx = visibleTabs.indexOfFirst { it.id == "home" }
    androidx.activity.compose.BackHandler(enabled = shortsIdx != -1 && selectedTab == shortsIdx) {
      val targetTab = when {
        previousTab != shortsIdx && previousTab in visibleTabs.indices -> previousTab
        homeIdx != -1 -> homeIdx
        else -> visibleTabs.indices.firstOrNull { it != shortsIdx } ?: 0
      }
      selectedTab = targetTab
      selectedTabId = visibleTabs.getOrNull(targetTab)?.id
    }


    // Shared state (across the app) collected reactively via StateFlow
    val isInSelectionMode by _isInSelectionModeShared.collectAsState()
    val hideNavigationBar by _shouldHideNavigationBar.collectAsState()
    val rawSelectionManager by _sharedVideoSelectionManager.collectAsState()
    val videoSelectionManager = rawSelectionManager as? SelectionManager<*, *>

    // Publish the navigation bar's real height to the activity, because the mini player sheet is
    // composed *beside* this screen (in MainActivity's window, so it can cover pushed screens) and
    // cannot see this tree's composition locals. This mirrors the `isNavBarVisible` used by the
    // Scaffold below: no bar in selection mode, or when there is only one tab. Shorts keeps its
    // bar (black) like every other tab; Shorts clears mini-player state on entry, so this only
    // matters if playback restarts while on Shorts — then docking above the bar is correct.
    //
    // Zero when there is no bar, so the sheet docks on the window edge rather than leaving a 64 dp
    // gap above a navigation bar that is not being painted.
    val navBarVisibleForSheet = !hideNavigationBar && visibleTabs.size > 1
    val navBarInsetForSheet =
      ShortNavigationBarDefaults.windowInsets.asPaddingValues().calculateBottomPadding()
    LaunchedEffect(navBarVisibleForSheet, navBarInsetForSheet, glassNavTotalHeight) {
      _miniPlayerBottomChromeHeight.value =
        if (navBarVisibleForSheet) glassNavTotalHeight + GlassNavMiniPlayerGap + navBarInsetForSheet else navBarInsetForSheet
    }
    // While this screen is pushed over (or not composed), it publishes nothing; the activity then
    // falls back to treating the bar as absent rather than guessing.
    DisposableEffect(Unit) {
      onDispose { _miniPlayerBottomChromeHeight.value = null }
    }

    // Update persistent state whenever tab changes
    LaunchedEffect(selectedTab) {
      if (selectedTab != persistentSelectedTab) {
        previousTab = persistentSelectedTab
        persistentPreviousTab = previousTab
      }
      android.util.Log.d("MainScreen", "selectedTab changed to: $selectedTab (was ${persistentSelectedTab}), previousTab is $previousTab")
      persistentSelectedTab = selectedTab
    }

    // Handle tab requests from other screens
    LaunchedEffect(Unit) {
      tabRequest.collect { tab ->
        selectedTab = tab
        selectedTabId = null // re-adopted from the new index by the effect above
      }
    }

    // Shorts renders on black; pin the Scaffold backdrop black while it is active so no
    // light-mode flash shows behind the black bar/page during the tab transition.
    val backdropIsShorts = isShortsEnabled && shortsIdx != -1 && selectedTab == shortsIdx

    // Scaffold with bottom navigation bar
    Scaffold(
      modifier = Modifier.fillMaxSize(),
      // The screen tone behind the content surface. The cards are painted in
      // `surface` and the gaps between them only read as gaps because this
      // backdrop is the darker `surfaceContainer`; leaving the Scaffold on the
      // default `background` made the filled sheet sit on an almost identical
      // tone.
      containerColor = if (backdropIsShorts) Color.Black else MaterialTheme.colorScheme.surfaceContainer,
      bottomBar = {
        // Animated bottom navigation bar with slide animations.
        // Shorts keeps its bar like every other tab, but opaque black (white icons) wrapped
        // in the forced-black Shorts theme (MpvexShortsTheme) so it stays black whatever
        // the user's theme is. The video frame is inset above the bar (see ShortsScreen),
        // so the opaque bar covers no content.
        val shortsIdx = visibleTabs.indexOfFirst { it.id == "shorts" }
        val isShortsTabActive = isShortsEnabled && shortsIdx != -1 && selectedTab == shortsIdx

        AnimatedVisibility(
            visible = !hideNavigationBar && visibleTabs.size > 1,
            // Dock expand: the navigation bar grows out of the bottom edge it is anchored to.
            enter = RexMotion.dockEnter(LocalContext.current),
            exit = RexMotion.dockExit(LocalContext.current)
          ) {
            val navBarBottomInset = ShortNavigationBarDefaults.windowInsets.asPaddingValues().calculateBottomPadding()
            // The expressive navigation bar animates a pill behind the selected item and swaps the
            // icon for its filled variant, instead of cross-fading a fixed rounded rectangle.
            val barContent: @Composable () -> Unit = {
              // iOS-style floating glass pill: translucent gradient + rim (drawn glass).
              val darkGlass = isShortsTabActive ||
                MaterialTheme.colorScheme.surface.luminance() < 0.5f
              // AMOLED (pure-black background): black glass — black fill, subtle
              // rim, selected tab in the theme accent.
              // Shorts theme is also pure black, but its pill keeps the drawn
              // dark glass exactly as before.
              val amoledGlass = !isShortsTabActive &&
                MaterialTheme.colorScheme.background == Color.Black
              // Selected tab follows the app theme accent — the same
              // colorScheme.primary the rest of the UI uses (FAB, switches,
              // selected chips). Dynamic/preset themes change it, the AMOLED
              // scheme keeps the base primary, and MpvexShortsTheme resolves
              // dark+AMOLED keeping the user's accent hue, so this one value
              // is correct on every pill variant and recomposes on theme change.
              val accent = MaterialTheme.colorScheme.primary
              val unselectedColor = if (darkGlass) Color.White else Color(0xFF1C1C1E)
              val crowded = visibleTabs.size > 5
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(
                    start = 16.dp, end = 16.dp,
                    bottom = navBarBottomInset + GlassNavBottomMargin,
                  )
                  .height(glassNavBarHeight)
                  .softFloatingShadow(pillShape, MiniPlayerDefaults.FloatingElevation)
                  .clip(pillShape)
                  .background(
                    Brush.verticalGradient(
                      if (amoledGlass) listOf(
                        Color.White.copy(alpha = 0.04f),
                        Color.Black.copy(alpha = 0.88f),
                      ) else if (darkGlass) listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.Black.copy(alpha = 0.42f),
                      ) else listOf(
                        Color.White.copy(alpha = 0.72f),
                        Color.White.copy(alpha = 0.48f),
                      )
                    )
                  )
                  .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                      listOf(
                        Color.White.copy(alpha = if (amoledGlass) 0.28f else if (darkGlass) 0.45f else 0.9f),
                        Color.White.copy(alpha = if (amoledGlass) 0.06f else if (darkGlass) 0.10f else 0.35f),
                      )
                    ),
                    shape = pillShape,
                  ),
              ) {
                Row(
                  modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 5.dp),
                  horizontalArrangement = Arrangement.spacedBy(2.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  visibleTabs.forEachIndexed { index, tab ->
                    val isSelected = selectedTab == index
                    val isYouTabWithCustomAvatar = tab.id == "you" && customAvatarBitmap != null
                    val interactionSource = remember { MutableInteractionSource() }
                    val pressScale by RexPress.pressScale(interactionSource)
                    val bubbleColor by animateColorAsState(
                      targetValue = if (isSelected) {
                        // Bubble tinted from the theme accent, like a
                        // primaryContainer wash: stronger on the black AMOLED
                        // pill so it reads, lighter on the light pill so the
                        // (darker, saturated) light-theme primary stays legible.
                        if (amoledGlass) accent.copy(alpha = 0.26f)
                        else if (darkGlass) accent.copy(alpha = 0.30f)
                        else accent.copy(alpha = 0.16f)
                      } else Color.Transparent,
                      label = "glassNavBubble",
                    )
                    val itemColor by animateColorAsState(
                      targetValue = if (isSelected) accent else unselectedColor,
                      label = "glassNavItemColor",
                    )
                    Column(
                      modifier = Modifier
                        .weight(if (showNavigationBarNames && crowded && isSelected) 1.5f else 1f)
                        .fillMaxSize()
                        .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                        .clip(pillShape)
                        .background(bubbleColor)
                        .then(
                          if (isSelected) Modifier.border(
                            width = 0.5.dp,
                            color = Color.White.copy(alpha = if (amoledGlass) 0.18f else if (darkGlass) 0.22f else 0.6f),
                            shape = pillShape,
                          ) else Modifier
                        )
                        .clickable(interactionSource = interactionSource, indication = null) {
                          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                          if (isSelected) {
                            _scrollToTopRequest.tryEmit(tab.id)
                          } else {
                            selectedTab = index
                            selectedTabId = tab.id
                          }
                        },
                      horizontalAlignment = Alignment.CenterHorizontally,
                      verticalArrangement = Arrangement.Center,
                    ) {
                      if (isYouTabWithCustomAvatar) {
                        Image(
                          bitmap = customAvatarBitmap!!,
                          contentDescription = tab.label,
                          contentScale = ContentScale.Crop,
                          modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .border(
                              width = if (isSelected) 1.5.dp else 1.dp,
                              color = if (isSelected) accent
                              else unselectedColor.copy(alpha = 0.5f),
                              shape = CircleShape,
                            ),
                        )
                      } else if (tab.id == "cs3") {
                        Cs3NavIcon(
                          contentDescription = tab.label,
                          isSelected = isSelected,
                          tint = itemColor,
                        )
                      } else if (tab.rexIcon != null) {
                        RexIcon(
                          icon = tab.rexIcon,
                          contentDescription = tab.label,
                          isFilled = isSelected,
                          modifier = Modifier.size(24.dp),
                          tint = itemColor,
                        )
                      } else {
                        Icon(tab.icon, contentDescription = tab.label, tint = itemColor)
                      }
                      // Crowded (6-7 tabs): only the selected tab keeps its label, like the
                      // reference; with 5 or fewer every tab is labelled. Names hidden in
                      // Appearance removes every label (icons keep contentDescription).
                      if (showNavigationBarNames && (!crowded || isSelected)) {
                        Text(
                          text = tab.label,
                          color = itemColor,
                          fontSize = 11.sp,
                          fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                    }
                  }
                }
              }
            }
            if (isShortsTabActive) {
              MpvexShortsTheme { barContent() }
            } else {
              barContent()
            }
          }
        }
    ) { _ ->
      Box(modifier = Modifier.fillMaxSize()) {
        val fabBottomPadding = 64.dp

        AnimatedContent(
          targetState = selectedTab,
          transitionSpec = {
            val forward = targetState > initialState
            val (enter, exit) = RexMotion.screenTransition(
              context = context,
              forward = forward,
              style = motionPreset,
            )
            (enter togetherWith exit).apply {
              targetContentZIndex = if (forward) 1f else -1f
            }
          },
          label = "tab_animation"
        ) { targetTab ->
          val isNavBarVisible = !hideNavigationBar && visibleTabs.size > 1
          val navBarBottomInset = ShortNavigationBarDefaults.windowInsets.asPaddingValues().calculateBottomPadding()
          // Docks the content sheet flush against the top edge of the navigation bar (64.dp bar
          // height + device navigation bar inset). Shorts is full-bleed behind its transparent
          // bar and consumes this height for its in-page UI padding instead (see ShortPageItem).
          // If the bottom bar is hidden, the content sheet still reserves the device inset so
          // its rounded corners clear the 3-button bar.
          val navBarHeight = if (isNavBarVisible) glassNavTotalHeight + GlassNavContentGap + navBarBottomInset else navBarBottomInset
          
          CompositionLocalProvider(
            LocalNavigationBarHeight provides navBarHeight,
            LocalBottomBarPresent provides isNavBarVisible,
            LocalMiniPlayerActive provides miniPlayerState.isPlaybackActive,
          ) {
            if (targetTab in visibleTabs.indices) {
              visibleTabs[targetTab].content()
            } else {
              FolderListScreen.Content()
            }
          }
        }
      }
    }

  }
}

// Floating glass pill nav: bar height + small gap above the device inset, so the pill
// sits low near the screen edge (inset still respected, no gesture-bar collision).
// Content reserves pill total height + GlassNavContentGap + inset: the extra gap keeps
// the content card's rounded bottom edge visibly separate from the pill instead of flush
// against its top. The mini player docks GlassNavMiniPlayerGap above the pill.
private val GlassNavBarHeight = 64.dp
// Icons-only pill (names hidden in Appearance): slimmer, same icon/bubble.
private val GlassNavBarHeightNoNames = 52.dp
private val GlassNavBottomMargin = 4.dp

private val GlassNavContentGap = 12.dp
private val GlassNavMiniPlayerGap = 8.dp

// CompositionLocal for navigation bar height
val LocalNavigationBarHeight = compositionLocalOf { 0.dp }

// CompositionLocal for bottom navigation bar visibility
val LocalBottomBarPresent = compositionLocalOf { false }

// CompositionLocal for whether mini player playback is currently active
val LocalMiniPlayerActive = compositionLocalOf { false }

// CloudStream nav icon: a cloud with a play triangle, drawn instead of using
// the icon font (whose subset has no cloud glyph) so it reads differently
// from StreaM's play_circle at a glance. Same 24.dp slot and tint as every
// other nav icon; filled when selected, outlined when not, like the rest.
@Composable
private fun Cs3NavIcon(contentDescription: String, isSelected: Boolean, tint: Color) {
  Canvas(
    modifier = Modifier
      .size(24.dp)
      .then(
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
      if (isSelected) {
        // Even-odd fill knocks the triangle out of the filled cloud, so the
        // selected bubble shows through it on every pill variant.
        val filled = Path().apply {
          fillType = PathFillType.EvenOdd
          addPath(cloud)
          addPath(play)
        }
        drawPath(filled, color = tint)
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

private data class VisibleTab(
  val id: String,
  val label: String,
  val icon: androidx.compose.ui.graphics.vector.ImageVector,
  val rexIcon: xyz.mpv.rex.ui.icons.MaterialSymbolIcon? = null,
  val content: @Composable () -> Unit
)
