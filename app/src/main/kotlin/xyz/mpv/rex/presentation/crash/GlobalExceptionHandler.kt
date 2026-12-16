package xyz.mpv.rex.presentation.crash

import android.content.Context
import android.content.Intent
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

class GlobalExceptionHandler(
  private val context: Context,
  private val activity: Class<*>,
  private val previousHandler: Thread.UncaughtExceptionHandler? =
    Thread.getDefaultUncaughtExceptionHandler(),
) : Thread.UncaughtExceptionHandler {
  private val handling = AtomicBoolean(false)

  override fun uncaughtException(
    t: Thread,
    e: Throwable,
  ) {
    // A crash inside the crash path (or a second thread crashing while the
    // first is being handled) must not loop: hand off to the previous
    // default handler, or exit if there is none.
    if (!handling.compareAndSet(false, true)) {
      delegateToPrevious(t, e)
      return
    }
    runCatching {
      val intent = Intent(context, activity)
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
      // Cap the extra: an unbounded stack trace can exceed the Binder
      // transaction limit and make startActivity itself throw, losing the
      // crash screen entirely. The head of the trace is what matters.
      intent.putExtra("exception", e.stackTraceToString().take(MAX_STACKTRACE_CHARS))
      context.startActivity(intent)
    }.onFailure { failure ->
      Log.e(TAG, "Failed to launch crash activity", failure)
      delegateToPrevious(t, e)
      return
    }
    exitProcess(0)
  }

  private fun delegateToPrevious(
    t: Thread,
    e: Throwable,
  ) {
    val previous = previousHandler
    if (previous != null && previous !== this) {
      previous.uncaughtException(t, e)
    } else {
      exitProcess(1)
    }
  }

  private companion object {
    const val TAG = "GlobalExceptionHandler"
    const val MAX_STACKTRACE_CHARS = 32_000
  }
}
