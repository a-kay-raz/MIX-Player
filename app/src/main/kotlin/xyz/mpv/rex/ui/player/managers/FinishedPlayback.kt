package xyz.mpv.rex.ui.player.managers

import `is`.xyz.mpv.MPVLib

/**
 * Shared finished-video detection for the Previous-restart and
 * Play-restart behaviours, so every play path (centre button,
 * miniplayer, media session) agrees on what "finished" means.
 */
object FinishedPlayback {
  /**
   * True when the current file has played to its end and the player is
   * sitting in the keep-open finished state (close-after-end off, or
   * autoplay-next off mid-playlist).
   *
   * A known positive duration is required: a live stream (no duration)
   * never counts as finished, so Play stays a normal unpause there.
   * Pass 0 for an unknown duration/position.
   */
  fun isFinished(durationSec: Double, posSec: Double): Boolean {
    if (durationSec <= 0) return false
    if (runCatching { MPVLib.getPropertyBoolean("eof-reached") }.getOrNull() == true) return true
    return posSec >= durationSec - 1 &&
      runCatching { MPVLib.getPropertyBoolean("pause") }.getOrNull() == true
  }

  /**
   * Seek the already-loaded file back to the start. No reload, so
   * resume-position logic cannot seek back to the saved end position.
   * Callers unpause their own way (audio focus, state update, ...).
   */
  fun seekToBeginning() {
    runCatching { MPVLib.command("seek", "0", "absolute") }
  }
}
