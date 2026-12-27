package com.musicplayer.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppUpdateManagerTest {

    @Test
    fun isNewerVersionComparesSemverCorrectly() {
        assertTrue(AppUpdateManager.isNewerVersion("1.2", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.1.1", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdateManager.isNewerVersion("1.1", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.0.9", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("", "1.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.1-beta.1", "1.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2", "1.2-rc.1"))
        assertTrue(AppUpdateManager.isNewerVersion("1.2-rc.2", "1.2-rc.1"))
        assertFalse(AppUpdateManager.isNewerVersion("1.2-rc.1", "1.2-rc.2"))
    }

    @Test
    fun selectBestApkAsset_prefersMatchingAbi_thenUniversal_elseNull() {
        val arm64 = AppUpdateManager.ApkAssetCandidate("app-arm64-v8a-release.apk", "https://ex/arm64", 1)
        val x8664 = AppUpdateManager.ApkAssetCandidate("app-x86_64-release.apk", "https://ex/x86_64", 1)
        val universal = AppUpdateManager.ApkAssetCandidate("app-release.apk", "https://ex/univ", 1)

        assertEquals(arm64, AppUpdateManager.selectBestApkAsset(listOf(x8664, arm64, universal), arrayOf("arm64-v8a")))
        assertEquals(universal, AppUpdateManager.selectBestApkAsset(listOf(x8664, universal), arrayOf("arm64-v8a")))
        assertNull(AppUpdateManager.selectBestApkAsset(listOf(x8664), arrayOf("arm64-v8a")))
        assertNotNull(AppUpdateManager.selectBestApkAsset(listOf(universal), arrayOf("armeabi-v7a")))
    }

    @Test
    fun validateApkZipStructure_rejectsPlainTextAndAcceptsMinimalApkZip() {
        val dir = java.nio.file.Files.createTempDirectory("apk_zip_test").toFile()
        try {
            val fakeTextApk = File(dir, "fake.apk").apply {
                writeBytes(ByteArray(180_000) { 'A'.code.toByte() })
            }
            assertFalse(AppUpdateManager.validateApkZipStructure(fakeTextApk))

            val validZipApk = File(dir, "valid.apk")
            val rng = java.util.Random(42)
            val manifestBytes = ByteArray(60_000).also { rng.nextBytes(it) }
            val dexBytes = ByteArray(60_000).also { rng.nextBytes(it) }
            ZipOutputStream(FileOutputStream(validZipApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(manifestBytes)
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(dexBytes)
                zos.closeEntry()
            }
            assertTrue(AppUpdateManager.validateApkZipStructure(validZipApk))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun areSigningDigestsMatching_requiresExactSignerSet() {
        assertFalse(AppUpdateManager.areSigningDigestsMatching(emptySet(), emptySet()))
        assertFalse(AppUpdateManager.areSigningDigestsMatching(setOf("A"), setOf("A", "EVIL")))
        assertFalse(AppUpdateManager.areSigningDigestsMatching(setOf("A", "B"), setOf("A")))
        assertTrue(AppUpdateManager.areSigningDigestsMatching(setOf("A"), setOf("A")))
        assertTrue(AppUpdateManager.areSigningDigestsMatching(setOf("A", "B"), setOf("B", "A")))
    }
}
