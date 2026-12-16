package xyz.mpv.rex.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Crash-loop breaker. Native SIGSEGV bypasses the Java exception
 * handler, and every relaunch used to take the exact same startup
 * path that just crashed (eager native thumbnail init, TDLib cold
 * start from a history poster). If the process starts repeatedly
 * within a short window, this launch runs in safe mode: eager
 * native work is skipped so the user can at least reach the UI.
 * Surviving [SURVIVE_MS] clears the counter.
 */
object StartupGuard {
  private const val TAG = "StartupGuard"
  private const val PREFS = "startup_guard"
  private const val KEY_LAST_START = "last_start_ms"
  private const val KEY_RAPID_COUNT = "rapid_count"
  private const val RAPID_WINDOW_MS = 90_000L
  private const val SURVIVE_MS = 90_000L
  private const val RAPID_LIMIT = 2

  @Volatile
  var safeMode: Boolean = false
    private set

  fun onAppStart(context: Context) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val last = prefs.getLong(KEY_LAST_START, 0L)
    val rapid = if (now - last in 1..RAPID_WINDOW_MS) {
      prefs.getInt(KEY_RAPID_COUNT, 0) + 1
    } else {
      0
    }
    safeMode = rapid >= RAPID_LIMIT
    if (safeMode) {
      Log.w(TAG, "Repeated rapid starts ($rapid): safe mode for this launch")
    }
    prefs.edit()
      .putLong(KEY_LAST_START, now)
      .putInt(KEY_RAPID_COUNT, if (safeMode) 0 else rapid)
      .apply()
    Handler(Looper.getMainLooper()).postDelayed({
      prefs.edit().putInt(KEY_RAPID_COUNT, 0).apply()
    }, SURVIVE_MS)
  }
}
