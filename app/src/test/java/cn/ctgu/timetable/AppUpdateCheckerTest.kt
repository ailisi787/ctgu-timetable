package cn.ctgu.timetable

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {
    @Test
    fun parsesRepositoryVersionJson() {
        val repoJson = File("../version.json").takeIf { it.exists() } ?: File("version.json")
        assertTrue("version.json must exist at repository root", repoJson.exists())

        val raw = repoJson.readText(Charsets.UTF_8)
        val info = AppUpdateChecker.parseVersionManifest(raw)
        // 断言与仓库里的 version.json 保持一致，发版改版本号时不用再改测试
        val expected = com.google.gson.JsonParser.parseString(raw).asJsonObject
        val expectedCode = expected.get("versionCode").asInt
        val expectedName = expected.get("versionName").asString
        assertEquals(expectedCode, info.versionCode)
        assertEquals(expectedName, info.versionName)
        assertFalse(info.isNewerThan(expectedCode, expectedName))
        assertTrue(info.isNewerThan(expectedCode - 1, expectedName))
        assertTrue(info.isMandatoryFor(0))
        assertFalse(info.isMandatoryFor(expectedCode))
    }

    @Test
    fun comparesSemVerAndVersionCodeAccurately() {
        assertTrue(AppUpdateChecker.compareSemVer("v2.0.4", "2.0.3") > 0)
        assertTrue(AppUpdateChecker.compareSemVer("2.1.0", "2.0.9") > 0)
        assertEquals(0, AppUpdateChecker.compareSemVer("v2.0.3-debug", "2.0.3"))
        assertTrue(AppUpdateChecker.compareSemVer("2.0.2", "2.0.3") < 0)
    }

    @Test
    fun parsesGithubLatestReleaseAndBuildsMirrorLink() {
        val sampleApi = """
            {
              "tag_name": "v1.1.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/example/ctgu-timetable/releases/tag/v1.1.0",
              "body": "### 三大课表 v1.1.0\r\n- **修复问题**：优化网络重连\r\n- SHA-256：`ABCDEF`",
              "assets": [
                {
                  "name": "ctgu-timetable-latest.apk",
                  "size": 8640000,
                  "browser_download_url": "https://github.com/example/ctgu-timetable/releases/download/v1.1.0/ctgu-timetable-latest.apk"
                },
                {
                  "name": "ctgu-timetable-v1.1.0.apk",
                  "size": 8637957,
                  "browser_download_url": "https://github.com/example/ctgu-timetable/releases/download/v1.1.0/ctgu-timetable-v1.1.0.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateChecker.parseGithubLatestRelease(sampleApi)
        assertEquals("1.1.0", info.versionName)
        assertEquals("8.24 MB", info.apkSizeText)
        assertEquals(
            "https://gh-proxy.com/https://github.com/example/ctgu-timetable/releases/download/v1.1.0/ctgu-timetable-v1.1.0.apk",
            info.primaryDownloadUrl,
        )
        assertTrue(info.changelog.contains("修复问题：优化网络重连"))
        assertFalse(info.changelog.contains("SHA-256"))
    }

    @Test
    fun unconfiguredUpdateSourceFailsClosedWithoutTouchingNetwork() {
        val outcome = AppUpdateChecker.check(
            localVersionCode = 1,
            localVersionName = "1.0.0",
            transport = { _, _ -> throw AssertionError("不该发起网络请求") },
        )
        assertTrue(outcome is UpdateCheckOutcome.Failed)
    }
}
