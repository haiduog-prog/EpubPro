package com.epubpro.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.epubpro.core.database.entity.BookEntity
import com.epubpro.core.database.entity.BookSearchEntity
import com.epubpro.core.database.entity.WebNovelChapterEntity
import com.epubpro.core.database.repository.ListeningPlaceRepositoryImpl
import com.epubpro.core.database.repository.ReadRangeRepositoryImpl
import com.epubpro.core.database.repository.StoryQuestionRepositoryImpl
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryQuestion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Kiểm tra migration thật trên SQLite của thiết bị: Room đối chiếu schema sau migration với file schema đã
 * export (`schemas/.../<version>.json`), nên bắt được mọi chỗ lệch cột, NOT NULL, giá trị mặc định hay index mà test
 * mock chỉ so chuỗi SQL không phát hiện được.
 */
@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java
    )

    @After
    fun tearDown() {
        context.deleteDatabase(TEST_DB)
    }

    /** Nâng từ schema version 2 (bản đầu tiên còn hỗ trợ migration) lên version hiện tại và giữ dữ liệu cũ. */
    @Test
    fun migrateFromVersion2ToLatestKeepsUserData() {
        createVersion2Database { db ->
            db.execSQL(
                "INSERT INTO books (id, title, author, coverPath, filePath, addedAt, lastReadAt) " +
                    "VALUES ('b1', 'Tựa', 'Tác giả', NULL, '/books/b1.epub', 100, 5000)"
            )
            db.execSQL(
                "INSERT INTO reading_progress (bookId, currentCfi, chapterIndex, pageIndex, progressPercentage) " +
                    "VALUES ('b1', 'cfi', 3, 2, 0.5)"
            )
            db.execSQL(
                "INSERT INTO bookmarks (id, bookId, chapterIndex, chapterTitle, cfi, createdAt) " +
                    "VALUES ('m1', 'b1', 3, 'Chương 4', 'cfi', 200)"
            )
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            LATEST_VERSION,
            true,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12
        )

        db.query("SELECT sourceFormat, totalChapters, onlineNovelId FROM books WHERE id = 'b1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("EPUB", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals(true, cursor.isNull(2))
        }
        db.query("SELECT chapterIndex, updatedAt FROM reading_progress WHERE bookId = 'b1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(3, cursor.getInt(0))
            // MIGRATION_7_8 lấy mốc thời gian tiến độ từ lastReadAt của sách.
            assertEquals(5000L, cursor.getLong(1))
        }
        db.query("SELECT COUNT(*) FROM bookmarks WHERE bookId = 'b1'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
        db.close()
    }

    /** Xóa sách phải xóa luôn chỉ mục toàn văn của sách đó nhưng giữ chỉ mục của sách khác. */
    @Test
    fun deleteBookRemovesItsSearchIndex() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val bookDao = database.bookDao()
            listOf("b1", "b2").forEach { id ->
                bookDao.insertBook(
                    BookEntity(
                        id = id,
                        title = id,
                        author = "",
                        coverPath = null,
                        filePath = "/books/$id.epub",
                        addedAt = 0L,
                        lastReadAt = 0L
                    )
                )
                database.searchDao().insertSearchIndex(
                    listOf(BookSearchEntity(bookId = id, chapterIndex = "0", chapterTitle = "C1", textContent = "nội dung"))
                )
            }

            bookDao.deleteBook("b1")

            database.openHelper.readableDatabase
                .query("SELECT bookId FROM book_search_fts")
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    cursor.moveToFirst()
                    assertEquals("b2", cursor.getString(0))
                }
        } finally {
            database.close()
        }
    }

    /** Chương truyện web đang chờ: trùng URL bị bỏ qua, giữ thứ tự tải và bị xóa theo sách. */
    @Test
    fun webNovelChaptersAreUniqueOrderedAndCascade() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            database.bookDao().insertBook(
                BookEntity(id = "b1", title = "T", author = "", coverPath = null, filePath = "/b1.epub", addedAt = 0L, lastReadAt = 0L)
            )
            val dao = database.webNovelChapterDao()
            listOf("https://a.com/2", "https://a.com/1", "https://a.com/2").forEach { url ->
                dao.insert(WebNovelChapterEntity(bookId = "b1", title = url, content = "x", sourceUrl = url))
            }
            assertEquals(listOf("https://a.com/2", "https://a.com/1"), dao.getPending("b1").map { it.sourceUrl })

            database.bookDao().deleteBook("b1")

            assertEquals(0, dao.countPending("b1"))
        } finally {
            database.close()
        }
    }

    /** Bản 1.0.4 (schema 9) nâng lên: giữ nguyên sách và chỗ đọc, bảng chỗ nghe trống. */
    @Test
    fun migrateFromVersion9KeepsReadingPlace() {
        helper.createDatabase(TEST_DB, 9).use { db ->
            db.execSQL(
                "INSERT INTO books (id, title, author, coverPath, filePath, addedAt, lastReadAt, totalChapters, " +
                    "sourceFormat) VALUES ('b1', 'Tựa', 'Tác giả', NULL, '/books/b1.epub', 100, 5000, 9, 'EPUB')"
            )
            db.execSQL(
                "INSERT INTO reading_progress (bookId, currentCfi, chapterIndex, pageIndex, progressPercentage, " +
                    "totalChapters, updatedAt) VALUES ('b1', 'epubpro:paragraph:7', 3, 2, 0.5, 9, 4000)"
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 10, true, MIGRATION_9_10).use { db ->
            db.query("SELECT currentCfi, chapterIndex FROM reading_progress").use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals("epubpro:paragraph:7", cursor.getString(0))
                assertEquals(3, cursor.getInt(1))
            }
            db.query("SELECT * FROM listening_places").use { assertEquals(0, it.count) }
        }
    }

    /** Ghi chỗ nghe đưa sách lên đầu kệ, không lùi thời điểm mở và không đụng tới chỗ đọc. */
    @Test
    fun listeningPlaceIsSavedApartFromReading() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            database.bookDao().insertBook(
                BookEntity(id = "b1", title = "T", author = "", coverPath = null, filePath = "/b1.epub", addedAt = 0L, lastReadAt = 50L)
            )
            val places = ListeningPlaceRepositoryImpl(database.listeningPlaceDao())
            val place = ListeningPlace("b1", BookPoint(3, 7, 0.5f, "dau-vet"), 0.25f, 9, updatedAt = 80L, BookPoint(3, 1))

            places.save(place)
            assertEquals(place, places.get("b1"))
            assertEquals(80L, database.bookDao().getBookById("b1")?.lastReadAt)

            places.save(place.copy(updatedAt = 60L))
            assertEquals(80L, database.bookDao().getBookById("b1")?.lastReadAt)

            places.setSleepTimerStart("b1", null)
            assertEquals(null, places.get("b1")?.sleepTimerStart)
            assertEquals(BookPoint(3, 7, 0.5f, "dau-vet"), places.get("b1")?.point)

            places.save(place.copy(bookId = "online:n1"))
            places.delete("b1")
            assertEquals(listOf("online:n1"), places.observeAll().first().map { it.bookId })
        } finally {
            database.close()
        }
    }

    /** Phần đã đọc được gộp theo chương, bỏ khi chương ở vị trí đó đã đổi, và mất theo sách. */
    @Test
    fun storyInsightFollowsTheBook() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            database.bookDao().insertBook(
                BookEntity(id = "b1", title = "T", author = "", coverPath = null, filePath = "/b1.epub", addedAt = 0L, lastReadAt = 50L)
            )
            val ranges = ReadRangeRepositoryImpl(database.storyInsightDao())
            ranges.add("b1", 0, "Chương 1", ReadRange(0.0, 2.5))
            ranges.add("b1", 0, "Chương 1", ReadRange(2.5, 4.0))
            ranges.add("online:n1", 0, "Chương 1", ReadRange(0.0, 2.5))
            assertEquals(listOf(ReadRange(0.0, 4.0)), ranges.get("b1").getValue(0).ranges)
            assertEquals(0, ranges.get("online:n1").size)

            ranges.add("b1", 0, "Chương khác", ReadRange(1.0, 2.0))
            assertEquals(listOf(ReadRange(1.0, 2.0)), ranges.get("b1").getValue(0).ranges)

            val questions = StoryQuestionRepositoryImpl(database.storyInsightDao())
            questions.save(StoryQuestion(bookId = "b1", question = "Lâm Phong là ai?", passages = emptyList(), askedAt = 1L))
            // Cập nhật thông tin sách không được làm mất dữ liệu đi kèm.
            database.bookDao().insertBook(checkNotNull(database.bookDao().getBookById("b1")).copy(title = "Mới"))
            assertEquals(1, questions.observe("b1").first().size)

            database.bookDao().deleteBook("b1")
            assertEquals(0, ranges.get("b1").size)
            assertEquals(0, questions.observe("b1").first().size)
        } finally {
            database.close()
        }
    }

    /**
     * Tạo file database ở schema version 2 bằng đúng câu lệnh Room sinh ra cho các entity thời đó
     * (schema version 2 chưa được export nên phải dựng tay).
     *
     * @param seed Thao tác chèn dữ liệu mẫu sau khi tạo bảng.
     */
    private fun createVersion2Database(seed: (SupportSQLiteDatabase) -> Unit) {
        context.deleteDatabase(TEST_DB)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(TEST_DB)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    VERSION_2_SCHEMA.forEach(db::execSQL)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(configuration).use { openHelper ->
            seed(openHelper.writableDatabase)
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val LATEST_VERSION = 12

        val VERSION_2_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, " +
                "`coverPath` TEXT, `filePath` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `lastReadAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `reading_progress` (`bookId` TEXT NOT NULL, `currentCfi` TEXT NOT NULL, " +
                "`chapterIndex` INTEGER NOT NULL, `pageIndex` INTEGER NOT NULL, `progressPercentage` REAL NOT NULL, " +
                "PRIMARY KEY(`bookId`))",
            "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`chapterIndex` INTEGER NOT NULL, `chapterTitle` TEXT NOT NULL, `cfi` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `highlights` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                "`chapterIndex` INTEGER NOT NULL, `startCfi` TEXT NOT NULL, `endCfi` TEXT NOT NULL, " +
                "`selectedText` TEXT NOT NULL, `colorHex` TEXT NOT NULL, `note` TEXT, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `book_search_fts` USING FTS4(`bookId` TEXT NOT NULL, " +
                "`chapterIndex` TEXT NOT NULL, `chapterTitle` TEXT NOT NULL, `textContent` TEXT NOT NULL)"
        )
    }
}
