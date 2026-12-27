package com.epubpro.core.ocr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Kiểm thử đơn vị cho [VietOcrModelDownloader]: tải model, tái dùng cache, nối tiếp Range và kiểm tra SHA-256.
 */
class VietOcrModelDownloaderTest {

    @Test
    fun downloadsAndVerifiesModelsThenReusesCacheWithoutNetwork() = runBlocking {
        val tempRoot = Files.createTempDirectory("vietocr-test").toFile()
        try {
            val encoderBytes = "fake-encoder-model-bytes".toByteArray()
            val decoderBytes = "fake-decoder-model-bytes".toByteArray()
            val artifacts = listOf(
                VietOcrArtifact("vietocr_encoder.onnx", "https://example.test/enc", encoderBytes.size.toLong(), sha256(encoderBytes)),
                VietOcrArtifact("vietocr_decoder.onnx", "https://example.test/dec", decoderBytes.size.toLong(), sha256(decoderBytes))
            )
            var networkCalls = 0
            val downloader = VietOcrModelDownloader(
                rootDirProvider = { tempRoot },
                vocabTextProvider = { "aAàÀ " },
                artifacts = artifacts,
                streamOpener = { url, rangeStart ->
                    networkCalls++
                    val payload = if (url.endsWith("/enc")) encoderBytes else decoderBytes
                    RemoteModelStream(
                        inputStream = ByteArrayInputStream(payload.copyOfRange(rangeStart.toInt(), payload.size)),
                        isPartialContent = rangeStart > 0L
                    )
                }
            )

            assertNull(downloader.readyDirOrNull())
            val percents = mutableListOf<Int>()
            val dir = downloader.ensureModelsReady { percents += it }

            assertEquals(2, networkCalls)
            assertTrue(percents.last() == 100)
            assertArrayEquals(encoderBytes, File(dir, "vietocr_encoder.onnx").readBytes())
            assertArrayEquals(decoderBytes, File(dir, "vietocr_decoder.onnx").readBytes())
            assertEquals("aAàÀ ", File(dir, "vietocr_vocab.txt").readText(Charsets.UTF_8))

            // Lần gọi thứ hai phải tái dùng bản đã lưu, không mở thêm kết nối mạng.
            assertNotNull(downloader.readyDirOrNull())
            downloader.ensureModelsReady()
            assertEquals(2, networkCalls)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsCorruptedDownloadWhenSha256Mismatches() = runBlocking {
        val tempRoot = Files.createTempDirectory("vietocr-corrupt").toFile()
        try {
            val expectedBytes = "expected-bytes".toByteArray()
            val corruptedBytes = "corrupted-byte".toByteArray() // cùng độ dài nhưng sai nội dung
            val artifact = VietOcrArtifact(
                fileName = "vietocr_encoder.onnx",
                url = "https://example.test/enc",
                expectedBytes = expectedBytes.size.toLong(),
                sha256 = sha256(expectedBytes)
            )
            val downloader = VietOcrModelDownloader(
                rootDirProvider = { tempRoot },
                vocabTextProvider = { "abc " },
                artifacts = listOf(artifact),
                streamOpener = { _, _ ->
                    RemoteModelStream(ByteArrayInputStream(corruptedBytes), isPartialContent = false)
                }
            )

            try {
                downloader.ensureModelsReady()
                fail("Phải ném IOException khi SHA-256 không khớp")
            } catch (_: IOException) {
                assertNull(downloader.readyDirOrNull())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    /** Mạng đứt giữa chừng thì lượt sau tải tiếp phần còn thiếu, không tải lại từ đầu. */
    @Test
    fun resumesFromPartialFileAfterConnectionDrops() = runBlocking {
        val tempRoot = Files.createTempDirectory("vietocr-resume").toFile()
        try {
            val payload = "model-bytes-for-resume".toByteArray()
            val offsets = mutableListOf<Long>()
            val downloader = VietOcrModelDownloader(
                rootDirProvider = { tempRoot },
                vocabTextProvider = { "abc " },
                artifacts = listOf(
                    VietOcrArtifact("vietocr_encoder.onnx", "https://example.test/enc", payload.size.toLong(), sha256(payload))
                ),
                streamOpener = { _, rangeStart ->
                    offsets += rangeStart
                    val end = if (offsets.size == 1) 8 else payload.size
                    RemoteModelStream(
                        inputStream = ByteArrayInputStream(payload.copyOfRange(rangeStart.toInt(), end)),
                        isPartialContent = rangeStart > 0L
                    )
                }
            )

            val dir = downloader.ensureModelsReady()

            assertEquals(listOf(0L, 8L), offsets)
            assertArrayEquals(payload, File(dir, "vietocr_encoder.onnx").readBytes())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
