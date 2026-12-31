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
data class Page(@PrimaryKey(autoGenerate = true) val id: Long = 0, val comicId: Long, val position: Int, val path: String, val ocrDone: Boolean = false)

@Entity(
    foreignKeys = [ForeignKey(Page::class, ["id"], ["pageId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("pageId")],
)
data class TextBlock(@PrimaryKey(autoGenerate = true) val id: Long = 0, val pageId: Long, val position: Int,
    val x1: Int, val y1: Int, val x2: Int, val y2: Int, val text: String,
    val bx1: Int = 0, val by1: Int = 0, val bx2: Int = 0, val by2: Int = 0,
    val translation: String = "")

val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `Page` ADD COLUMN `ocrDone` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `TextBlock` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pageId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `x1` INTEGER NOT NULL, `y1` INTEGER NOT NULL, `x2` INTEGER NOT NULL, `y2` INTEGER NOT NULL, `text` TEXT NOT NULL, FOREIGN KEY(`pageId`) REFERENCES `Page`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_TextBlock_pageId` ON `TextBlock` (`pageId`)")
    }
}

val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        for (c in listOf("bx1", "by1", "bx2", "by2"))
            db.execSQL("ALTER TABLE `TextBlock` ADD COLUMN `$c` INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `TextBlock` ADD COLUMN `translation` TEXT NOT NULL DEFAULT ''")
    }
}

data class ComicItem(@Embedded val comic: Comic, val pageCount: Int)

@Dao
interface ComicDao {
    @Query("SELECT comic.*, COUNT(page.id) AS pageCount FROM comic LEFT JOIN page ON page.comicId = comic.id GROUP BY comic.id ORDER BY comic.createdAt DESC")
    fun comics(): Flow<List<ComicItem>>

    @Query("SELECT * FROM page WHERE comicId = :id ORDER BY position")
    fun pages(id: Long): Flow<List<Page>>

    @Query("SELECT * FROM textblock WHERE pageId = :pageId ORDER BY position")
    fun blocks(pageId: Long): Flow<List<TextBlock>>
    @Query("SELECT * FROM page WHERE comicId = :id ORDER BY position") suspend fun pageList(id: Long): List<Page>
    @Insert suspend fun insertBlocks(blocks: List<TextBlock>)
    @Query("UPDATE page SET ocrDone = 1 WHERE id = :id") suspend fun markDone(id: Long)
    @Query("UPDATE comic SET sourceLang = :lang, status = :status WHERE id = :id") suspend fun setScan(id: Long, lang: String, status: String)
    @Query("DELETE FROM textblock WHERE pageId IN (SELECT id FROM page WHERE comicId = :id)") suspend fun deleteBlocks(id: Long)
    @Query("UPDATE page SET ocrDone = 0 WHERE comicId = :id") suspend fun unmark(id: Long)

    @Transaction
    suspend fun saveBlocks(pageId: Long, blocks: List<TextBlock>) { insertBlocks(blocks); markDone(pageId) }

    @Transaction
    suspend fun resetScan(id: Long, lang: String) { deleteBlocks(id); unmark(id); setScan(id, lang, "Diimpor") }

    @Query("SELECT * FROM textblock WHERE pageId = :pageId ORDER BY position") suspend fun blockList(pageId: Long): List<TextBlock>
    @Update suspend fun updateBlocks(blocks: List<TextBlock>)
    @Query("UPDATE textblock SET translation = '' WHERE pageId IN (SELECT id FROM page WHERE comicId = :id)") suspend fun clearTranslations(id: Long)
    @Query("UPDATE comic SET targetLang = :target, status = :status, progress = :progress WHERE id = :id")
    suspend fun setTranslation(id: Long, target: String, status: String, progress: Int)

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

@Database(entities = [Comic::class, Page::class, TextBlock::class], version = 4, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): ComicDao
}
