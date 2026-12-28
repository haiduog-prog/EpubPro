package com.epubpro.core.storage.space

import com.epubpro.core.storage.offline.OfflineChapterStore
import com.epubpro.core.storage.update.AppUpdateRepository

/** Biết mỗi file trong thư mục dữ liệu của app thuộc nhóm nào, chỉ dựa trên đường dẫn. */
internal object StorageLayout {
    const val AI_CHAPTERS = "files/ai_chapters"
    const val COMIC_TRANSLATIONS = "files/comic_translations"
    const val READER_SNAPSHOTS = "files/reader_snapshots"
    const val EPUB_STRUCTURE = "files/epub_structure_cache"
    private const val BOOKS = "files/books"

    private val GROUP_FOLDERS = listOf(
        "files/covers" to StorageGroup.BOOKS,
        AI_CHAPTERS to StorageGroup.AI_CHAPTERS,
        "files/vieneu-nano" to StorageGroup.VOICE_NANO,
        "files/vieneu-turbo" to StorageGroup.VOICE_TURBO,
        "files/tts_models" to StorageGroup.VOICE_BASIC,
        "files/espeak-ng-data" to StorageGroup.VOICE_BASIC,
        "no_backup/vietocr" to StorageGroup.OCR_MODEL,
        "no_backup/${OfflineChapterStore.FOLDER}" to StorageGroup.OFFLINE_CHAPTERS,
        "cache/${AppUpdateRepository.UPDATES_DIR}" to StorageGroup.UPDATE,
        "cache/ebook_downloads" to StorageGroup.TRANSFERS,
        "cache/comic_download" to StorageGroup.TRANSFERS,
        "files/scanned_pages" to StorageGroup.TRANSFERS,
        "files/epub_upload_staging" to StorageGroup.TRANSFERS,
        COMIC_TRANSLATIONS to StorageGroup.CACHE,
        READER_SNAPSHOTS to StorageGroup.CACHE,
        EPUB_STRUCTURE to StorageGroup.CACHE,
        "cache" to StorageGroup.CACHE
    )

    private val CACHE_FOLDERS = listOf(
        "cache/image_cache" to CacheKind.IMAGES,
        "cache/WebView" to CacheKind.WEB,
        "cache/org.chromium.android_webview" to CacheKind.WEB,
        COMIC_TRANSLATIONS to CacheKind.COMIC_TRANSLATION,
        READER_SNAPSHOTS to CacheKind.QUICK_OPEN,
        EPUB_STRUCTURE to CacheKind.QUICK_OPEN
    )

    /**
     * Xếp một file vào nhóm.
     *
     * @param path Đường dẫn tương đối với thư mục dữ liệu của app, ngăn bằng `/`.
     * @return Nhóm của file; đường dẫn lạ là [StorageGroup.OTHER] để không bao giờ bị dọn.
     */
    fun groupOf(path: String): StorageGroup = when {
        path.isUnder(BOOKS) ->
            if (path.endsWith(".part") || path.endsWith(".part.version")) StorageGroup.TRANSFERS else StorageGroup.BOOKS
        else -> GROUP_FOLDERS.firstOrNull { path.isUnder(it.first) }?.second ?: StorageGroup.OTHER
    }

    /**
     * Cho biết loại dữ liệu tạm của một file.
     *
     * @param path Đường dẫn của file thuộc [StorageGroup.CACHE].
     * @return Loại dữ liệu tạm.
     */
    fun cacheKindOf(path: String): CacheKind =
        CACHE_FOLDERS.firstOrNull { path.isUnder(it.first) }?.second ?: CacheKind.TEMPORARY

    /**
     * Lấy đơn vị dọn của một file tạm: dữ liệu tạm theo sách được xóa cả thư mục để không còn lại một nửa.
     *
     * @param path Đường dẫn của file tạm.
     * @return Đường dẫn thư mục của sách, hoặc chính file.
     */
    fun cleaningUnitOf(path: String): String =
        listOf(COMIC_TRANSLATIONS, READER_SNAPSHOTS).firstOrNull { path.isUnder(it) }
            ?.let { root -> "$root/${path.removePrefix("$root/").substringBefore('/')}" }
            ?: path

    /**
     * Cho biết đường dẫn nằm trong thư mục, so trọn tên thư mục.
     *
     * @param folder Thư mục cần xét.
     * @return `true` khi nằm trong.
     */
    private fun String.isUnder(folder: String): Boolean = startsWith("$folder/")
}
