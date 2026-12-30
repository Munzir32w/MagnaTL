package com.mangatranslator.app

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Comic(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val cover: String,
    val sourceLang: String = "auto",
    val targetLang: String = "id",
    val status: String = "Diimpor",
    val progress: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    foreignKeys = [ForeignKey(Comic::class, ["id"], ["comicId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("comicId")],
)
data class Page(@PrimaryKey(autoGenerate = true) val id: Long = 0, val comicId: Long, val position: Int, val path: String)

data class ComicItem(@Embedded val comic: Comic, val pageCount: Int)

@Dao
interface ComicDao {
    @Query("SELECT comic.*, COUNT(page.id) AS pageCount FROM comic LEFT JOIN page ON page.comicId = comic.id GROUP BY comic.id ORDER BY comic.createdAt DESC")
    fun comics(): Flow<List<ComicItem>>

    @Query("SELECT * FROM page WHERE comicId = :id ORDER BY position")
    fun pages(id: Long): Flow<List<Page>>

    @Insert suspend fun insert(comic: Comic): Long
    @Insert suspend fun insertPages(pages: List<Page>)
    @Update suspend fun update(comic: Comic)
    @Delete suspend fun delete(comic: Comic)
    @Delete suspend fun delete(page: Page)

    @Transaction
    suspend fun create(comic: Comic, paths: List<String>) {
        val id = insert(comic)
        insertPages(paths.mapIndexed { i, path -> Page(comicId = id, position = i, path = path) })
    }
}

@Database(entities = [Comic::class, Page::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): ComicDao
}
