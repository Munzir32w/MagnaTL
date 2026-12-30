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
    val dao = Room.databaseBuilder(app, AppDb::class.java, "library.db").build().dao()
    val comics = dao.comics().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var importing by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    private var job: Job? = null

    fun cancel() { job?.cancel() }

    fun import(uri: Uri) {
        if (importing) return
        importing = true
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
                importing = false
            }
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
        }
    }
}
