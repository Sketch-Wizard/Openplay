@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package org.openplay.player

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Locales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        AppState.theme = Prefs.int(this, "theme", 0)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { AppTheme { Surface(Modifier.fillMaxSize()) { Root() } } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (AppState.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFFFFA040), onPrimary = Color(0xFF3B1A00),
        primaryContainer = Color(0xFF5C2E00), onPrimaryContainer = Color(0xFFFFDDBB),
        secondary = Color(0xFFFFB74D), secondaryContainer = Color(0xFF5C2E00), onSecondaryContainer = Color(0xFFFFDDBB),
        background = Color(0xFF14100D), onBackground = Color(0xFFF3E8DC),
        surface = Color(0xFF14100D), onSurface = Color(0xFFF3E8DC),
        surfaceVariant = Color(0xFF2A221B), onSurfaceVariant = Color(0xFFD9C8B6),
        surfaceContainer = Color(0xFF211A15)
    ) else lightColorScheme(
        primary = Color(0xFFE8590C), onPrimary = Color.White,
        primaryContainer = Color(0xFFFFE0C2), onPrimaryContainer = Color(0xFF4A1C00),
        secondary = Color(0xFFFF8A00), secondaryContainer = Color(0xFFFFE0C2), onSecondaryContainer = Color(0xFF4A1C00),
        background = Color(0xFFFFFAF5), onBackground = Color(0xFF2A1E14),
        surface = Color(0xFFFFFAF5), onSurface = Color(0xFF2A1E14),
        surfaceVariant = Color(0xFFFFEEDD), onSurfaceVariant = Color(0xFF55443A),
        surfaceContainer = Color(0xFFFFF1E4)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun Root() {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    val scope = rememberCoroutineScope()
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
    else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var allVideos by remember { mutableStateOf<List<Video>>(emptyList()) }
    var hidden by remember { mutableStateOf(Hidden.get(ctx)) }
    val videos = remember(allVideos, hidden) { allVideos.filter { it.folderKey !in hidden } }
    var progress by remember { mutableStateOf(Progress.load(ctx)) }
    var refreshing by remember { mutableStateOf(false) }
    val prefs = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var sortKey by remember { mutableStateOf(SortKey.values().getOrElse(prefs.getInt("sort", 1)) { SortKey.DATE }) }
    var asc by remember { mutableStateOf(prefs.getBoolean("asc", false)) }
    var grid by remember { mutableStateOf(prefs.getBoolean("grid", false)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var openFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var selectMode by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var reload by remember { mutableIntStateOf(0) }
    var vaultKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var recents by remember { mutableStateOf(Recents.list(ctx)) }
    var askAllFiles by remember { mutableStateOf<List<Video>?>(null) }
    var pendingLock by remember { mutableStateOf<List<Video>?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { recents = Recents.list(ctx); progress = Progress.load(ctx); hidden = Hidden.get(ctx); reload++; resumeTick++ } }
        activity.lifecycle.addObserver(o)
        onDispose { activity.lifecycle.removeObserver(o) }
    }

    val sender = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val p = pending; pending = null
        if (r.resultCode == Activity.RESULT_OK) p?.then?.invoke() else p?.denied?.invoke()
        reload++; vaultKey++
    }

    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(perm) }
    LaunchedEffect(granted, reload) {
        if (granted) allVideos = withContext(Dispatchers.IO) { queryVideos(ctx) }
        refreshing = false
    }
    LaunchedEffect(showSettings) { hidden = Hidden.get(ctx) }
    // new files show up by themselves: watch the system video list
    DisposableEffect(granted) {
        val h = Handler(Looper.getMainLooper())
        val run = Runnable { reload++ }
        val obs = object : ContentObserver(h) {
            override fun onChange(selfChange: Boolean) { h.removeCallbacks(run); h.postDelayed(run, 1000) }
        }
        if (granted) ctx.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, obs)
        onDispose { ctx.contentResolver.unregisterContentObserver(obs); h.removeCallbacks(run) }
    }
    LaunchedEffect(tab) { selectMode = false; selected.clear(); if (tab >= 2) { searchOpen = false; query = "" } }
    BackHandler(searchOpen && !showSettings) { searchOpen = false; query = "" }
    BackHandler(selectMode && !showSettings) { selectMode = false; selected.clear() }

    val q = query.trim()
    val sorted = remember(videos, sortKey, asc) { videos.sortVideos(sortKey, asc) }
    val shown = remember(sorted, q) { if (q.isEmpty()) sorted else sorted.filter { it.title.contains(q, ignoreCase = true) } }
    val folderCount = remember(sorted, q) {
        sorted.groupBy { it.folderKey }.values.count { q.isEmpty() || it.first().folder.contains(q, ignoreCase = true) }
    }
    val folderHits = remember(sorted, q) {
        if (q.isEmpty()) emptyList()
        else sorted.groupBy { it.folderKey }.entries.filter { it.value.first().folder.contains(q, ignoreCase = true) }
    }
    val recentAdded = remember(videos) {
        val cut = System.currentTimeMillis() / 1000 - 7 * 86400
        videos.filter { it.dateAdded >= cut }.sortedByDescending { it.dateAdded }
    }
    val recentsShown = remember(recents, videos) { recents.filter { r -> videos.any { it.uri == r.uri } } }

    fun toast(id: Int) = Toast.makeText(ctx, ctx.getString(id), Toast.LENGTH_LONG).show()

    fun requestWrite(uris: List<Uri>, then: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 30) {
            pending = Pending(then, null)
            sender.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(ctx.contentResolver, uris).intentSender).build())
        } else then()
    }

    fun requestDelete(uris: List<Uri>, denied: (() -> Unit)? = null) {
        if (Build.VERSION.SDK_INT >= 30) {
            pending = Pending(null, denied)
            sender.launch(IntentSenderRequest.Builder(MediaStore.createDeleteRequest(ctx.contentResolver, uris).intentSender).build())
        } else {
            try { uris.forEach { ctx.contentResolver.delete(it, null, null) } }
            catch (e: Exception) { denied?.invoke(); toast(R.string.t_delete_unsupported) }
            reload++
        }
    }

    fun doLock(list: List<Video>) {
        if (list.isEmpty()) return
        if (!Vault.hasPin(ctx)) { toast(R.string.t_create_pin); tab = 3; return }
        if (AllFiles.supported() && !AllFiles.granted(ctx) && !Prefs.bool(ctx, "af_skip", false)) { askAllFiles = list; return }
        scope.launch {
            val added = mutableListOf<Pair<Video, VaultItem>>()
            list.forEachIndexed { i, v ->
                busy = ctx.getString(R.string.busy_private) + " " + (i + 1) + "/" + list.size
                val item = withContext(Dispatchers.IO) { Vault.add(ctx, v) }
                if (item != null) added += v to item
            }
            if (added.isEmpty()) { busy = null; toast(R.string.t_copy_videos_failed); return@launch }
            if (AllFiles.granted(ctx)) {
                // silent: remove the originals directly, no Android confirmation popup
                val failed = withContext(Dispatchers.IO) {
                    added.filter { (v, item) -> !AllFiles.delete(ctx, v).also { ok -> if (!ok) Vault.remove(ctx, item) } }
                }
                busy = null
                if (failed.isNotEmpty()) toast(R.string.t_orig_failed)
                reload++; vaultKey++
            } else {
                busy = null
                requestDelete(added.map { it.first.uri }) { added.forEach { Vault.remove(ctx, it.second) } }
            }
        }
    }

    fun deleteVideos(list: List<Video>) {
        if (AllFiles.granted(ctx) && list.all { it.path.isNotBlank() }) {
            scope.launch { withContext(Dispatchers.IO) { list.forEach { AllFiles.delete(ctx, it) } }; reload++ }
        } else requestDelete(list.map { it.uri })
    }

    LaunchedEffect(resumeTick) {
        val l = pendingLock
        if (l != null && AllFiles.granted(ctx)) { pendingLock = null; doLock(l) }
    }

    fun doRename(t: MenuTarget, name: String) {
        if (t.isFolder) {
            val rel = t.videos.first().relPath
            val parent = rel.trimEnd('/').substringBeforeLast('/', "")
            val dest = if (parent.isEmpty()) "" else "$parent/" + name.trim('/', ' ') + "/"
            if (dest.isEmpty() || !(dest.startsWith("Movies/") || dest.startsWith("DCIM/"))) {
                toast(R.string.t_cant_rename_folder); return
            }
            requestWrite(t.videos.map { it.uri }) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { t.videos.all { MediaOps.move(ctx, it, dest) } }
                    toast(if (ok) R.string.t_folder_renamed else R.string.t_rename_failed); reload++
                }
            }
        } else {
            val v = t.videos.first()
            val ext = if (v.title.contains('.')) "." + v.title.substringAfterLast('.') else ""
            val full = if (name.endsWith(ext, true)) name else name + ext
            requestWrite(listOf(v.uri)) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { MediaOps.rename(ctx, v, full) }
                    toast(if (ok) R.string.t_renamed else R.string.t_rename_failed); reload++
                }
            }
        }
    }

    fun detailRows(t: MenuTarget): List<Pair<String, String>> {
        val g = { id: Int -> ctx.getString(id) }
        if (t.multi) {
            val rows = mutableListOf(g(R.string.sort_name) to t.title)
            if (t.isFolder) rows += g(R.string.nav_folders) to "${t.videos.map { it.folderKey }.distinct().size}"
            rows += g(R.string.d_videos) to "${t.videos.size}"
            rows += g(R.string.d_total_size) to fmtSize(t.videos.sumOf { it.size })
            rows += g(R.string.sort_duration) to fmtTime(t.videos.sumOf { it.durationMs })
            return rows
        }
        if (t.isFolder) return listOf(
            g(R.string.sort_name) to t.title, g(R.string.d_location) to t.videos.first().relPath.ifEmpty { t.title },
            g(R.string.d_videos) to "${t.videos.size}", g(R.string.d_total_size) to fmtSize(t.videos.sumOf { it.size })
        )
        val v = t.videos.first()
        return listOfNotNull(
            g(R.string.sort_name) to v.title, g(R.string.d_location) to v.relPath.ifEmpty { v.folder },
            g(R.string.sort_size) to fmtSize(v.size), g(R.string.sort_duration) to fmtTime(v.durationMs),
            if (v.width > 0) g(R.string.d_resolution) to "${v.width} × ${v.height}" else null,
            g(R.string.d_type) to v.mime,
            g(R.string.sort_date) to java.text.DateFormat.getDateTimeInstance().format(java.util.Date(v.dateAdded * 1000))
        )
    }

    fun playRecent(r: Recent) {
        val key = if (r.source.startsWith("folder:")) r.source.removePrefix("folder:") else null
        val list = if (key != null) sorted.filter { it.folderKey == key } else sorted
        val idx = list.indexOfFirst { it.uri == r.uri }
        if (idx >= 0) ctx.openPlayer(list.map { PlItem(it.uri, it.title) }, idx, r.source)
        else ctx.openPlayer(listOf(PlItem(r.uri, r.title)), 0, r.source)
    }

    val recentsHeader: @Composable () -> Unit = {
        RecentsRow(recentsShown) { r -> playRecent(r) }
    }

    val folderHitsHeader: @Composable () -> Unit = {
        Column(Modifier.padding(bottom = 8.dp)) {
            Text(stringResource(R.string.nav_folders), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            folderHits.take(5).forEach { e ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { openFolder = e.key; tab = 0; query = ""; searchOpen = false }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.value.first().folder, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.videos_count, e.value.size), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }

    val onVideoLong: (Video) -> Unit = { v -> dlg = Dlg.Menu(MenuTarget(v.title, listOf(v), false)) }
    val onFolderLong: (List<Video>) -> Unit = { l -> dlg = Dlg.Menu(MenuTarget(l.first().folder, l, true)) }

    val selectingFolders = tab == 0 && openFolder == null && q.isEmpty()
    val currentKeys = remember(sorted, shown, tab, openFolder, q) {
        when {
            selectingFolders -> sorted.map { it.folderKey }.distinct()
            tab == 0 && q.isEmpty() -> sorted.filter { it.folderKey == openFolder }.map { it.uri.toString() }
            else -> shown.map { it.uri.toString() }
        }
    }
    val allSelected = currentKeys.isNotEmpty() && selected.containsAll(currentKeys)
    fun exitSelect() { selectMode = false; selected.clear() }
    fun selectedVideos(): List<Video> =
        if (selectingFolders) videos.filter { selected.contains(it.folderKey) }
        else videos.filter { selected.contains(it.uri.toString()) }
    fun selectionTarget(): MenuTarget {
        val vids = selectedVideos()
        val title = if (selectingFolders) ctx.getString(R.string.folders_count, selected.size)
        else ctx.getString(R.string.videos_count, vids.size)
        return MenuTarget(title, vids, selectingFolders, multi = true)
    }
    fun onSelectAction(act: Act) {
        when (act) {
            Act.Details -> dlg = Dlg.Details(selectionTarget())
            Act.Move -> dlg = Dlg.Dest(selectedVideos(), false)
            Act.Copy -> dlg = Dlg.Dest(selectedVideos(), true)
            Act.Private -> { val v = selectedVideos(); exitSelect(); if (v.isNotEmpty()) doLock(v) }
            Act.Delete -> dlg = Dlg.Delete(selectionTarget())
            Act.Share -> selectedVideos().firstOrNull()?.let { MediaOps.share(ctx, it) }
            Act.Hide -> {
                val v = selectedVideos(); exitSelect()
                hidden = hidden + v.map { it.folderKey }; Hidden.set(ctx, hidden); toast(R.string.t_folder_hidden)
            }
            else -> {}
        }
    }
    val sel = SelectionState(selectMode, selected.toSet()) { k -> if (!selected.remove(k)) selected.add(k) }

    if (showSettings) { SettingsScreen { showSettings = false }; return }

    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalProgress provides progress) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (selectMode) SelectionBar(
                    selected.size, allSelected,
                    onClose = { exitSelect() },
                    onAll = { if (allSelected) selected.removeAll(currentKeys) else currentKeys.forEach { if (!selected.contains(it)) selected.add(it) } })
                else Header(onMenu = { showSettings = true })
            },
            bottomBar = {
                if (selectMode) SelectionActions(selectingFolders, selected.size == 1, selected.size > 0) { onSelectAction(it) }
                else FloatingBar(tab, { tab = it }, tab < 2, searchOpen, query, { query = it },
                    onSearchToggle = { searchOpen = !searchOpen; if (!searchOpen) query = "" })
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (tab < 2 && granted) {
                    val count = if (tab == 1 || q.isNotEmpty()) stringResource(R.string.videos_count, shown.size)
                    else stringResource(R.string.folders_count, folderCount)
                    Toolbar(count, sortKey, asc, grid, selectMode, { selectMode = !selectMode; if (!selectMode) selected.clear() },
                        onSort = { sortKey = it; prefs.edit().putInt("sort", it.ordinal).apply() },
                        onOrder = { asc = !asc; prefs.edit().putBoolean("asc", asc).apply() },
                        onGrid = { grid = !grid; prefs.edit().putBoolean("grid", grid).apply() })
                }
                val content: @Composable () -> Unit = {
                    when {
                        tab < 2 && !granted -> Column(Modifier.padding(24.dp)) {
                            Text(stringResource(R.string.grant_text))
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { permLauncher.launch(perm) }) { Text(stringResource(R.string.grant_access)) }
                        }
                        tab < 2 && q.isNotEmpty() -> VideoCollection(shown, grid, onVideoLong,
                            header = if (folderHits.isNotEmpty()) folderHitsHeader else null, sel = sel
                        ) { i -> ctx.openPlayer(shown.map { PlItem(it.uri, it.title) }, i) }
                        tab == 0 -> FoldersScreen(sorted, grid, openFolder, { openFolder = it }, onVideoLong, onFolderLong,
                            header = if (recentsShown.isNotEmpty()) recentsHeader else null, sel = sel, recent = recentAdded)
                        tab == 1 -> VideoCollection(shown, grid, onVideoLong,
                            header = if (recentsShown.isNotEmpty()) recentsHeader else null, sel = sel
                        ) { i -> ctx.openPlayer(shown.map { PlItem(it.uri, it.title) }, i) }
                        tab == 2 -> StreamScreen()
                        else -> PrivateScreen(vaultKey, allVideos, onAdd = { doLock(it) }, onChanged = { reload++ }, setBusy = { busy = it })
                    }
                }
                if (tab < 2 && granted) {
                    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; reload++ }, modifier = Modifier.weight(1f)) { content() }
                } else Box(Modifier.weight(1f)) { content() }
            }
        }
        }

        when (val d = dlg) {
            is Dlg.Menu -> ActionSheet(d.t.title, if (d.t.isFolder) folderMenu else videoMenu, onPick = { a ->
                dlg = when (a) {
                    Act.Rename -> Dlg.Rename(d.t)
                    Act.Select -> {
                        selectMode = true; selected.clear()
                        selected.add(if (d.t.isFolder) d.t.videos.first().folderKey else d.t.videos.first().uri.toString())
                        null
                    }
                    Act.Details -> Dlg.Details(d.t)
                    Act.Delete -> Dlg.Delete(d.t)
                    Act.Move -> Dlg.Dest(d.t.videos, false)
                    Act.Copy -> Dlg.Dest(d.t.videos, true)
                    Act.Share -> { MediaOps.share(ctx, d.t.videos.first()); null }
                    Act.Private -> { doLock(d.t.videos); null }
                    Act.Hide -> {
                        hidden = hidden + d.t.videos.map { it.folderKey }
                        Hidden.set(ctx, hidden); toast(R.string.t_folder_hidden); null
                    }
                    else -> null
                }
            }, onDismiss = { dlg = null })
            is Dlg.Rename -> RenameDialog(
                if (d.t.isFolder) d.t.title else d.t.title.substringBeforeLast('.'),
                onOk = { n -> dlg = null; doRename(d.t, n) }, onDismiss = { dlg = null })
            is Dlg.Details -> DetailsDialog(detailRows(d.t)) { dlg = null }
            is Dlg.Delete -> ConfirmDialog(
                stringResource(
                    when { d.t.multi -> R.string.delete; d.t.isFolder -> R.string.delete_folder_q; else -> R.string.delete_video_q }
                ),
                if (d.t.multi) stringResource(R.string.delete_video_msg, d.t.title)
                else if (d.t.isFolder) stringResource(R.string.delete_folder_msg, d.t.videos.size, d.t.title)
                else stringResource(R.string.delete_video_msg, d.t.title),
                stringResource(R.string.delete),
                onOk = { dlg = null; exitSelect(); deleteVideos(d.t.videos) }, onDismiss = { dlg = null })
            is Dlg.Dest -> {
                val opts = remember(d) { destinations(allVideos, d.videos.first().relPath) }
                DestSheet(stringResource(if (d.copy) R.string.copy_to else R.string.move_to), opts, onPick = { dest ->
                    dlg = null; exitSelect()
                    if (d.copy) scope.launch {
                        busy = ctx.getString(R.string.busy_copying)
                        val ok = withContext(Dispatchers.IO) { d.videos.all { MediaOps.copy(ctx, it, dest) } }
                        busy = null; toast(if (ok) R.string.t_copied else R.string.t_copy_failed); reload++
                    } else requestWrite(d.videos.map { it.uri }) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { d.videos.all { MediaOps.move(ctx, it, dest) } }
                            toast(if (ok) R.string.t_moved else R.string.t_move_failed); reload++
                        }
                    }
                }, onDismiss = { dlg = null })
            }
            null -> {}
        }

        askAllFiles?.let { list ->
            AlertDialog(
                onDismissRequest = { askAllFiles = null },
                title = { Text(stringResource(R.string.allfiles_title)) },
                text = { Text(stringResource(R.string.allfiles_msg)) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingLock = list; askAllFiles = null
                        ctx.startActivity(AllFiles.settingsIntent(ctx))
                    }) { Text(stringResource(R.string.allfiles_open)) }
                },
                dismissButton = {
                    TextButton(onClick = { Prefs.setBool(ctx, "af_skip", true); askAllFiles = null; doLock(list) }) {
                        Text(stringResource(R.string.allfiles_skip))
                    }
                }
            )
        }

        busy?.let { msg ->
            // small banner: the app stays usable while videos are being moved
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 100.dp).clip(RoundedCornerShape(50))
                    .background(Color(0xFF2A221B)).padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(msg, color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

const val RECENT_KEY = "__recent__"

/** Card press: small spring squash, light vibration on long press. */
fun Modifier.bounceClick(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.55f, stiffness = 420f), label = "press")
    val haptic = LocalHapticFeedback.current
    this.graphicsLayer { scaleX = sc; scaleY = sc }.combinedClickable(
        interactionSource = src, indication = null, onClick = onClick,
        onLongClick = onLongClick?.let { l -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); l() } }
    )
}

