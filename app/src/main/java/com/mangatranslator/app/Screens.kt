package com.mangatranslator.app

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
            if (vm.busy) vm.cancel()
            else picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }) { Text(if (vm.busy) "Batalkan" else "Import ZIP") }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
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
fun DetailScreen(vm: LibraryViewModel, id: Long, read: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val all by vm.comics.collectAsState()
    val comic = all.firstOrNull { it.comic.id == id }?.comic ?: return
    val pages by remember(id) { vm.dao.pages(id) }.collectAsState(emptyList())
    var selected by remember { mutableStateOf<Page?>(null) }
    var newTitle by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    var viewing by remember { mutableStateOf<Long?>(null) }
    pages.firstOrNull { it.id == viewing }?.let { TextScreen(vm, it) { viewing = null }; return }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(comic.title, style = MaterialTheme.typography.titleLarge)
        Text("${pages.size} halaman, ${comic.sourceLang} ke ${comic.targetLang}, progres ${comic.progress}%")
        Row {
            TextButton(close) { Text("Kembali") }
            TextButton({ newTitle = comic.title }) { Text("Ubah judul") }
            TextButton({ confirmDelete = true }) { Text("Hapus") }
        }
        Button(read, Modifier.fillMaxWidth()) { Text("Baca") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.scan(comic, translate = true) }, enabled = !vm.busy) { Text("Terjemahkan") }
            TextButton({ vm.clearTranslations(comic) }, enabled = !vm.busy) { Text("Hapus terjemahan") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val languages = listOf("auto", "ja", "zh", "en", "ko")
            TextButton({ vm.setLanguage(comic, languages[(languages.indexOf(comic.sourceLang) + 1) % languages.size]) },
                enabled = !vm.busy) { Text("Bahasa: ${comic.sourceLang}") }
            Button({ if (vm.busy) vm.cancel() else vm.scan(comic) }) {
                Text(if (vm.busy) "Batalkan" else if (vm.hasModel) "Pindai teks" else "Unduh model (95 MB) dan pindai")
            }
        }
        Text(vm.message)
        LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages, key = { it.id }) { page -> Thumb(page.path, "Hal ${page.position + 1}") { selected = page } }
        }
    }

    selected?.let { page ->
        AlertDialog({ selected = null },
            title = { Text("Halaman ${page.position + 1}") },
            confirmButton = {
                Row {
                    TextButton({ viewing = page.id; selected = null }) { Text("Lihat halaman") }
                    TextButton({ vm.update(comic.copy(cover = page.path)); selected = null }) { Text("Jadikan cover") }
                }
            },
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

@Composable
private fun TextScreen(vm: LibraryViewModel, page: Page, close: () -> Unit) {
    BackHandler(onBack = close)
    val blocks by remember(page.id) { vm.dao.blocks(page.id) }.collectAsState(emptyList())
    val size = remember(page.path) {
        BitmapFactory.Options().apply { inJustDecodeBounds = true; BitmapFactory.decodeFile(page.path, this) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        var original by remember { mutableStateOf(false) }
        val rendered = translatedFile(page)
        val showOriginal = original || !rendered.exists()
        Row {
            TextButton(close) { Text("Kembali") }
            if (rendered.exists()) TextButton({ original = !original }) { Text(if (original) "Lihat terjemahan" else "Lihat asli") }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(size.outWidth.toFloat() / size.outHeight)) {
            AsyncImage(if (showOriginal) File(page.path) else rendered, null, Modifier.fillMaxSize())
            if (showOriginal) Canvas(Modifier.fillMaxSize()) {
                val s = this.size.width / size.outWidth
                blocks.forEach {
                    drawRect(Color.Blue, Offset(it.bx1 * s, it.by1 * s), Size((it.bx2 - it.bx1) * s, (it.by2 - it.by1) * s),
                        style = Stroke(1.dp.toPx()))
                    drawRect(Color.Red, Offset(it.x1 * s, it.y1 * s), Size((it.x2 - it.x1) * s, (it.y2 - it.y1) * s),
                        style = Stroke(2.dp.toPx()))
                }
            }
        }
        if (!page.ocrDone) Text("Halaman belum dipindai", Modifier.padding(16.dp))
        blocks.forEach { Text("${it.position + 1}. ${it.text}", Modifier.padding(16.dp, 4.dp))
            if (it.translation.isNotEmpty()) Text(it.translation, Modifier.padding(16.dp, 0.dp), MaterialTheme.colorScheme.primary)
        }
    }
}
