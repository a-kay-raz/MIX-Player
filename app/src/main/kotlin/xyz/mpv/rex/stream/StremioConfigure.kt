package xyz.mpv.rex.stream

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.mpv.rex.ui.browser.states.EmptyState

/**
 * In-app configuration page for a configurable addon (the gear in the addon
 * list). Loads {base}/configure in a WebView so the user never leaves the
 * app. Configuration pages finish by offering an install link
 * (stremio://.../manifest.json) or a manifest URL to copy: install links
 * tapped inside the page are intercepted and offered as "apply", and a
 * paste field covers pages that only show the URL as text. Applying fetches
 * the configured manifest and replaces this addon entry with it.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun StreamConfigure(addon: StremioAddon, onDone: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val configureUrl = remember(addon.baseUrl) { StremioClient.configureUrl(addon.baseUrl) }

  var loading by remember { mutableStateOf(true) }
  var loadError by remember { mutableStateOf<String?>(null) }
  var canGoBack by remember { mutableStateOf(false) }
  var webView by remember { mutableStateOf<WebView?>(null) }
  // Configured manifest base URL waiting for the user's confirmation.
  var pendingBaseUrl by remember { mutableStateOf<String?>(null) }
  var applying by remember { mutableStateOf(false) }
  var showPasteDialog by remember { mutableStateOf(false) }
  var pasteInput by remember { mutableStateOf("") }
  var pasteError by remember { mutableStateOf<String?>(null) }

  fun applyConfigured(baseUrl: String) {
    if (applying) return
    applying = true
    scope.launch {
      try {
        val (manifest, manifestJson) = StremioClient.fetchManifest(baseUrl)
        // Removed while configuring: replace() does not resurrect it.
        val applied = StremioStore.replace(
          context,
          addon.baseUrl,
          StremioAddon(baseUrl = baseUrl, manifest = manifest, manifestJson = manifestJson),
        )
        Toast.makeText(
          context,
          if (applied) {
            "${manifest.name} configured"
          } else {
            "${addon.manifest.name} was removed, configuration not applied"
          },
          Toast.LENGTH_SHORT,
        ).show()
        onDone()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Toast.makeText(
          context,
          "Could not apply configuration: ${e.message ?: "unknown error"}",
          Toast.LENGTH_LONG,
        ).show()
      } finally {
        applying = false
        pendingBaseUrl = null
      }
    }
  }

  BackHandler(enabled = canGoBack) { webView?.goBack() }

  Column(modifier = Modifier.fillMaxSize()) {
    Box(modifier = Modifier.weight(1f)) {
      if (loadError != null) {
        EmptyState(
          icon = Icons.Filled.Movie,
          title = "Configuration page could not load",
          message = loadError ?: "Unknown error",
        )
      } else {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { ctx ->
            WebView(ctx).apply {
              layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
              )
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                  view: WebView,
                  request: WebResourceRequest,
                ): Boolean {
                  val link = request.url.toString()
                  // Install/manifest links are the result of configuring:
                  // offer to apply them instead of navigating to raw JSON.
                  val manifestBase = StremioClient.manifestBaseUrlFromLink(link)
                  if (manifestBase != null) {
                    pendingBaseUrl = manifestBase
                    return true
                  }
                  if (link.startsWith("http://", true) ||
                    link.startsWith("https://", true)
                  ) {
                    return false
                  }
                  // Allowlist only: stremio:// install links were
                  // handled above; every other scheme (market://,
                  // intent://, file://, ...) from the page is blocked
                  // instead of being handed to the system.
                  return true
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                  loading = true
                }

                override fun onPageFinished(view: WebView, url: String?) {
                  loading = false
                  canGoBack = view.canGoBack()
                }

                override fun onReceivedError(
                  view: WebView,
                  request: WebResourceRequest,
                  error: WebResourceError,
                ) {
                  if (request.isForMainFrame) {
                    loading = false
                    loadError = "Could not load $configureUrl " +
                      "(${error.description}). Check your connection, retry, " +
                      "or open the page in your browser."
                  }
                }

                override fun onReceivedHttpError(
                  view: WebView,
                  request: WebResourceRequest,
                  errorResponse: WebResourceResponse,
                ) {
                  if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    loading = false
                    loadError = "Could not load $configureUrl " +
                      "(HTTP ${errorResponse.statusCode}). Check your " +
                      "connection, retry, or open the page in your browser."
                  }
                }
              }
              webView = this
              loadUrl(configureUrl)
            }
          },
        )
        if (loading) {
          CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
      Text(
        text = "Configure ${addon.manifest.name}, then tap its install button " +
          "on the page. If the page only shows a manifest URL, copy it and " +
          "paste it here.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (loadError != null) {
          Button(
            onClick = {
              webView?.stopLoading()
              webView?.destroy()
              webView = null
              loadError = null
              loading = true
            },
            modifier = Modifier.weight(1f).height(52.dp),
            shape = MaterialTheme.shapes.large,
          ) {
            Text("Retry")
          }
        }
        OutlinedButton(
          onClick = { openExternal(context, configureUrl) },
          modifier = Modifier.weight(1f).height(52.dp),
          shape = MaterialTheme.shapes.large,
        ) {
          Text("Open in browser")
        }
        Button(
          onClick = {
            pasteInput = ""
            pasteError = null
            showPasteDialog = true
          },
          modifier = Modifier.weight(1f).height(52.dp),
          shape = MaterialTheme.shapes.large,
        ) {
          Text("Paste configured URL")
        }
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      webView?.stopLoading()
      webView?.destroy()
      webView = null
    }
  }

  pendingBaseUrl?.let { baseUrl ->
    AlertDialog(
      onDismissRequest = { if (!applying) pendingBaseUrl = null },
      title = { Text("Apply configuration?") },
      text = {
        Text(
          "Use the configured ${addon.manifest.name} from:\n\n" +
            "${StremioClient.addonUrl(baseUrl, "/manifest.json")}\n\n" +
            "This replaces the current addon entry, keeping its position " +
            "and on/off state.",
        )
      },
      confirmButton = {
        TextButton(onClick = { applyConfigured(baseUrl) }, enabled = !applying) {
          if (applying) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
          }
          Text("Apply")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingBaseUrl = null }, enabled = !applying) {
          Text("Cancel")
        }
      },
    )
  }

  if (showPasteDialog) {
    AlertDialog(
      onDismissRequest = { if (!applying) showPasteDialog = false },
      title = { Text("Paste configured manifest URL") },
      text = {
        Column {
          OutlinedTextField(
            value = pasteInput,
            onValueChange = { pasteInput = it },
            placeholder = { Text("https://example.com/.../manifest.json") },
            label = { Text("Configured manifest URL") },
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
          )
          pasteError?.let { message ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
              text = message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val baseUrl = StremioClient.manifestBaseUrlFromLink(pasteInput)
              ?: StremioClient.normalizeBaseUrl(pasteInput)
            if (baseUrl == null) {
              pasteError = "Enter a valid manifest URL from the configuration page."
            } else {
              showPasteDialog = false
              pendingBaseUrl = baseUrl
            }
          },
          enabled = !applying,
        ) {
          Text("Continue")
        }
      },
      dismissButton = {
        TextButton(onClick = { showPasteDialog = false }, enabled = !applying) {
          Text("Cancel")
        }
      },
    )
  }
}
