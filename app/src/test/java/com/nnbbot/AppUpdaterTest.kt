package com.nbbot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdaterTest {
    private fun manifest(
        schemaVersion: Int = 1,
        packageName: String = "com.nbbot.debug",
        versionCode: Long = 12345L,
        versionName: String = "0.2.123.1",
        apkAsset: String = "NNBBot.apk",
        sha256: String = "0123456789abcdef".repeat(4),
        tagName: String = "build-123-1"
    ) = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("packageName", packageName)
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("apkAsset", apkAsset)
        .put("sha256", sha256)
        .put("tagName", tagName)

    @Test
    fun acceptsCompleteManifestAndNormalizesDigest() {
        val result = UpdateManifestParser.parse(
            manifest(sha256 = "ABCDEF0123456789".repeat(4)),
            "build-123-1",
            "com.nbbot.debug"
        )
        assertEquals(12345L, result.versionCode)
        assertEquals("0.2.123.1", result.versionName)
        assertEquals("NNBBot.apk", result.apkAsset)
        assertEquals("abcdef0123456789".repeat(4), result.sha256)
    }

    @Test
    fun rejectsUnsupportedSchema() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(manifest(schemaVersion = 2), "build-123-1", "com.nbbot.debug")
        }
    }

    @Test
    fun rejectsDifferentPackageAsSecurityFailure() {
        assertThrows(SecurityException::class.java) {
            UpdateManifestParser.parse(manifest(packageName = "com.nbbot"), "build-123-1", "com.nbbot.debug")
        }
    }

    @Test
    fun rejectsNonPositiveVersionAndMissingVersionName() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(manifest(versionCode = 0), "build-123-1", "com.nbbot.debug")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(manifest(versionName = ""), "build-123-1", "com.nbbot.debug")
        }
    }

    @Test
    fun rejectsWrongApkNameAndMalformedDigest() {
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(manifest(apkAsset = "other.apk"), "build-123-1", "com.nbbot.debug")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(manifest(sha256 = "xyz"), "build-123-1", "com.nbbot.debug")
        }
    }


    @Test
    fun rejectsStringOrUnsupportedSchemaTypes() {
        val stringSchema = manifest().put("schemaVersion", "1")
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(stringSchema, "build-123-1", "com.nbbot.debug")
        }
        val decimalSchema = manifest().put("schemaVersion", 1.0)
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(decimalSchema, "build-123-1", "com.nbbot.debug")
        }
    }

    @Test
    fun rejectsStringFractionalAndOutOfRangeVersionCodes() {
        val stringVersion = manifest().put("versionCode", "12345")
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(stringVersion, "build-123-1", "com.nbbot.debug")
        }
        val fractionalVersion = manifest().put("versionCode", 12345.5)
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(fractionalVersion, "build-123-1", "com.nbbot.debug")
        }
        val outOfRangeVersion = manifest().put("versionCode", Int.MAX_VALUE.toLong() + 1L)
        assertThrows(IllegalArgumentException::class.java) {
            UpdateManifestParser.parse(outOfRangeVersion, "build-123-1", "com.nbbot.debug")
        }
    }

    @Test
    fun rejectsMissingOrMismatchedReleaseTag() {
        assertThrows(SecurityException::class.java) {
            UpdateManifestParser.parse(manifest(tagName = ""), "build-123-1", "com.nbbot.debug")
        }
        assertThrows(SecurityException::class.java) {
            UpdateManifestParser.parse(manifest(tagName = "build-122-1"), "build-123-1", "com.nbbot.debug")
        }
    }
}
