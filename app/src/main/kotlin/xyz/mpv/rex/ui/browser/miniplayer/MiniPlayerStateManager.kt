package xyz.mpv.rex.ui.browser.miniplayer

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.MediaPlaybackService
import xyz.mpv.rex.ui.player.HeadlessPlaybackController
import xyz.mpv.rex.ui.player.RepeatMode
import xyz.mpv.rex.ui.player.managers.FinishedPlayback
import xyz.mpv.rex.preferences.PlayerPreferences
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import `is`.xyz.mpv.MPVLib

data class MiniPlayerState(
  val isPlaybackActive: Boolean = false,
  val title: String = "",
  val artist: String = "",
  val currentPositionMs: Long = 0L,
  val durationMs: Long = 0L,
  val isPaused: Boolean = false,
  val thumbnail: Bitmap? = null,
  val videoPath: String? = null,
  val hasNext: Boolean = false,
  val hasPrevious: Boolean = false,
  val nextTitle: String? = null,
  val prevTitle: String? = null,
  val nextThumbnail: Bitmap? = null,
  val prevThumbnail: Bitmap? = null,
  val shuffleEnabled: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.OFF,
)

/**
 * Central state manager for the Mini Player component.
 * Coordinates real-time state between MediaPlaybackService, PlayerActivity, and MainScreen.
 */
class MiniPlayerStateManager : KoinComponent {
  private val playerPreferences: PlayerPreferences by inject()
  private val headlessPlaybackController: HeadlessPlaybackController by inject()

  private val _state = MutableStateFlow(MiniPlayerState())
  val state: StateFlow<MiniPlayerState> = _state.asStateFlow()

  @Volatile
  var onNextHandler: (() -> Unit)? = null

  @Volatile
  var onPreviousHandler: (() -> Unit)? = null

  init {
    runCatching {
      val initShuffle = playerPreferences.shuffleEnabled.get()
      val initRepeat = playerPreferences.repeatMode.get()
      _state.update {
        it.copy(
          shuffleEnabled = initShuffle,
          repeatMode = initRepeat,
        )
      }
    }
  }

  /**
   * Partial state update. Null (the default) means "keep the current
   * value"; the merge happens inside [_state.update] against the latest
   * state, so concurrent updaters (service, player, headless controller)
   * cannot lose each other's changes the way call-time default arguments
   * read from `_state.value` could.
   *
   * The nullable fields use a sentinel default instead of null so callers
   * can still explicitly clear them by passing null (e.g. clearing the
   * next/previous thumbnails while the new ones load).
   */
  fun updateState(
    isPlaybackActive: Boolean? = null,
    title: String? = null,
    artist: String? = null,
    currentPositionMs: Long? = null,
    durationMs: Long? = null,
    isPaused: Boolean? = null,
    thumbnail: Bitmap? = UNSET_BITMAP,
    videoPath: String? = UNSET_STRING,
    hasNext: Boolean? = null,
    hasPrevious: Boolean? = null,
    nextTitle: String? = UNSET_STRING,
    prevTitle: String? = UNSET_STRING,
    nextThumbnail: Bitmap? = UNSET_BITMAP,
    prevThumbnail: Bitmap? = UNSET_BITMAP,
    shuffleEnabled: Boolean? = null,
    repeatMode: RepeatMode? = null,
  ) {
    _state.update { current ->
      current.copy(
        isPlaybackActive = isPlaybackActive ?: current.isPlaybackActive,
        title = title ?: current.title,
        artist = artist ?: current.artist,
        currentPositionMs = currentPositionMs ?: current.currentPositionMs,
        durationMs = durationMs ?: current.durationMs,
        isPaused = isPaused ?: current.isPaused,
        thumbnail = if (thumbnail === UNSET_BITMAP) current.thumbnail else thumbnail,
        videoPath = if (videoPath === UNSET_STRING) current.videoPath else videoPath,
        hasNext = hasNext ?: current.hasNext,
        hasPrevious = hasPrevious ?: current.hasPrevious,
        nextTitle = if (nextTitle === UNSET_STRING) current.nextTitle else nextTitle,
        prevTitle = if (prevTitle === UNSET_STRING) current.prevTitle else prevTitle,
        nextThumbnail = if (nextThumbnail === UNSET_BITMAP) current.nextThumbnail else nextThumbnail,
        prevThumbnail = if (prevThumbnail === UNSET_BITMAP) current.prevThumbnail else prevThumbnail,
        shuffleEnabled = shuffleEnabled ?: current.shuffleEnabled,
        repeatMode = repeatMode ?: current.repeatMode,
      )
    }
  }

  private companion object {
    // Identity-compared sentinels for "argument not provided" on nullable
    // parameters; never stored in state.
    val UNSET_BITMAP: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val UNSET_STRING: String = String(charArrayOf('\u0000')) + "miniplayer-unset"
  }

