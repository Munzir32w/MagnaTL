package com.mangatranslator.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File

@Composable
private fun Thumb(path: String, label: String, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        AsyncImage(File(path), label, Modifier.fillMaxWidth().aspectRatio(0.7f), contentScale = ContentScale.Crop)
        Text(label, maxLines = 3, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ComicsScreen(vm: LibraryViewModel, library: Boolean, open: (Long) -> Unit) {
    val all by vm.comics.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var byTitle by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri)
    }
    val shown = if (!library) all.take(6) else all
        .filter { it.comic.title.contains(query, ignoreCase = true) }
        .let { list -> if (byTitle) list.sortedWith(compareBy(naturalOrder) { it.comic.title }) else list }

    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Button({
            if (vm.importing) vm.cancel()
            else picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }) { Text(if (vm.importing) "Batalkan" else "Import ZIP") }
        if (vm.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.message.isNotEmpty()) Text(vm.message)
        if (library) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Cari") }, singleLine = true)
            TextButton({ byTitle = !byTitle }) { Text(if (byTitle) "Urut: Judul" else "Urut: Terbaru") }
        } else Text("Komik terbaru", style = MaterialTheme.typography.titleMedium)
        if (shown.isEmpty()) Text("Belum ada komik.")
        LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.comic.id }) { item ->
                val c = item.comic
                Thumb(c.cover, "${c.title}\n${item.pageCount} hal, ${c.status}") { open(c.id) }
            }
        }
    }
}

@Composable
fun DetailScreen(vm: LibraryViewModel, id: Long, close: () -> Unit) {
    BackHandler(onBack = close)
    val all by vm.comics.collectAsState()
    val comic = all.firstOrNull { it.comic.id == id }?.comic ?: return
    val pages by remember(id) { vm.dao.pages(id) }.collectAsState(emptyList())
    var selected by remember { mutableStateOf<Page?>(null) }
    var newTitle by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(comic.title, style = MaterialTheme.typography.titleLarge)
        Text("${pages.size} halaman, ${comic.sourceLang} ke ${comic.targetLang}, progres ${comic.progress}%")
        Row {
            TextButton(close) { Text("Kembali") }
            TextButton({ newTitle = comic.title }) { Text("Ubah judul") }
            TextButton({ confirmDelete = true }) { Text("Hapus") }
        }
        LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages, key = { it.id }) { page -> Thumb(page.path, "Hal ${page.position + 1}") { selected = page } }
        }
    }

    selected?.let { page ->
        AlertDialog({ selected = null },
            title = { Text("Halaman ${page.position + 1}") },
            confirmButton = { TextButton({ vm.update(comic.copy(cover = page.path)); selected = null }) { Text("Jadikan cover") } },
            dismissButton = { TextButton({ vm.delete(comic, page, pages); selected = null }) { Text("Hapus halaman") } })
    }
    newTitle?.let { value ->
        AlertDialog({ newTitle = null },
            title = { Text("Ubah judul") },
            text = { OutlinedTextField(value, { newTitle = it }, singleLine = true) },
            confirmButton = {
                TextButton({ vm.update(comic.copy(title = value.trim())); newTitle = null }, enabled = value.isNotBlank()) { Text("Simpan") }
            })
    }
    if (confirmDelete) AlertDialog({ confirmDelete = false },
        title = { Text("Hapus komik ini?") },
        confirmButton = { TextButton({ vm.delete(comic); close() }) { Text("Hapus") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Batal") } })
}