@Composable
fun Header(onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(34.dp))
        Spacer(Modifier.width(10.dp))
        Text("OpenPlay", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        IconButton(onClick = onMenu) { Icon(Icons.Rounded.Settings, stringResource(R.string.menu)) }
    }
}

/** Floating pill: four tabs (the chosen one opens up to show its name) and a round search button. */
@Composable
fun FloatingBar(
    selected: Int, onSelect: (Int) -> Unit, searchEnabled: Boolean,
    searchOpen: Boolean, query: String, onQuery: (String) -> Unit, onSearchToggle: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val items: List<Pair<Int, ImageVector>> = listOf(
        R.string.nav_folders to Icons.Rounded.Folder, R.string.nav_videos to Icons.Rounded.VideoLibrary,
        R.string.nav_stream to Icons.Rounded.Link, R.string.nav_private to Icons.Rounded.Lock
    )
    Box(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (searchOpen && searchEnabled) {
            Surface(shape = CircleShape, color = cs.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onSearchToggle) { Icon(Icons.Rounded.ArrowBack, null) }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    BasicTextField(
                        value = query, onValueChange = onQuery, singleLine = true,
                        textStyle = TextStyle(color = cs.onSurface, fontSize = 17.sp),
                        cursorBrush = SolidColor(cs.primary),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text(stringResource(R.string.search_hint), color = cs.onSurface.copy(alpha = 0.5f), fontSize = 17.sp)
                                inner()
                            }
                        }
                    )
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, null) }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = cs.surfaceContainerHigh, shadowElevation = 6.dp, modifier = Modifier.weight(1f, fill = false)) {
                    Row(Modifier.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        items.forEachIndexed { i, (label, icon) ->
                            val sel = selected == i
                            val bg by animateColorAsState(if (sel) cs.primaryContainer else Color.Transparent, label = "navbg")
                            Row(
                                Modifier.clip(CircleShape).background(bg)
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) }
                                    .padding(horizontal = if (sel) 14.dp else 10.dp, vertical = 10.dp)
                                    .animateContentSize(spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(icon, null, tint = if (sel) cs.onPrimaryContainer else cs.onSurfaceVariant)
                                if (sel) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(label), maxLines = 1, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer)
                                }
                            }
                        }
                    }
                }
                if (searchEnabled) Surface(
                    shape = CircleShape, color = cs.primary, shadowElevation = 6.dp,
                    modifier = Modifier.size(54.dp).clip(CircleShape).clickable(onClick = onSearchToggle)
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Search, stringResource(R.string.search), tint = cs.onPrimary) }
                }
            }
        }
    }
}

