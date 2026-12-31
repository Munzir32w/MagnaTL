package com.mangatranslator.app

import android.app.Activity
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private val modes = listOf("ltr" to "Kiri ke kanan", "rtl" to "Kanan ke kiri", "vertical" to "Gulir")

@Composable
fun ReaderScreen(vm: LibraryViewModel, id: Long, close: () -> Unit) {
    BackHandler(onBack = close)
    val all by vm.comics.collectAsState()
    val comic = all.firstOrNull { it.comic.id == id }?.comic ?: return
    val pages by remember(id) { vm.dao.pages(id) }.collectAsState(emptyList())
    if (pages.isEmpty()) return
    val view = LocalView.current
    val prefs = remember { view.context.getSharedPreferences("reader", 0) }
    val start = remember { prefs.getInt("page$id", 0).coerceIn(0, pages.lastIndex) }
    var mode by remember {
        val byLanguage = when (comic.sourceLang) { "ja" -> "rtl"; "ko" -> "vertical"; else -> "ltr" }
        mutableStateOf(prefs.getString("mode$id", null) ?: byLanguage)
    }
    var bars by remember { mutableStateOf(true) }
    var original by remember { mutableStateOf(false) }
    val pager = rememberPagerState(start) { pages.size }
    val list = rememberLazyListState(start)
    val scope = rememberCoroutineScope()
    val shown = (if (mode == "vertical") list.firstVisibleItemIndex else pager.currentPage).coerceIn(0, pages.lastIndex)
    fun go(index: Int, target: String = mode) {
        val page = index.coerceIn(0, pages.lastIndex)
        scope.launch { if (target == "vertical") list.scrollToItem(page) else pager.scrollToPage(page) }
    }
    var auto by remember { mutableStateOf(vm.settings.autoTranslate) }
    DisposableEffect(auto) {
        vm.readingPage = shown
        if (auto) vm.startLive(comic)
        onDispose { vm.stopLive() }
    }
    LaunchedEffect(shown) {
        vm.readingPage = shown
        prefs.edit().putInt("page$id", shown).apply() }

    val insets = remember { WindowCompat.getInsetsController((view.context as Activity).window, view) }
    LaunchedEffect(bars) {
        if (bars) insets.show(WindowInsetsCompat.Type.systemBars()) else insets.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (mode == "vertical") BoxWithConstraints(Modifier.fillMaxSize()) {
            var zoom by remember { mutableFloatStateOf(1f) }
            val width = maxWidth
            Box(Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 2f }, onTap = { bars = !bars }) }
                .pinch({ false }) { factor, _, _ -> zoom = (zoom * factor).coerceIn(1f, 4f) }
                .horizontalScroll(rememberScrollState())) {
                LazyColumn(Modifier.width(width * zoom).fillMaxHeight(), list) {
                    items(pages, key = { it.id }) { page ->
                        val ratio = remember(page.path) {
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(page.path, o)
                            if (o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 0.7f
                        }
                        PageImage(page, original, vm.renderedVersion, Modifier.fillMaxWidth().aspectRatio(ratio))
                    }
                }
            }
        } else HorizontalPager(pager, reverseLayout = mode == "rtl", key = { pages[it].id }) { index ->
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            LaunchedEffect(pager.currentPage) { if (pager.currentPage != index) { scale = 1f; offset = Offset.Zero } }
            PageImage(pages[index], original, vm.renderedVersion, Modifier.fillMaxSize().clipToBounds()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { bars = !bars }, onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                    })
                }
                .pinch({ scale > 1f }) { factor, pan, size ->
                    scale = (scale * factor).coerceIn(1f, 5f)
                    val x = size.width * (scale - 1) / 2
                    val y = size.height * (scale - 1) / 2
                    offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
        }

        if (bars) {
            Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                Row(Modifier.statusBarsPadding()) {
                    TextButton(close) { Text("Kembali") }
                    TextButton({
                        val next = modes[(modes.indexOfFirst { it.first == mode } + 1) % modes.size].first
                        go(shown, next)
                        mode = next
                        prefs.edit().putString("mode$id", next).apply()
                    }) { Text(modes.first { it.first == mode }.second) }
                    TextButton({ original = !original }) { Text(if (original) "Terjemahan" else "Asli") }
                }
            }
            Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton({ auto = !auto; vm.settings.autoTranslate = auto }) {
                        Text("Terjemah otomatis: ${if (auto) "aktif" else "mati"}")
                    }
                    if (vm.message.isNotEmpty()) Text(vm.message)
                    if (pages.size > 1) Slider(shown.toFloat(), { go(it.roundToInt()) }, valueRange = 0f..pages.lastIndex.toFloat())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ go(shown - 1) }, enabled = shown > 0) { Text("Sebelumnya") }
                        Text("${shown + 1} / ${pages.size}")
                        TextButton({ go(shown + 1) }, enabled = shown < pages.lastIndex) { Text("Berikutnya") }
                    }
                }
            }
        }
    }
}

@Composable
// version changes when a page finishes, so the image switches to the translation.
private fun PageImage(page: Page, original: Boolean, version: Int, modifier: Modifier) {
    val rendered = translatedFile(page)
    AsyncImage(if (original || !rendered.exists()) File(page.path) else rendered, "Halaman ${page.position + 1}", modifier)
}

/** Takes two-finger gestures (or any drag while [zoomed]) before the pager or list sees them. */
private fun Modifier.pinch(zoomed: () -> Boolean, onGesture: (Float, Offset, IntSize) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1 || zoomed()) {
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                if (zoom != 1f || pan.getDistance() > 1f) {
                    onGesture(zoom, pan, size)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}
