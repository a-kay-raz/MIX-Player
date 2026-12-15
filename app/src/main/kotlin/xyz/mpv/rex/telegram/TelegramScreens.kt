package xyz.mpv.rex.telegram

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

// ------------------------------------------------------------------ tab

@Composable
fun TelegramTabContent() {
  val context = LocalContext.current
  val authState by TelegramManager.authState.collectAsState()
  val error by TelegramManager.error.collectAsState()
  val busy by TelegramManager.busy.collectAsState()

  LaunchedEffect(Unit) {
    TelegramManager.ensureStarted(context)
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.Send,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
      Spacer(modifier = Modifier.width(10.dp))
      Text(
        text = "Telegram",
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.weight(1f),
      )
      if (authState == TelegramAuthState.Ready) {
        IconButton(onClick = { TelegramManager.refreshFolders() }) {
          Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
        }
      }
    }

    val currentError = error
    if (currentError != null) {
      Card(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
      ) {
        Row(
          modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = currentError,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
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
      is TelegramAuthState.LoggingOut -> TelegramCenteredProgress("Logout ho raha hai...")
      is TelegramAuthState.Closed -> TelegramClosedContent()
      is TelegramAuthState.WaitPhone -> TelegramPhoneForm(busy)
      is TelegramAuthState.WaitCode -> TelegramCodeForm(state.phoneNumber, busy)
      is TelegramAuthState.WaitPassword -> TelegramPasswordForm(state.hint, busy)
      is TelegramAuthState.Ready -> TelegramFolderList()
      is TelegramAuthState.Unsupported -> TelegramUnsupportedContent(state.message)
    }
  }
}

@Composable
private fun TelegramCenteredProgress(message: String) {
  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      CircularProgressIndicator()
      Spacer(modifier = Modifier.height(14.dp))
      Text(text = message, style = MaterialTheme.typography.bodyMedium)
    }
  }
}

@Composable
private fun TelegramUnsupportedContent(message: String) {
  val context = LocalContext.current
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(text = message, style = MaterialTheme.typography.titleMedium)
    Spacer(modifier = Modifier.height(16.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Setup reset karo")
    }
  }
}

@Composable
private fun TelegramConnectingContent() {
  val context = LocalContext.current
  Column(
    modifier = Modifier.fillMaxSize(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    CircularProgressIndicator()
    Spacer(modifier = Modifier.height(14.dp))
    Text(text = "Telegram se connect ho raha hai...", style = MaterialTheme.typography.bodyMedium)
    Spacer(modifier = Modifier.height(20.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("api_id/api_hash galat hai? Setup reset karo")
    }
  }
}

@Composable
private fun TelegramClosedContent() {
  val context = LocalContext.current
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = "Telegram session band hai.",
      style = MaterialTheme.typography.titleMedium,
    )
    Spacer(modifier = Modifier.height(16.dp))
    Button(onClick = { TelegramManager.ensureStarted(context) }) {
      Text("Dobara connect karo")
    }
    Spacer(modifier = Modifier.height(8.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("Setup reset karo")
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
    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 110.dp),
  ) {
    item {
      Text(
        text = "Pehli baar setup",
        style = MaterialTheme.typography.titleLarge,
      )
      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = "my.telegram.org par login karke \"API development tools\" se apna " +
          "api_id aur api_hash banao, phir yahan daalo. Ye sirf tumhare phone me " +
          "encrypted store hoga, app ke andar hardcode nahi hai.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(20.dp))
      OutlinedTextField(
        value = apiIdText,
        onValueChange = { apiIdText = it.filter { ch -> ch.isDigit() } },
        label = { Text("api_id") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(modifier = Modifier.height(12.dp))
      OutlinedTextField(
        value = apiHashText,
        onValueChange = { apiHashText = it.trim() },
        label = { Text("api_hash") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
      )
      val shownError = localError
      if (shownError != null) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
          text = shownError,
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
        )
      }
      Spacer(modifier = Modifier.height(20.dp))
      Button(
        onClick = {
          val apiId = apiIdText.toIntOrNull()
          if (apiId == null || apiId <= 0 || apiHashText.isBlank()) {
            localError = "Sahi api_id (number) aur api_hash daalo."
          } else {
            localError = null
            TelegramManager.saveCredentials(context, apiId, apiHashText)
          }
        },
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text("Save karke aage badho")
      }
    }
  }
}

@Composable
private fun TelegramPhoneForm(busy: Boolean) {
  val context = LocalContext.current
  var phone by rememberSaveable { mutableStateOf("+91") }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 110.dp),
  ) {
    Text(text = "Telegram login", style = MaterialTheme.typography.titleLarge)
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = "Apna Telegram phone number country code ke saath daalo. OTP Telegram app/SMS par aayega.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(20.dp))
    OutlinedTextField(
      value = phone,
      onValueChange = { phone = it },
      label = { Text("Phone number") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(20.dp))
    Button(
      onClick = { TelegramManager.submitPhoneNumber(phone) },
      enabled = !busy && phone.trim().length >= 8,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(if (busy) "Bhej raha hai..." else "OTP bhejo")
    }
    Spacer(modifier = Modifier.height(8.dp))
    TextButton(onClick = { TelegramManager.resetAll(context) }) {
      Text("api_id/api_hash badlo (setup reset)")
    }
  }
}

@Composable
private fun TelegramCodeForm(phoneNumber: String, busy: Boolean) {
  var code by remember { mutableStateOf("") }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 110.dp),
  ) {
    Text(text = "OTP code", style = MaterialTheme.typography.titleLarge)
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = if (phoneNumber.isNotBlank()) {
        "$phoneNumber par bheja gaya code daalo."
      } else {
        "Telegram par bheja gaya code daalo."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(20.dp))
    OutlinedTextField(
      value = code,
      onValueChange = { code = it.filter { ch -> ch.isDigit() } },
      label = { Text("Code") },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(20.dp))
    Button(
      onClick = { TelegramManager.submitCode(code) },
      enabled = !busy && code.length >= 4,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(if (busy) "Check ho raha hai..." else "Verify karo")
    }
  }
}