@Composable
fun Toolbar(
    count: String, key: SortKey, asc: Boolean, grid: Boolean, selectActive: Boolean, onSelect: () -> Unit,
    onSort: (SortKey) -> Unit, onOrder: () -> Unit, onGrid: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(count, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        IconButton(onClick = onSelect) {
            Icon(Icons.Rounded.CheckBox, stringResource(R.string.select),
                tint = if (selectActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Sort, stringResource(R.string.sort)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                SortKey.values().forEach { k ->
                    DropdownMenuItem(
                        text = { Text(stringResource(k.label)) },
                        onClick = { onSort(k); menu = false },
                        trailingIcon = { if (k == key) Icon(Icons.Rounded.Check, null) }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(if (asc) R.string.order_asc else R.string.order_desc)) },
                    onClick = { onOrder(); menu = false }
                )
            }
        }
        IconButton(onClick = onGrid) { Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, stringResource(R.string.view_style)) }
    }
}

/** Selection mode state shared by the lists. keys = video uri strings (or folder keys on the Folders tab). */
class SelectionState(val active: Boolean, val keys: Set<String>, val toggle: (String) -> Unit)
val NoSelection = SelectionState(false, emptySet()) {}

@Composable
fun SelectionBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onAll: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(28.dp)).background(cs.primaryContainer).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, null, tint = cs.onPrimaryContainer) }
            Text(stringResource(R.string.n_selected, count), color = cs.onPrimaryContainer, fontWeight = FontWeight.Bold,
                fontSize = 18.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onAll) {
                Icon(if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                    stringResource(if (allSelected) R.string.unselect_all else R.string.select_all), tint = cs.onPrimaryContainer)
            }
        }
    }
}

