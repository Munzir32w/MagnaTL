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

    fun cancel() { job?.cancel() }

    fun import(uri: Uri) {
        if (busy) return
        busy = true
        message = "Mengekstrak..."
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
            }
        }
    }

    private val model = File(app.filesDir, "models/comictextdetector.onnx")
    val hasModel get() = model.exists()

    fun setLanguage(comic: Comic, lang: String) { viewModelScope.launch { dao.resetScan(comic.id, lang); removeRendered(comic) } }

    private suspend fun removeRendered(comic: Comic) = dao.pageList(comic.id).forEach { translatedFile(it).delete() }

    val settings = Settings(app)

    private fun translator(): Translator =
        if (settings.provider == "gtx") GtxTranslator() else GeminiTranslator(settings.apiKey, settings.model)

    fun clearTranslations(comic: Comic) {
        viewModelScope.launch {
            dao.clearTranslations(comic.id)
            removeRendered(comic)
            dao.setTranslation(comic.id, comic.targetLang, "Dipindai", 0)
            message = "Terjemahan dihapus"
        }
    }

    // shortcut: runs while the app process lives; move to WorkManager in Phase 7. Finished pages are kept.
    fun scan(comic: Comic, translate: Boolean = false) {
        if (busy) return
        if (translate && settings.provider == "gemini" && settings.apiKey.isBlank()) {
            message = "Isi Gemini API key di Settings"
            return
        }
        busy = true
        message = "Menyiapkan..."
        val began = System.currentTimeMillis()
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (!model.exists()) downloadDetector(model, { message = "Mengunduh model $it%" }, { ensureActive() })
                    val pages = dao.pageList(comic.id)
                    val source = Scanner(model, comic.sourceLang, settings.fastJapanese, { message = it }).use { scanner ->
                        pages.forEachIndexed { i, page ->
                            ensureActive()
                            message = "Memindai ${i + 1}/${pages.size}"
                            if (!page.ocrDone) {
                                scanPage(scanner, page) { ensureActive() }
                            }
                            dao.setScan(comic.id, scanner.lang, "Dipindai ${i + 1}/${pages.size}")
                        }
                        scanner.lang
                    }
                    if (!translate) {
                        message = "Pindai selesai dalam ${(System.currentTimeMillis() - began) / 1000} detik"
                        return@withContext
                    }
                    val target = settings.target
                    if (comic.targetLang != target) dao.clearTranslations(comic.id)
                    val translator = translator()
                    var done = 0
                    var failed = 0
                    val todo = pages.map { page -> page to dao.blockList(page.id).filter { it.translation.isEmpty() } }
                    // Several pages per request: far fewer round trips and more dialogue context.
                    for (batch in batches(todo, 40) { it.second.size }) {
                        ensureActive()
                        message = "Menerjemahkan ${done + failed + 1}/${pages.size}"
                        try {
                            val blocks = batch.flatMap { it.second }
                            if (blocks.isNotEmpty()) {
                                val result = withRetry { translator.translate(blocks.map { it.text }, source, target) }
                                dao.updateBlocks(blocks.zip(result) { block, text -> block.copy(translation = text) })
                            }
                            for ((page, _) in batch) {
                                ensureActive()
                                val all = dao.blockList(page.id)
                                try {
                                    renderPage(page, all, settings.font, settings.textDivisor)
                                    renderedVersion++
                                    done++
                                } catch (e: Exception) {
                                    failed++
                                } catch (e: OutOfMemoryError) {
                                    failed++
                                }
                                dao.setTranslation(comic.id, target, "Diterjemahkan $done/${pages.size}", done * 100 / pages.size)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A bad key or model ID would fail every page, so stop.
                            if (e is HttpError && e.code in listOf(400, 401, 403, 404)) throw e
                            failed += batch.size
                        }
                    }
                    message = if (failed == 0) "Terjemahan selesai dalam ${(System.currentTimeMillis() - began) / 1000} detik" else "$failed halaman gagal. Ketuk Terjemahkan untuk mengulang."
                }
            } catch (e: CancellationException) {
                message = "Dibatalkan"
                throw e
            } catch (e: Exception) {
                message = "Gagal: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    private suspend fun scanPage(scanner: Scanner, page: Page, checkCancel: () -> Unit) {
        val found = scanner.scan(page.path, checkCancel)
        dao.saveBlocks(page.id, found.mapIndexed { n, (box, text, bubble) ->
            TextBlock(pageId = page.id, position = n, x1 = box.x1, y1 = box.y1, x2 = box.x2, y2 = box.y2, text = text,
                bx1 = bubble?.x1 ?: 0, by1 = bubble?.y1 ?: 0, bx2 = bubble?.x2 ?: 0, by2 = bubble?.y2 ?: 0)
        })
    }

    @Volatile var readingPage = 0
    var renderedVersion by mutableIntStateOf(0)
        private set
    private var live = false

    /** Translate while reading: the open page first, then the next three. */
    fun startLive(comic: Comic) {
        if (busy && !live) return // a full run is active and already refreshes the reader
        if (settings.provider == "gemini" && settings.apiKey.isBlank()) {
            message = "Isi Gemini API key di Settings"
            return
        }
        val previous = job
        live = true
        busy = true
        job = viewModelScope.launch {
            previous?.join()
            var scanner: Scanner? = null
            try {
                withContext(Dispatchers.IO) {
                    val target = settings.target
                    if (comic.targetLang != target) {
                        dao.clearTranslations(comic.id)
                        removeRendered(comic)
                    }
                    val translator = translator()
                    val failed = mutableSetOf<Long>()
                    while (true) {
                        ensureActive()
                        val pages = dao.pageList(comic.id)
                        val page = pages.drop(readingPage).take(4).firstOrNull { it.id !in failed && !translatedFile(it).exists() }
                        if (page == null) {
                            message = if (failed.isEmpty()) "" else "${failed.size} halaman gagal"
                            delay(500)
                            continue
                        }
                        message = "Memproses halaman ${page.position + 1}"
                        try {
                            val active = scanner ?: run {
                                if (!model.exists()) downloadDetector(model, { message = "Mengunduh model $it%" }, { ensureActive() })
                                Scanner(model, comic.sourceLang, settings.fastJapanese, { message = it }).also { scanner = it }
                            }
                            if (!page.ocrDone) scanPage(active, page) { ensureActive() }
                            val todo = dao.blockList(page.id).filter { it.translation.isEmpty() }
                            if (todo.isNotEmpty()) {
                                val result = withRetry { translator.translate(todo.map { it.text }, active.lang, target) }
                                dao.updateBlocks(todo.zip(result) { block, text -> block.copy(translation = text) })
                            }
                            renderPage(page, dao.blockList(page.id), settings.font, settings.textDivisor)
                            val done = pages.count { translatedFile(it).exists() }
                            dao.setScan(comic.id, active.lang, comic.status)
                            dao.setTranslation(comic.id, target, "Diterjemahkan $done/${pages.size}", done * 100 / pages.size)
                            renderedVersion++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (e is HttpError && e.code in listOf(400, 401, 403, 404)) throw e
                            failed += page.id
                            message = "Gagal: ${e.message}"
                        } catch (e: OutOfMemoryError) {
                            failed += page.id
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Gagal: ${e.message}"
            } finally {
                scanner?.close()
                if (job === coroutineContext[Job]) {
                    busy = false
                    live = false
                }
            }
        }
    }

    fun stopLive() {
        if (live) {
            job?.cancel()
            message = ""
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