  fun togglePlayPause() {
    val current = _state.value
    // Finished video: Play restarts it from the start instead of
    // unpausing at the end position, where nothing would move.
    if (current.isPaused &&
      FinishedPlayback.isFinished(
        durationSec = current.durationMs / 1000.0,
        posSec = current.currentPositionMs / 1000.0,
      )
    ) {
      FinishedPlayback.seekToBeginning()
      runCatching {
        MPVLib.setPropertyBoolean("pause", false)
      }
      _state.update { it.copy(isPaused = false, currentPositionMs = 0L) }
      return
    }
    val newPaused = !current.isPaused
    runCatching {
      MPVLib.setPropertyBoolean("pause", newPaused)
    }
    _state.update { it.copy(isPaused = newPaused) }
  }

  fun toggleShuffle() {
    val newShuffle = !_state.value.shuffleEnabled
    runCatching {
      playerPreferences.shuffleEnabled.set(newShuffle)
    }
    _state.update { it.copy(shuffleEnabled = newShuffle) }
    if (headlessPlaybackController.isSessionActive) {
      headlessPlaybackController.onShuffleToggled(newShuffle)
    }
  }

  fun cycleRepeatMode() {
    val nextMode = when (_state.value.repeatMode) {
      RepeatMode.OFF -> RepeatMode.ONE
      RepeatMode.ONE -> RepeatMode.ALL
      RepeatMode.ALL -> RepeatMode.OFF
    }
    runCatching {
      playerPreferences.repeatMode.set(nextMode)
      when (nextMode) {
        RepeatMode.OFF, RepeatMode.ALL -> {
          MPVLib.setPropertyString("loop-playlist", "no")
          MPVLib.setPropertyString("loop-file", "no")
        }
        RepeatMode.ONE -> {
          MPVLib.setPropertyString("loop-playlist", "no")
          MPVLib.setPropertyString("loop-file", "inf")
        }
      }
    }
    _state.update { it.copy(repeatMode = nextMode) }
    if (headlessPlaybackController.isSessionActive) {
      headlessPlaybackController.onRepeatModeChanged(nextMode)
    }
  }

  fun seekTo(positionMs: Long) {
    runCatching {
      MPVLib.setPropertyDouble("time-pos", positionMs / 1000.0)
    }
    _state.update { it.copy(currentPositionMs = positionMs) }
  }

  fun playNext() {
    val currentNextThumb = _state.value.nextThumbnail
    val currentNextTitle = _state.value.nextTitle
    if (!currentNextTitle.isNullOrBlank()) {
      MediaPlaybackService.thumbnail = currentNextThumb
      _state.update {
        it.copy(
          title = currentNextTitle,
          thumbnail = currentNextThumb,
          nextThumbnail = null,
          prevThumbnail = null,
        )
      }
    }
    val handler = onNextHandler
    if (handler != null) {
      handler.invoke()
    } else {
      runCatching {
        MPVLib.command("playlist-next")
      }
    }
  }

  fun playPrevious() {
    val currentPrevThumb = _state.value.prevThumbnail
    val currentPrevTitle = _state.value.prevTitle
    if (!currentPrevTitle.isNullOrBlank()) {
      MediaPlaybackService.thumbnail = currentPrevThumb
      _state.update {
        it.copy(
          title = currentPrevTitle,
          thumbnail = currentPrevThumb,
          nextThumbnail = null,
          prevThumbnail = null,
        )
      }
    }
    val handler = onPreviousHandler
    if (handler != null) {
      handler.invoke()
    } else {
      runCatching {
        MPVLib.command("playlist-prev")
      }
    }
  }

  @Volatile
  var savedPlayerIntent: Intent? = null

  @Volatile
  var onCloseHandler: (() -> Unit)? = null

  fun closeMiniPlayer(context: Context) {
    onCloseHandler?.invoke()
    runCatching {
      context.stopService(Intent(context, MediaPlaybackService::class.java))
    }
    clearState()
  }

  /**
   * Full reset: playback fields, thumbnails/titles and handlers. Owners
   * (PlayerActivity, HeadlessPlaybackController) re-register their
   * handlers when they become active again, so clearing them here cannot
   * strand a live session without next/previous/close handling, and a
   * stale handler can never keep a destroyed activity reachable.
   * Shuffle/repeat preferences are kept.
   */
  fun clearState() {
    savedPlayerIntent = null
    onNextHandler = null
    onPreviousHandler = null
    onCloseHandler = null
    _state.update {
      MiniPlayerState(
        shuffleEnabled = it.shuffleEnabled,
        repeatMode = it.repeatMode,
      )
    }
  }

  fun openPlayer(context: Context) {
    val intent = Intent(context, PlayerActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
      // Direct mini player mode: hand the live headless MPV session over to PlayerActivity
      // instead of starting a fresh playback (which would double-create MPV).
      if (headlessPlaybackController.isSessionActive) {
        putExtra("attach_existing_session", true)
        putParcelableArrayListExtra("playlist", ArrayList(headlessPlaybackController.activeUris))
        putExtra("playlist_index", headlessPlaybackController.activeIndex)
        putExtra("title", headlessPlaybackController.activeTitle)
      }
    }
    context.startActivity(
      intent,
      ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, 0).toBundle()
    )
  }
}