/** Floating action pill shown at the bottom while selecting. */
@Composable
fun SelectionActions(folders: Boolean, single: Boolean, enabled: Boolean, onAction: (Act) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = if (folders) folderMenu else videoMenu
    val acts = if (folders) listOf(Act.Details, Act.Private, Act.Hide, Act.Delete)
    else listOfNotNull(Act.Details, Act.Move, Act.Copy, Act.Private, Act.Delete, if (single) Act.Share else null)
    val entries = acts.mapNotNull { a -> source.firstOrNull { it.first == a } }
    Surface(
        shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(Modifier.padding(6.dp)) {
            entries.forEach { (act, icon, label) ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(enabled = enabled) { onAction(act) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val c = if (!enabled) cs.onSurface.copy(alpha = 0.35f) else if (act == Act.Delete) cs.error else cs.onSurface
                    Icon(icon, null, tint = c)
                    Text(stringResource(label), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c)
                }
            }
        }
    }
}

@Composable
fun SelectOverlay(modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.CheckCircle, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(34.dp))
    }
}

@Composable
fun Thumb(uri: Uri, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, uri) { value = Thumbs.load(ctx, uri) }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF2E2620)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.PlayArrow, null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(28.dp))
    }
}

@Composable
fun DurationBadge(ms: Long, modifier: Modifier) {
    Text(
        fmtTime(ms), color = Color.White, fontSize = 11.sp,
        modifier = modifier.padding(6.dp).clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 1.dp)
    )
}