@Composable
private fun TelegramPasswordForm(hint: String, busy: Boolean) {
  var password by remember { mutableStateOf("") }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 110.dp),
  ) {
    Text(text = "2FA password", style = MaterialTheme.typography.titleLarge)
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = if (hint.isNotBlank()) {
        "Hint: $hint"
      } else {
        "Apna Telegram two-step verification password daalo."
      },
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(20.dp))
    OutlinedTextField(
      value = password,
      onValueChange = { password = it },
      label = { Text("Password") },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(20.dp))
    Button(
      onClick = { TelegramManager.submitPassword(password) },
      enabled = !busy && password.isNotEmpty(),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(if (busy) "Check ho raha hai..." else "Login karo")
    }
  }
}

@Composable
private fun TelegramFolderList() {
  val context = LocalContext.current
  val backStack = LocalBackStack.current
  val folders by TelegramManager.folders.collectAsState()
  val loading by TelegramManager.foldersLoading.collectAsState()
  val meName by TelegramManager.meName.collectAsState()
  val cacheSize by TelegramManager.cacheSizeBytes.collectAsState()
  val busy by TelegramManager.busy.collectAsState()
  var query by rememberSaveable { mutableStateOf("") }
  var showSettings by rememberSaveable { mutableStateOf(false) }

  val visibleFolders = remember(folders, query) {
    if (query.isBlank()) {
      folders
    } else {
      folders.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp),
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
      Card(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(text = "Telegram settings", style = MaterialTheme.typography.titleMedium)
          Spacer(modifier = Modifier.height(10.dp))
          Text(
            text = "Cache size: ${cacheSize?.let { formatBytes(it) } ?: "—"}",
            style = MaterialTheme.typography.bodyMedium,
          )
          Spacer(modifier = Modifier.height(12.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
              onClick = { TelegramManager.clearCache() },
              enabled = !busy,
            ) {
              Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Cache clear")
            }
            OutlinedButton(onClick = { TelegramManager.refreshCacheSize() }) {
              Text("Size refresh")
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { TelegramManager.logout() }) {
              Icon(
                Icons.AutoMirrored.Filled.Logout,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Logout")
            }
            TextButton(onClick = { TelegramManager.resetAll(context) }) {
              Text("Setup reset")
            }
          }
        }
      }
    }

    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      label = { Text("Channel/group search") },
      singleLine = true,
      leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
    )

    when {
      loading && folders.isEmpty() -> TelegramCenteredProgress("Channels/groups load ho rahe hain...")
      visibleFolders.isEmpty() -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = if (folders.isEmpty()) {
              "Koi channel/group nahi mila."
            } else {
              "Search se kuch nahi mila."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      else -> {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 110.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(visibleFolders, key = { it.chatId }) { folder ->
            Card(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  backStack.add(TelegramFolderScreen(folder.chatId, folder.title))
                },
            ) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                TelegramThumbnail(
                  fileId = folder.photoFileId,
                  minithumbnail = folder.minithumbnail,
                  modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp)),
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = folder.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = when (folder.kind) {
                      TelegramFolderKind.CHANNEL -> "Channel"
                      TelegramFolderKind.GROUP -> "Group"
                      TelegramFolderKind.SAVED -> "Saved Messages"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Icon(
                  imageVector = Icons.Filled.Folder,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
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
    val fileStates by TelegramManager.fileStates.collectAsState()

    var items by remember(chatId) { mutableStateOf<List<TelegramVideoItem>>(emptyList()) }
    var cursor by remember(chatId) { mutableStateOf(TelegramVideoCursor()) }
    var loading by remember(chatId) { mutableStateOf(false) }
    var loadError by remember(chatId) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(chatId) { mutableStateOf("") }
    var sort by rememberSaveable(chatId) { mutableStateOf(TelegramVideoSort.NEWEST) }
    var downloadingIds by remember(chatId) { mutableStateOf<Set<Int>>(emptySet()) }
    var loadJob by remember(chatId) { mutableStateOf<Job?>(null) }

    fun loadPage(reset: Boolean, querySnapshot: String = query) {
      if (loading && !reset) return
      if (reset) loadJob?.cancel()
      loading = true
      loadError = null
      val startCursor = if (reset) TelegramVideoCursor() else cursor
      loadJob = scope.launch {
        try {
          val page = withContext(Dispatchers.IO) {
            TelegramManager.loadVideoPage(chatId, querySnapshot.trim(), startCursor)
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
        } catch (e: Exception) {
          loadError = e.message ?: "Videos load nahi hue"
        } finally {
          loading = false
        }
      }
    }

    LaunchedEffect(chatId, query) {
      if (query.isNotBlank()) delay(450)
      items = emptyList()
      cursor = TelegramVideoCursor()
      loadPage(reset = true)
    }

    val displayed = remember(items, sort) {
      when (sort) {
        TelegramVideoSort.NEWEST -> items.sortedWith(
          compareByDescending<TelegramVideoItem> { it.dateSec }
            .thenByDescending { it.messageId },
        )
        TelegramVideoSort.OLDEST -> items.sortedWith(
          compareBy<TelegramVideoItem> { it.dateSec }.thenBy { it.messageId },
        )
        TelegramVideoSort.NAME -> items.sortedBy { it.title.lowercase() }
        TelegramVideoSort.SIZE -> items.sortedByDescending { it.sizeBytes }
      }
    }

    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
          },
          navigationIcon = {
            IconButton(onClick = { backStack.navigateBack() }) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
          },
          actions = {
            IconButton(onClick = { loadPage(reset = true) }) {
              Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
          },
        )
      },
    ) { padding ->
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(padding),
      ) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          label = { Text("Is folder me video search") },
          singleLine = true,
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = sort == TelegramVideoSort.NEWEST,
            onClick = { sort = TelegramVideoSort.NEWEST },
            label = { Text("Newest") },
          )
          FilterChip(
            selected = sort == TelegramVideoSort.OLDEST,
            onClick = { sort = TelegramVideoSort.OLDEST },
            label = { Text("Oldest") },
          )
          FilterChip(
            selected = sort == TelegramVideoSort.NAME,
            onClick = { sort = TelegramVideoSort.NAME },
            label = { Text("Name") },
          )
          FilterChip(
            selected = sort == TelegramVideoSort.SIZE,
            onClick = { sort = TelegramVideoSort.SIZE },
            label = { Text("Size") },
          )
        }

        val shownError = loadError
        if (shownError != null) {
          Text(
            text = shownError,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }

        when {
          loading && items.isEmpty() -> TelegramCenteredProgress("Videos load ho rahe hain...")
          displayed.isEmpty() -> {
            Column(
              modifier = Modifier.fillMaxSize(),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              Text(
                text = "Is folder me koi video nahi mila.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (!cursor.exhausted) {
                Spacer(modifier = Modifier.height(16.dp))
                if (loading) {
                  CircularProgressIndicator()
                } else {
                  OutlinedButton(onClick = { loadPage(reset = false) }) {
                    Text("Aur videos load karo")
                  }
                }
              }
            }
          }
          else -> {
            LazyColumn(
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              itemsIndexed(displayed, key = { _, item -> item.messageId }) { index, item ->
                val fileState = fileStates[item.fileId]
                val local = fileState?.local
                val isDownloaded = local?.isDownloadingCompleted == true
                val isDownloading = downloadingIds.contains(item.fileId) ||
                  (local?.isDownloadingActive == true && !isDownloaded)
                val progress = if (item.sizeBytes > 0L && local != null) {
                  ((local.downloadedSize * 100L) / item.sizeBytes).toInt().coerceIn(0, 100)
                } else {
                  0
                }
                Card(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                      TelegramPlayback.playItems(context, displayed, index)
                    },
                ) {
                  Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      TelegramThumbnail(
                        fileId = item.thumbnailFileId,
                        minithumbnail = item.minithumbnail,
                        modifier = Modifier
                          .width(104.dp)
                          .height(60.dp)
                          .clip(RoundedCornerShape(8.dp)),
                      )
                      Icon(
                        imageVector = Icons.Filled.PlayArrow,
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
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                      )
                      Spacer(modifier = Modifier.height(4.dp))
                      Text(
                        text = buildVideoMeta(item),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                      if (isDownloading && !isDownloaded) {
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
                      IconButton(
                        onClick = {
                          if (!downloadingIds.contains(item.fileId)) {
                            downloadingIds = downloadingIds + item.fileId
                            scope.launch {
                              try {
                                val location = withContext(Dispatchers.IO) {
                                  TelegramManager.downloadVideoToDownloads(context, item)
                                }
                                Toast.makeText(
                                  context,
                                  "Download ho gaya: $location",
                                  Toast.LENGTH_LONG,
                                ).show()
                              } catch (e: Exception) {
                                Toast.makeText(
                                  context,
                                  "Download fail: ${e.message}",
                                  Toast.LENGTH_LONG,
                                ).show()
                              } finally {
                                downloadingIds = downloadingIds - item.fileId
                              }
                            }
                          }
                        },
                      ) {
                        if (isDownloading) {
                          CircularProgressIndicator(modifier = Modifier.size(22.dp))
                        } else {
                          Icon(Icons.Filled.Download, contentDescription = "Download")
                        }
                      }
                    }
                  }
                }
              }

              if (!cursor.exhausted) {
                item {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                  ) {
                    if (loading) {
                      CircularProgressIndicator()
                    } else {
                      OutlinedButton(onClick = { loadPage(reset = false) }) {
                        Text("Aur videos load karo")
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

// ------------------------------------------------------------------ shared UI helpers

@Composable
private fun TelegramThumbnail(
  fileId: Int?,
  minithumbnail: ByteArray?,
  modifier: Modifier = Modifier,
) {
  val fileStates by TelegramManager.fileStates.collectAsState()
  val fileState = if (fileId != null) fileStates[fileId] else null
  val local = fileState?.local
  val localPath = local?.path
  val prefix = local?.downloadedPrefixSize ?: 0L
  val completed = local?.isDownloadingCompleted == true

  LaunchedEffect(fileId) {
    if (fileId != null) {
      TelegramManager.requestThumbnail(fileId)
    }
  }

  val bitmap by produceState<android.graphics.Bitmap?>(
    initialValue = null,
    fileId, localPath, prefix, completed, minithumbnail,
  ) {
    value = withContext(Dispatchers.IO) {
      var decoded: android.graphics.Bitmap? = null
      if (!localPath.isNullOrBlank() && (completed || prefix > 0L)) {
        decoded = try {
          BitmapFactory.decodeFile(localPath)
        } catch (e: Exception) {
          null
        }
      }
      if (decoded == null && minithumbnail != null && minithumbnail.isNotEmpty()) {
        decoded = try {
          BitmapFactory.decodeByteArray(minithumbnail, 0, minithumbnail.size)
        } catch (e: Exception) {
          null
        }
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

private fun buildVideoMeta(item: TelegramVideoItem): String {
  val parts = ArrayList<String>()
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
