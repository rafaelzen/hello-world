package com.rafaelzen.explorer.ui

import android.os.Environment
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rafaelzen.explorer.R
import com.rafaelzen.explorer.data.FileEntry
import com.rafaelzen.explorer.data.FileKind
import com.rafaelzen.explorer.data.Volume
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(vm: BrowserViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbar = remember { SnackbarHostState() }
    val noAppMessage = stringResource(R.string.no_app_to_open)

    val listing = vm.listing
    val parent = listing?.let { vm.parentOf(it.dir) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    // Voltar: fecha o menu; senão sobe uma pasta; na raiz, sai do app.
    BackHandler(enabled = drawerState.isOpen || parent != null) {
        if (drawerState.isOpen) scope.launch { drawerState.close() }
        else parent?.let(vm::open)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ShortcutsDrawer(
                volumes = vm.volumes,
                currentDir = listing?.dir,
                onOpen = { dir ->
                    vm.open(dir)
                    scope.launch { drawerState.close() }
                },
            )
        },
    ) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = listing?.let { vm.crumbs(it.dir).last().first }
                                    ?: stringResource(R.string.app_name),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Filled.Menu, stringResource(R.string.shortcuts))
                            }
                        },
                    )
                    if (listing != null) {
                        Breadcrumb(crumbs = vm.crumbs(listing.dir), onOpen = vm::open)
                        HorizontalDivider()
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            when {
                listing == null -> CenteredBox(padding) { CircularProgressIndicator() }
                listing.entries == null -> CenteredMessage(padding, stringResource(R.string.folder_unreadable))
                listing.entries.isEmpty() -> CenteredMessage(padding, stringResource(R.string.folder_empty))
                else -> {
                    val listState = remember(listing.dir) {
                        val (index, offset) = vm.scrollFor(listing.dir)
                        LazyListState(index, offset)
                    }
                    DisposableEffect(listing.dir) {
                        onDispose {
                            vm.saveScroll(
                                listing.dir,
                                listState.firstVisibleItemIndex,
                                listState.firstVisibleItemScrollOffset,
                            )
                        }
                    }
                    FileList(
                        entries = listing.entries,
                        state = listState,
                        contentPadding = padding,
                        onClick = { entry ->
                            if (entry.isDirectory) vm.open(entry.file)
                            else if (!openFile(context, entry)) {
                                scope.launch { snackbar.showSnackbar(noAppMessage) }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Breadcrumb(crumbs: List<Pair<String, File>>, onOpen: (File) -> Unit) {
    val state = rememberLazyListState()
    // Mantém a pasta atual (último item) visível.
    LaunchedEffect(crumbs) { state.scrollToItem(crumbs.lastIndex) }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(crumbs) { index, (label, dir) ->
            val isCurrent = index == crumbs.lastIndex
            if (index > 0) {
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { if (!isCurrent) onOpen(dir) }) {
                Text(
                    text = label,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = if (isCurrent) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun FileList(
    entries: List<FileEntry>,
    state: LazyListState,
    contentPadding: PaddingValues,
    onClick: (FileEntry) -> Unit,
) {
    val context = LocalContext.current
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LazyColumn(state = state, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        items(entries, key = { it.name }) { entry ->
            val date = dateFormat.format(Date(entry.lastModified))
            ListItem(
                modifier = Modifier.clickable { onClick(entry) },
                leadingContent = {
                    Icon(
                        imageVector = iconFor(entry.kind),
                        contentDescription = null,
                        tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                headlineContent = {
                    Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                },
                supportingContent = {
                    Text(
                        if (entry.isDirectory) date
                        else "${Formatter.formatShortFileSize(context, entry.size)} · $date"
                    )
                },
            )
        }
    }
}

@Composable
private fun ShortcutsDrawer(volumes: List<Volume>, currentDir: File?, onOpen: (File) -> Unit) {
    val primary = volumes.first().root
    val folders = remember(primary) {
        listOf(
            Triple(Environment.DIRECTORY_DOWNLOADS, R.string.shortcut_downloads, Icons.Filled.Download),
            Triple(Environment.DIRECTORY_DCIM, R.string.shortcut_camera, Icons.Filled.PhotoCamera),
            Triple(Environment.DIRECTORY_PICTURES, R.string.shortcut_pictures, Icons.Filled.Image),
            Triple(Environment.DIRECTORY_DOCUMENTS, R.string.shortcut_documents, Icons.Filled.Description),
            Triple(Environment.DIRECTORY_MUSIC, R.string.shortcut_music, Icons.Filled.MusicNote),
            Triple(Environment.DIRECTORY_MOVIES, R.string.shortcut_movies, Icons.Filled.Movie),
        ).map { (name, label, icon) -> Triple(File(primary, name), label, icon) }
            .filter { it.first.isDirectory }
    }
    ModalDrawerSheet {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 20.dp),
            )
            volumes.forEach { volume ->
                DrawerItem(
                    label = volume.label,
                    icon = if (volume.isPrimary) Icons.Filled.Smartphone else Icons.Filled.SdCard,
                    selected = currentDir == volume.root,
                    onClick = { onOpen(volume.root) },
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 28.dp))
            folders.forEach { (dir, label, icon) ->
                DrawerItem(
                    label = stringResource(label),
                    icon = icon,
                    selected = currentDir == dir,
                    onClick = { onOpen(dir) },
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DrawerItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, contentDescription = null) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

@Composable
private fun CenteredBox(padding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun CenteredMessage(padding: PaddingValues, message: String) {
    CenteredBox(padding) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun iconFor(kind: FileKind): ImageVector = when (kind) {
    FileKind.FOLDER -> Icons.Filled.Folder
    FileKind.IMAGE -> Icons.Filled.Image
    FileKind.VIDEO -> Icons.Filled.Movie
    FileKind.AUDIO -> Icons.Filled.AudioFile
    FileKind.TEXT -> Icons.Filled.Description
    FileKind.PDF -> Icons.Filled.PictureAsPdf
    FileKind.ARCHIVE -> Icons.Filled.Archive
    FileKind.APK -> Icons.Filled.Android
    FileKind.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}