/** Thin watched-bar along the bottom of a thumbnail, or a small tick once the video is finished. */
@Composable
fun WatchMark(v: Video, modifier: Modifier = Modifier) {
    val pos = LocalProgress.current[v.uri.toString()] ?: return
    if (v.durationMs <= 0) return
    val frac = (pos.toFloat() / v.durationMs).coerceIn(0f, 1f)
    val primary = MaterialTheme.colorScheme.primary
    if (frac >= 0.95f) {
        Icon(Icons.Rounded.CheckCircle, null, tint = primary,
            modifier = modifier.padding(6.dp).size(18.dp).background(Color.White.copy(alpha = 0.9f), CircleShape))
    } else if (frac > 0.01f) {
        Box(modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp))
            .background(Color.White.copy(alpha = 0.3f))) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(primary))
        }
    }
}

/** NEW tag for videos added in the last 3 days that were not played yet. */
@Composable
fun NewBadge(v: Video, modifier: Modifier = Modifier) {
    val seen = LocalProgress.current.containsKey(v.uri.toString())
    val now = remember { System.currentTimeMillis() / 1000 }
    if (seen || now - v.dateAdded > 3 * 86400) return
    Text(stringResource(R.string.new_badge), color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.padding(6.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 6.dp, vertical = 1.dp))
}

