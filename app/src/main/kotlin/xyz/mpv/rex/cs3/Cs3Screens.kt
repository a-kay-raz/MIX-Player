package xyz.mpv.rex.cs3

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import xyz.mpv.rex.ui.player.PlayerActivity

/**
 * CS3 spike tab (test-cs3 branch only): add repo -> install provider ->
 * home/search -> details/episodes -> links -> MIX player.
 */
private sealed interface Cs3Page {
  data object Home : Cs3Page
  data class Details(val item: Cs3Item, val details: Cs3Details) : Cs3Page
  data class Links(val title: String, val providerClass: String, val data: String) : Cs3Page
}

@Composable
fun Cs3TabContent() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var page by remember { mutableStateOf<Cs3Page>(Cs3Page.Home) }
  var busy by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var repoUrl by remember { mutableStateOf("") }
  var plugins by remember { mutableStateOf<List<Cs3PluginEntry>>(emptyList()) }
  var installed by remember { mutableStateOf(Cs3Runtime.installedNames(context)) }
  var providers by remember { mutableStateOf<List<String>>(emptyList()) }
  var query by remember { mutableStateOf("") }
  var sections by remember { mutableStateOf<List<Pair<String, List<Cs3Item>>>>(emptyList()) }
  var results by remember { mutableStateOf<List<Cs3Item>>(emptyList()) }
  var links by remember { mutableStateOf<List<Cs3Link>>(emptyList()) }

  fun run(label: String, block: suspend () -> Unit) {
    scope.launch {
      busy = label
      error = null
      runCatching { block() }
        .onFailure { error = it.message ?: it.javaClass.simpleName }
      busy = null
    }
  }

  LaunchedEffect(Unit) {
    run("Loading installed providers") {
      Cs3Runtime.loadInstalled(context)
      providers = Cs3Runtime.providerNames()
      if (providers.isNotEmpty()) sections = Cs3Runtime.mainPage()
    }
  }

  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (page !is Cs3Page.Home) {
        IconButton(onClick = { page = Cs3Page.Home }) {
          Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
      }
      Text(
        "CS3 (test)",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )
    }
    busy?.let {
      Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(it, style = MaterialTheme.typography.bodySmall)
      }
    }
    error?.let {
      Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    when (val current = page) {
      is Cs3Page.Home -> LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          Spacer(Modifier.height(4.dp))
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
            onClick = {
              run("Fetching repository") {
                plugins = Cs3Runtime.fetchPlugins(repoUrl)
                Cs3Runtime.saveRepo(context, repoUrl)
              }
            },
          ) { Text("Add repository") }
          Cs3Runtime.savedRepos(context).forEach { saved ->
            Text(
              saved,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.clickable {
                repoUrl = saved
                run("Fetching repository") { plugins = Cs3Runtime.fetchPlugins(saved) }
              }.padding(vertical = 2.dp),
            )
          }
        }
        if (providers.isNotEmpty()) {
          item {
            Text(
              "Loaded: ${providers.joinToString()}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        items(plugins, key = { it.internalName }) { entry ->
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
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
              enabled = busy == null,
              onClick = {
                run("Installing ${entry.name}") {
                  val names = Cs3Runtime.installAndLoad(context, entry)
                  installed = Cs3Runtime.installedNames(context)
                  providers = Cs3Runtime.providerNames()
                  if (names.isEmpty()) error = "Installed, but no provider registered"
                  sections = Cs3Runtime.mainPage()
                }
              },
            ) { Text(if (entry.internalName in installed) "Reinstall" else "Install") }
          }
        }
        item {
          Spacer(Modifier.height(8.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = query,
              onValueChange = { query = it },
              label = { Text("Search providers") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              enabled = busy == null && query.isNotBlank() && providers.isNotEmpty(),
              onClick = { run("Searching") { results = Cs3Runtime.search(query) } },
            ) { Icon(Icons.Filled.Search, contentDescription = "Search") }
          }
        }
        items(results, key = { it.providerClass + it.url }) { item ->
          Cs3ItemRow(item) {
            run("Loading details") { page = Cs3Page.Details(item, Cs3Runtime.details(item)) }
          }
        }
        sections.forEach { (title, items) ->
          item {
            Text(
              title,
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.padding(top = 10.dp),
            )
          }
          items(items, key = { it.providerClass + it.url }) { item ->
            Cs3ItemRow(item) {
              run("Loading details") { page = Cs3Page.Details(item, Cs3Runtime.details(item)) }
            }
          }
        }
        item { Spacer(Modifier.height(96.dp)) }
      }

      is Cs3Page.Details -> LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item {
          Text(current.details.title, style = MaterialTheme.typography.titleLarge)
          current.details.plot?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
          }
          if (current.details.episodes.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Button(
              enabled = busy == null,
              onClick = {
                links = emptyList()
                page = Cs3Page.Links(current.details.title, current.item.providerClass, current.details.dataUrl)
                run("Fetching links") {
                  links = Cs3Runtime.links(current.item.providerClass, current.details.dataUrl)
                }
              },
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null)
              Text("Get links")
            }
          }
        }
        items(current.details.episodes, key = { it.data }) { episode ->
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .clickable(enabled = busy == null) {
                links = emptyList()
                val title = "${current.details.title} ${episode.name}"
                page = Cs3Page.Links(title, current.item.providerClass, episode.data)
                run("Fetching links") {
                  links = Cs3Runtime.links(current.item.providerClass, episode.data)
                }
              }
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              listOfNotNull(
                episode.season?.let { "S$it" },
                episode.episode?.let { "E$it" },
                episode.name,
              ).joinToString(" · "),
              modifier = Modifier.weight(1f),
            )
            Icon(Icons.Filled.PlayArrow, contentDescription = "Links")
          }
        }
        item { Spacer(Modifier.height(96.dp)) }
      }

      is Cs3Page.Links -> LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        item { Text(current.title, style = MaterialTheme.typography.titleLarge) }
        if (busy == null && links.isEmpty()) {
          item { Text("No playable links returned") }
        }
        items(links, key = { it.url }) { link ->
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surfaceContainerHigh)
              .clickable { playCs3Link(context, current.title, link) }
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f)) {
              Text(link.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(
                listOfNotNull(link.quality?.let { "${it}p" }, link.referer).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Icon(
              Icons.Filled.PlayArrow,
              contentDescription = "Play",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
        item { Spacer(Modifier.height(96.dp)) }
      }
    }
  }
}

@Composable
private fun Cs3ItemRow(item: Cs3Item, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
      .clickable(onClick = onClick)
      .padding(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(width = 44.dp, height = 60.dp).clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.primaryContainer),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        item.title.take(1).uppercase(),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
      )
    }
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Text(item.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(
        listOfNotNull(item.providerName, item.type).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

private fun playCs3Link(context: Context, title: String, link: Cs3Link) {
  val uri = Uri.parse(link.url)
  val intent = Intent(Intent.ACTION_VIEW, uri)
  intent.setClass(context, PlayerActivity::class.java)
  intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
  intent.putExtra("internal_launch", true)
  intent.putExtra("launch_source", "cs3")
  intent.putExtra("title", title)
  val headers = buildMap {
    putAll(link.headers)
    link.referer?.let { put("Referer", it) }
  }
  if (headers.isNotEmpty()) {
    intent.putExtra("headers", headers.entries.flatMap { listOf(it.key, it.value) }.toTypedArray())
  }
  intent.setDataAndType(uri, "video/*")
  if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  runCatching { context.startActivity(intent) }
    .onFailure { Toast.makeText(context, "Could not start playback", Toast.LENGTH_LONG).show() }
}
