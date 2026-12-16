package xyz.mpv.rex.ui.player

import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode

class PlayerObserver(
  private val activity: PlayerActivity,
) : MPVLib.EventObserver {
  // Events arrive on mpv's thread; by the time the posted runnable runs on
  // the UI thread the activity may already be finishing/destroyed, so the
  // exiting check is repeated inside the runnable and any failure there is
  // contained instead of crashing the UI thread.
  private fun dispatch(block: () -> Unit) {
    if (activity.player.isExiting) return
    activity.runOnUiThread {
      if (activity.player.isExiting || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
      runCatching(block).onFailure { e ->
        android.util.Log.e("PlayerObserver", "Observer dispatch failed", e)
      }
    }
  }

  override fun eventProperty(property: String) {
    dispatch { activity.onObserverEvent(property) }
  }

  override fun eventProperty(
    property: String,
    value: Long,
  ) {
    dispatch { activity.onObserverEvent(property, value) }
  }

  override fun eventProperty(
    property: String,
    value: Boolean,
  ) {
    dispatch { activity.onObserverEvent(property, value) }
  }

  override fun eventProperty(
    property: String,
    value: String,
  ) {
    dispatch { activity.onObserverEvent(property, value) }
  }

  override fun eventProperty(
    property: String,
    value: Double,
  ) {
    dispatch { activity.onObserverEvent(property, value) }
  }

  @Suppress("EmptyFunctionBlock")
  override fun eventProperty(
    property: String,
    value: MPVNode,
  ) {
    dispatch { activity.onObserverEvent(property, value) }
  }

  override fun event(eventId: Int, data: MPVNode) {
    dispatch { activity.event(eventId) }
  }
}
