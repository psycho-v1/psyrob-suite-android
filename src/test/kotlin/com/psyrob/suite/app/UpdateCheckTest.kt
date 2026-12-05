package com.psyrob.suite.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The update message: which manifest counts as a newer version, and which file each phone is sent to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateCheckTest {
    private fun manifest(version: String, modernCode: Int = 9, legacyCode: Int = 8, name: String = "psyrob-suite-$version-android10-and-above.apk") = """
        {"version":"11.1.0","suite":{"version":"1.0.5"},
         "android":{"version":"$version"},
         "files":[
          {"name":"PSYROB-Suite-Setup-1.0.5-x64.exe","program":"suite","os":"Windows"},
          {"name":"$name","program":"android","os":"Android","flavor":"modern","minSdk":29,"versionCode":$modernCode,"bytes":3000000,"sha256":"${"a".repeat(64)}"},
          {"name":"psyrob-suite-$version-android7-to-9.apk","program":"android","os":"Android","flavor":"legacy","minSdk":24,"maxSdk":28,"versionCode":$legacyCode,"bytes":1800000,"sha256":"${"b".repeat(64)}"},
          {"name":"psyrob-suite-$version-android10-and-above.aab","program":"android","os":"Android","flavor":"modern","minSdk":29,"versionCode":$modernCode}
         ]}
    """.trimIndent()

    @Test fun compareVersions() {
        assertEquals(0, UpdateCheck.compare("2.0", "2.0 (Android 7-9)"))
        assertEquals(0, UpdateCheck.compare("2", "2.0"))
        assertEquals(1, UpdateCheck.compare("2.1", "2.0"))
        assertEquals(1, UpdateCheck.compare("2.10", "2.9"))
        assertEquals(1, UpdateCheck.compare("2.0.1", "2.0"))
        assertEquals(-1, UpdateCheck.compare("1.9", "2.0"))
    }

    @Test fun sameVersionIsUpToDate() {
        assertNull(UpdateCheck.parse(manifest("2.0"), "2.0", 9, "modern", 34))
        assertNull(UpdateCheck.parse(manifest("2.0"), "2.0 (Android 7-9)", 8, "legacy", 27))
        assertNull(UpdateCheck.parse(manifest("1.9"), "2.0", 9, "modern", 34))
        assertNull(UpdateCheck.parse("""{"files":[]}""", "2.0", 9, "modern", 34))
    }

    @Test fun newerVersionPointsEachPhoneToItsApk() {
        val modern = UpdateCheck.parse(manifest("2.1", 11, 10), "2.0", 9, "modern", 34)
        assertNotNull(modern)
        assertEquals("2.1", modern!!.version)
        assertEquals(Settings.EXPLORER + "/downloads/psyrob-suite-2.1-android10-and-above.apk", modern.url)
        val legacy = UpdateCheck.parse(manifest("2.1", 11, 10), "2.0 (Android 7-9)", 8, "legacy", 26)
        assertEquals(Settings.EXPLORER + "/downloads/psyrob-suite-2.1-android7-to-9.apk", legacy!!.url)
    }

    @Test fun higherVersionCodeOfSameNameIsAnUpdate() {
        assertNotNull(UpdateCheck.parse(manifest("2.0", 12, 8), "2.0", 9, "modern", 34))
        assertNull(UpdateCheck.parse(manifest("2.0", 12, 8), "2.0 (Android 7-9)", 8, "legacy", 26))
    }

    @Test fun oddFileNameFallsBackToThePage() {
        val o = UpdateCheck.parse(manifest("2.1", name = "../evil.apk"), "2.0", 9, "modern", 34)
        assertEquals(UpdateCheck.PAGE, o!!.url)
    }
}
