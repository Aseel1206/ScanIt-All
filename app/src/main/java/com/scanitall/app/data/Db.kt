package com.scanitall.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** source: SCAN (camera or image), TEXT (OCR), CREATED (made in the app). */
@Entity(tableName = "scans", indices = [Index("createdAt")])
data class Scan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val format: String,
    val type: String,
    val title: String,
    val source: String,
    val note: String = "",
    val favorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "documents")
data class Doc(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(entity = Doc::class, parentColumns = ["id"], childColumns = ["docId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("docId")],
)
data class Page(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    val fileName: String,
    val position: Int,
    val text: String = "",
    /** Positions of recognised lines; empty until text recognition has run on this page. */
    val linesJson: String = "",
)

data class DocSummary(@Embedded val doc: Doc, val pageCount: Int, val cover: String?)

@Dao
interface ScanDao {
    @Query("SELECT * FROM scans ORDER BY createdAt DESC, id DESC")
    fun all(): Flow<List<Scan>>

    @Query("SELECT * FROM scans WHERE id = :id")
    fun byId(id: Long): Flow<Scan?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(scan: Scan): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(scans: List<Scan>)

    @Query("UPDATE scans SET favorite = :value WHERE id = :id")
    suspend fun setFavorite(id: Long, value: Boolean)

    @Query("UPDATE scans SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("DELETE FROM scans WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM scans")
    suspend fun clear()
}

@Dao
interface DocDao {
    @Query(
        """SELECT d.*, (SELECT COUNT(*) FROM pages p WHERE p.docId = d.id) AS pageCount,
           (SELECT fileName FROM pages p WHERE p.docId = d.id ORDER BY position LIMIT 1) AS cover
           FROM documents d
           WHERE :q = '' OR instr(lower(d.title), lower(:q)) > 0
              OR EXISTS (SELECT 1 FROM pages p WHERE p.docId = d.id AND instr(lower(p.text), lower(:q)) > 0)
           ORDER BY d.createdAt DESC""",
    )
    fun search(q: String): Flow<List<DocSummary>>

    @Query("SELECT * FROM documents WHERE id = :id")
    fun byId(id: Long): Flow<Doc?>

    @Query("SELECT * FROM pages WHERE docId = :id ORDER BY position")
    fun pages(id: Long): Flow<List<Page>>

    @Query("SELECT * FROM pages WHERE docId = :id ORDER BY position")
    suspend fun pagesNow(id: Long): List<Page>

    @Insert
    suspend fun insert(doc: Doc): Long

    @Insert
    suspend fun insertPage(page: Page): Long

    @Query("UPDATE documents SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("UPDATE pages SET text = :text, linesJson = :lines WHERE id = :id")
    suspend fun setText(id: Long, text: String, lines: String)

    @Query("UPDATE pages SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Int)

    @Query("DELETE FROM pages WHERE id = :id")
    suspend fun deletePage(id: Long)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    suspend fun reorder(ids: List<Long>) {
        ids.forEachIndexed { i, id -> setPosition(id, i) }
    }
}

@Database(entities = [Scan::class, Doc::class, Page::class], version = 1)
abstract class AppDb : RoomDatabase() {
    abstract fun scans(): ScanDao
    abstract fun docs(): DocDao
}
