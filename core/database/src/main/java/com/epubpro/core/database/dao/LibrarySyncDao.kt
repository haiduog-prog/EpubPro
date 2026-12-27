package com.epubpro.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.epubpro.core.database.entity.ListeningOfferEntity
import com.epubpro.core.database.entity.SyncBookKeyEntity
import com.epubpro.core.database.entity.SyncItemEntity
import kotlinx.coroutines.flow.Flow

/** Sổ đồng bộ giữa các máy: mục đã biết trên máy chủ, khóa sách và chỗ nghe đang chờ chọn. */
@Dao
interface LibrarySyncDao {
    /**
     * Đọc các mục của một loại.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @return Mọi mục đã biết, kể cả mục đã xóa.
     */
    @Query("SELECT * FROM sync_items WHERE ownerId = :ownerId AND kind = :kind")
    suspend fun items(ownerId: String, kind: String): List<SyncItemEntity>

    /**
     * Theo dõi các mục của một loại.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @return Mọi mục đã biết, kể cả mục đã xóa.
     */
    @Query("SELECT * FROM sync_items WHERE ownerId = :ownerId AND kind = :kind")
    fun observeItems(ownerId: String, kind: String): Flow<List<SyncItemEntity>>

    /**
     * Đọc một mục.
     *
     * @param ownerId Tài khoản.
     * @param kind Loại dữ liệu.
     * @param itemId Mã mục.
     * @return Mục, `null` khi chưa biết.
     */
    @Query("SELECT * FROM sync_items WHERE ownerId = :ownerId AND kind = :kind AND itemId = :itemId")
    suspend fun item(ownerId: String, kind: String, itemId: String): SyncItemEntity?

    /**
     * Ghi đè các mục trong một giao dịch.
     *
     * @param items Các mục cần ghi.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveItems(items: List<SyncItemEntity>)

    /**
     * Đọc khóa của mọi sách đã tính.
     *
     * @return Các khóa.
     */
    @Query("SELECT * FROM sync_book_keys")
    suspend fun bookKeys(): List<SyncBookKeyEntity>

    /**
     * Lưu khóa sách.
     *
     * @param keys Các khóa vừa tính.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveBookKeys(keys: List<SyncBookKeyEntity>)

    /**
     * Theo dõi chỗ nghe đang chờ chọn của một sách.
     *
     * @param bookId ID sách.
     * @return Dòng hiện tại rồi mỗi lần đổi, `null` khi không có.
     */
    @Query("SELECT * FROM listening_offers WHERE bookId = :bookId")
    fun observeOffer(bookId: String): Flow<ListeningOfferEntity?>

    /**
     * Ghi chỗ nghe đang chờ chọn, thay chỗ cũ của sách.
     *
     * @param offers Các dòng cần ghi.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveOffers(offers: List<ListeningOfferEntity>)

    /**
     * Bỏ chỗ nghe đang chờ của các sách.
     *
     * @param bookIds ID các sách.
     */
    @Query("DELETE FROM listening_offers WHERE bookId IN (:bookIds)")
    suspend fun deleteOffers(bookIds: List<String>)
}
