package com.mangatranslator.app

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.util.UUID

class LibraryViewModel(private val app: Application) : AndroidViewModel(app) {
    val dao = Room.databaseBuilder(app, AppDb::class.java, "library.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().dao()
    val comics = dao.comics().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    private var job: Job? = null

    fun cancel() { full = false; job?.cancel() }

    fun import(uri: Uri) {
        if (busy) return
        busy = true
        message = "Mengekstrak..."
        importing = true
        job = viewModelScope.launch {
            val dir = File(app.filesDir, "comics/${UUID.randomUUID()}")
            var saved = false
            try {
                withContext(Dispatchers.IO) {
                    check(dir.mkdirs()) { "Tidak bisa membuat folder" }
                    val input = checkNotNull(app.contentResolver.openInputStream(uri)) { "File tidak bisa dibuka" }
                    val result = input.use { extractPages(it, dir, ::isImage, { ensureActive() }) }
                    check(result.pages.isNotEmpty()) { "Tidak ada gambar di ZIP" }
                    val paths = result.pages.map { it.path }
                    dao.create(Comic(title = title(uri), cover = paths.first()), paths)
                    saved = true
                    message = "${paths.size} halaman diimpor, ${result.duplicates} duplikat dilewati"
                }
            } catch (e: CancellationException) {
                message = "Impor dibatalkan"
                throw e
            } catch (e: Exception) {
                message = "Impor gagal: ${e.message}"
            } finally {
                if (!saved) withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
                busy = false
                importing = false
            }
        }
    }

    private val model = File(app.filesDir, "models/comictextdetector.onnx")
    val hasModel get() = model.exists()

    fun setLanguage(comic: Comic, lang: String) { viewModelScope.launch { dao.resetScan(comic.id, lang); removeRendered(comic) } }

    private suspend fun removeRendered(comic: Comic) = dao.pageList(comic.id).forEach { translatedFile(it).delete() }

    val settings = Settings(app)

    private fun translator(): Translator = when (settings.provider) {
        "gtx" -> GtxTranslator()
        "groq" -> OpenAiTranslator("https://api.groq.com/openai/v1/chat/completions", settings.apiKey, settings.model)
        "openrouter" -> OpenAiTranslator("https://openrouter.ai/api/v1/chat/completions", settings.apiKey, settings.model)
        else -> GeminiTranslator(settings.apiKey, settings.model)
    }

    fun clearTranslations(comic: Comic) {
        viewModelScope.launch {
            dao.clearTranslations(comic.id)
            removeRendered(comic)
            dao.setTranslation(comic.id, comic.targetLang, "Dipindai", 0)
            message = "Terjemahan dihapus"
        }
    }

    private var workerFor: Long? = null // comic of the translation worker; null for import and scan
    private var full = false
    private var reading = false
    private var importing = false

    @Volatile var readingPage = 0
    var renderedVersion by mutableIntStateOf(0)
        private set

    // shortcut: runs while the app process lives; move to WorkManager in Phase 7. Finished pages are kept.
    private fun task(block: suspend CoroutineScope.() -> Unit) {
        val previous = job
        busy = true
        job = viewModelScope.launch {
            previous?.join()
            try {
                withContext(Dispatchers.IO, block)
            } catch (e: CancellationException) {
                message = "Dibatalkan"
                throw e
            } catch (e: Exception) {
                message = "Gagal: ${e.message}"
            } finally {
                if (job === coroutineContext[Job]) {
                    busy = false
                    full = false
                    workerFor = null
                }
            }
        }
    }

    private fun CoroutineScope.openScanner(comic: Comic): Scanner {
        if (!model.exists()) downloadDetector(model, { message = "Mengunduh model $it%" }, { ensureActive() })
        return Scanner(model, comic.sourceLang, settings.fastJapanese) { message = it }
    }

    private suspend fun scanPage(scanner: Scanner, page: Page, checkCancel: () -> Unit) {
        val found = scanner.scan(page.path, checkCancel)
        dao.saveBlocks(page.id, found.mapIndexed { n, (box, text, bubble) ->
            TextBlock(pageId = page.id, position = n, x1 = box.x1, y1 = box.y1, x2 = box.x2, y2 = box.y2, text = text,
                bx1 = bubble?.x1 ?: 0, by1 = bubble?.y1 ?: 0, bx2 = bubble?.x2 ?: 0, by2 = bubble?.y2 ?: 0)
        })
    }

    fun scan(comic: Comic) {
        if (busy) return
        val began = System.currentTimeMillis()
        task {
            val pages = dao.pageList(comic.id)
            openScanner(comic).use { scanner ->
                pages.forEachIndexed { i, page ->
                    ensureActive()
                    message = "Memindai ${i + 1}/${pages.size}"
                    if (!page.ocrDone) scanPage(scanner, page) { ensureActive() }
                    dao.setScan(comic.id, scanner.lang, "Dipindai ${i + 1}/${pages.size}")
                }
            }
            message = "Pindai selesai dalam ${(System.currentTimeMillis() - began) / 1000} detik"
        }
    }

    fun translateAll(comic: Comic) = ensureWorker(comic, all = true)

    /** Translate while reading: the open page first, then the next three. */
    fun startLive(comic: Comic) {
        reading = true
        ensureWorker(comic, all = false)
    }

    fun stopLive() {
        reading = false
        if (!full && workerFor != null) {
            job?.cancel()
            message = ""
        }
    }

    /** One worker serves both "Terjemahkan" and the reader, so neither has to wait for the other. */
    private fun ensureWorker(comic: Comic, all: Boolean) {
        if (workerFor == comic.id && job?.isActive == true) {
            if (all) full = true
            return
        }
        if (busy && (importing || full)) {
            message = "Tunggu proses lain selesai"
            return
        }
        if (settings.provider != "gtx" && settings.apiKey.isBlank()) {
            message = "Isi API key di Settings"
            return
        }
        job?.cancel()
        full = all
        workerFor = comic.id
        task { work(comic.id) }
    }

    private suspend fun CoroutineScope.work(id: Long) {
        var comic = comics.value.first { it.comic.id == id }.comic
        val target = settings.target
        if (comic.targetLang != target) {
            dao.clearTranslations(id)
            removeRendered(comic)
        }
        val translator = translator()
        val failed = mutableSetOf<Long>()
        val alone = mutableSetOf<Long>() // pages from a failed group, retried one at a time
        var limited = 0
        var lastError = ""
        var scanner: Scanner? = null
        val began = System.currentTimeMillis()
        try {
            while (full || reading) {
                ensureActive()
                val pages = dao.pageList(id)
                val start = if (reading) readingPage else 0
                val pending = (pages.drop(start) + pages.take(start))
                    .filter { it.id !in failed && !translatedFile(it).exists() }
                val window = if (reading) pages.drop(start).take(4).filter { it in pending } else emptyList()
                var group = when {
                    window.isNotEmpty() && window.first() == pages.getOrNull(start) -> window.take(1)
                    window.isNotEmpty() -> window
                    full -> pending.take(5)
                    else -> emptyList()
                }
                if (group.isEmpty()) {
                    val summary = if (failed.isEmpty()) "" else "${failed.size} halaman gagal: $lastError"
                    message = if (full && failed.isEmpty()) {
                        "Terjemahan selesai dalam ${(System.currentTimeMillis() - began) / 1000} detik"
                    } else summary
                    full = false
                    delay(500)
                    continue
                }
                group = if (group.first().id in alone) group.take(1) else group.filter { it.id !in alone }
                try {
                    for (page in group) {
                        ensureActive()
                        if (page.ocrDone) continue
                        message = "Memindai halaman ${pages.indexOf(page) + 1}"
                        val active = scanner ?: openScanner(comic).also { scanner = it }
                        scanPage(active, page) { ensureActive() }
                        dao.setScan(id, active.lang, comic.status)
                        comic = comic.copy(sourceLang = active.lang)
                    }
                    val todo = group.flatMap { dao.blockList(it.id) }.filter { it.translation.isEmpty() }
                    if (todo.isNotEmpty()) {
                        message = "Menerjemahkan ${group.size} halaman"
                        val result = withRetry { translator.translate(todo.map { it.text }, comic.sourceLang, target) }
                        dao.updateBlocks(todo.zip(result) { block, text -> block.copy(translation = text) })
                    }
                    for (page in group) {
                        renderPage(page, dao.blockList(page.id), settings.font, settings.textDivisor)
                        renderedVersion++
                    }
                    limited = 0
                    val done = pages.count { translatedFile(it).exists() }
                    dao.setTranslation(id, target, "Diterjemahkan $done/${pages.size}", done * 100 / pages.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val code = (e as? HttpError)?.code
                    // A bad key, model ID or empty balance would fail every page, so stop.
                    if (code == 400 || code == 401 || code == 402 || code == 403 || code == 404) throw e
                    lastError = e.message ?: e.javaClass.simpleName
                    if (code == 429) {
                        if (++limited > 6) throw e
                        message = "Kuota API penuh, menunggu 30 detik..."
                        delay(30_000)
                    } else if (group.size > 1) alone += group.map { it.id }
                    else failed += group.first().id
                } catch (e: OutOfMemoryError) {
                    lastError = "Memori tidak cukup"
                    if (group.size > 1) alone += group.map { it.id } else failed += group.first().id
                }
            }
        } finally {
            scanner?.close()
        }
    }

    private fun isImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return options.outWidth > 0
    }

    private fun title(uri: Uri): String =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.removeSuffix(".zip") else null
        } ?: "Komik"

    fun update(comic: Comic) { viewModelScope.launch { dao.update(comic) } }

    fun delete(comic: Comic) {
        cancel()
        viewModelScope.launch(Dispatchers.IO) {
            dao.delete(comic)
            File(comic.cover).parentFile?.deleteRecursively()
        }
    }

    fun delete(comic: Comic, page: Page, pages: List<Page>) {
        val next = pages.firstOrNull { it.id != page.id } ?: return delete(comic)
        viewModelScope.launch(Dispatchers.IO) {
            if (comic.cover == page.path) dao.update(comic.copy(cover = next.path))
            dao.delete(page)
            File(page.path).delete()
            translatedFile(page).delete()
        }
    }
}