@Composable
fun MoreButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.padding(5.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = Color.White, modifier = Modifier.size(18.dp)) }
}

@Composable
fun RecentsRow(recents: List<Recent>, onOpen: (Recent) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        Modifier.padding(horizontal = 4.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(primary.copy(alpha = 0.20f), primary.copy(alpha = 0.06f))))
            .padding(bottom = 14.dp)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.History, null, tint = primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.continue_watching), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, color = primary)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(recents, key = { it.uri.toString() }) { r ->
                Column(Modifier.width(170.dp).clip(RoundedCornerShape(16.dp)).bounceClick({ onOpen(r) })) {
                    Box {
                        Thumb(r.uri, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        val frac = if (r.durMs > 0) (r.posMs.toFloat() / r.durMs).coerceIn(0f, 1f) else 0f
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.3f)))
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(frac).height(3.dp).background(primary))
                    }
                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                }
            }
        }
    }
}

@Composable
fun VideoCollection(
    videos: List<Video>, grid: Boolean, onLong: (Video) -> Unit,
    header: (@Composable () -> Unit)? = null, sel: SelectionState = NoSelection, onOpen: (Int) -> Unit
) {
    if (videos.isEmpty()) {
        Column { header?.invoke(); Text(stringResource(R.string.no_videos), Modifier.padding(24.dp)) }
        return
    }
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    if (grid) {
        LazyVerticalGrid(
            GridCells.Adaptive(160.dp), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
            itemsIndexed(videos, key = { _, v -> v.uri.toString() }) { i, v ->
                val key = v.uri.toString()
                val isSel = sel.keys.contains(key)
                Column(
                    Modifier.animateItem().clip(RoundedCornerShape(20.dp)).background(if (isSel) tint else Color.Transparent)
                        .bounceClick({ if (sel.active) sel.toggle(key) else onOpen(i) }, { if (sel.active) sel.toggle(key) else onLong(v) })
                        .padding(4.dp)
                ) {
                    Box {
                        Thumb(v.uri, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        DurationBadge(v.durationMs, Modifier.align(Alignment.BottomEnd))
                        WatchMark(v, Modifier.align(Alignment.BottomStart))
                        NewBadge(v, Modifier.align(Alignment.TopStart))
                        if (isSel) SelectOverlay(Modifier.matchParentSize())
                        else if (!sel.active) MoreButton({ onLong(v) }, Modifier.align(Alignment.TopEnd))
                    }
                    Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                    Text(fmtSize(v.size), fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
        }
    } else {
        LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            if (header != null) item { header() }
            itemsIndexed(videos, key = { _, v -> v.uri.toString() }) { i, v ->
                val key = v.uri.toString()
                val isSel = sel.keys.contains(key)
                Row(
                    Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (isSel) tint else Color.Transparent)
                        .bounceClick({ if (sel.active) sel.toggle(key) else onOpen(i) }, { if (sel.active) sel.toggle(key) else onLong(v) })
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Thumb(v.uri, Modifier.width(128.dp).aspectRatio(16f / 9f))
                        DurationBadge(v.durationMs, Modifier.align(Alignment.BottomEnd))
                        WatchMark(v, Modifier.align(Alignment.BottomStart))
                        NewBadge(v, Modifier.align(Alignment.TopStart))
                        if (isSel) SelectOverlay(Modifier.matchParentSize())
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(2.dp))
                        Text("${v.folder} · ${fmtSize(v.size)}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    if (!sel.active) IconButton(onClick = { onLong(v) }) {
                        Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}

@Composable
fun FoldersScreen(
    videos: List<Video>, grid: Boolean, open: String?, onOpen: (String?) -> Unit,
    onVideoLong: (Video) -> Unit, onFolderLong: (List<Video>) -> Unit,
    header: (@Composable () -> Unit)? = null, sel: SelectionState = NoSelection, folderSelectable: Boolean = true,
    recent: List<Video> = emptyList()
) {
    val ctx = LocalContext.current
    BackHandler(open != null && !sel.active) { onOpen(null) }
    val groups = remember(videos) { videos.groupBy { it.folderKey }.toSortedMap(String.CASE_INSENSITIVE_ORDER) }
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    val current = open
    if (current != null) {
        val isRecent = current == RECENT_KEY
        val list = if (isRecent) recent else groups[current].orEmpty()
        Column {
            Row(Modifier.fillMaxWidth().clickable { onOpen(null) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ArrowBack, null)
                Spacer(Modifier.width(8.dp))
                Text(if (isRecent) stringResource(R.string.recently_added) else (list.firstOrNull()?.folder ?: current), fontWeight = FontWeight.Bold)
            }
            VideoCollection(list, grid, onVideoLong, sel = sel) { i ->
                ctx.openPlayer(list.map { PlItem(it.uri, it.title) }, i, if (isRecent) "all" else "folder:$current")
            }
        }
        return
    }
    val folders: List<Map.Entry<String, List<Video>>> =
        (if (recent.isNotEmpty()) listOf<Map.Entry<String, List<Video>>>(java.util.AbstractMap.SimpleEntry(RECENT_KEY, recent)) else emptyList()) +
            groups.entries.toList()
    if (folders.isEmpty()) {
        Column { header?.invoke(); Text(stringResource(R.string.no_folders), Modifier.padding(24.dp)) }
        return
    }
    val primary = MaterialTheme.colorScheme.primary
    if (grid) {
        LazyVerticalGrid(
            GridCells.Adaptive(160.dp), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
            items(folders, key = { it.key }) { e ->
                val isRecent = e.key == RECENT_KEY
                val canSel = folderSelectable && !isRecent
                val isSel = sel.keys.contains(e.key)
                Column(
                    Modifier.animateItem().clip(RoundedCornerShape(20.dp))
                        .background(if (isSel) tint else if (isRecent) primary.copy(alpha = 0.12f) else Color.Transparent)
                        .bounceClick(
                            { if (sel.active && canSel) sel.toggle(e.key) else onOpen(e.key) },
                            { if (isRecent) {} else if (!sel.active) onFolderLong(e.value) else if (canSel) sel.toggle(e.key) })
                        .padding(4.dp)
                ) {
                    Box {
                        Thumb(e.value.first().uri, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        if (isRecent) Icon(Icons.Rounded.Schedule, null, tint = Color.Black,
                            modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp).background(primary, CircleShape).padding(4.dp))
                        if (isSel) SelectOverlay(Modifier.matchParentSize())
                        else if (!sel.active && !isRecent) MoreButton({ onFolderLong(e.value) }, Modifier.align(Alignment.TopEnd))
                    }
                    Text(if (isRecent) stringResource(R.string.recently_added) else e.value.first().folder, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium, color = if (isRecent) primary else Color.Unspecified, modifier = Modifier.padding(top = 6.dp, start = 2.dp))
                    Text(stringResource(R.string.videos_count, e.value.size), fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
        }
    } else {
        LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            if (header != null) item { header() }
            items(folders, key = { it.key }) { e ->
                val isRecent = e.key == RECENT_KEY
                val canSel = folderSelectable && !isRecent
                val isSel = sel.keys.contains(e.key)
                Row(
                    Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(if (isSel) tint else if (isRecent) primary.copy(alpha = 0.12f) else Color.Transparent)
                        .bounceClick(
                            { if (sel.active && canSel) sel.toggle(e.key) else onOpen(e.key) },
                            { if (isRecent) {} else if (!sel.active) onFolderLong(e.value) else if (canSel) sel.toggle(e.key) })
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Thumb(e.value.first().uri, Modifier.width(110.dp).aspectRatio(16f / 9f))
                        if (isRecent) Icon(Icons.Rounded.Schedule, null, tint = Color.Black,
                            modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(22.dp).background(primary, CircleShape).padding(4.dp))
                        if (isSel) SelectOverlay(Modifier.matchParentSize())
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (isRecent) stringResource(R.string.recently_added) else e.value.first().folder, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (isRecent) primary else Color.Unspecified)
                        Text(stringResource(R.string.videos_count, e.value.size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    if (!sel.active && !isRecent) IconButton(onClick = { onFolderLong(e.value) }) {
                        Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}


@Composable
fun StreamScreen() {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf("") }
    Column(Modifier.padding(24.dp)) {
        Text(stringResource(R.string.stream_hint))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Button(onClick = { if (url.startsWith("http")) ctx.play(Uri.parse(url.trim())) }) { Text(stringResource(R.string.play)) }
    }
}
