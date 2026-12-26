package com.tashnimmonami.waqto

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tashnimmonami.waqto.update.Release
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private fun asset(name: String, digest: String = "null") =
        """{"name":"$name","size":1200,"digest":$digest,"browser_download_url":"https://example.com/$name"}"""

    private fun release(vararg assets: String, tag: String = "v1.2.0") =
        """{"tag_name":"$tag","body":"## Fixes","assets":[${assets.joinToString(",")}]}"""

    @Test
    fun prefersTheNamedApkAndReadsItsDigest() {
        val release = Release.parse(release(asset("other.apk"), asset("notes.txt"), asset("waqto.apk", "\"sha256:ABCD\"")))
        assertEquals(Release("1.2.0", "## Fixes", "https://example.com/waqto.apk", 1200, "abcd"), release)
    }

    @Test
    fun acceptsAnyApkButRejectsReleasesWithoutOne() {
        assertEquals("https://example.com/app.apk", Release.parse(release(asset("app.apk")))?.apkUrl)
        assertNull(Release.parse(release(asset("app.apk")))?.sha256)
        assertNull(Release.parse(release(asset("source.zip"))))
        assertNull(Release.parse(release()))
        assertThrows(JSONException::class.java) { Release.parse(release(asset("app.apk"), tag = "nightly")) }
    }

    @Test
    fun officialBuildsUseTheSecureGitHubFeed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.tashnimmonami.waqto", context.packageName)
        assertTrue(BuildConfig.RELEASE_FEED.startsWith("https://api.github.com/repos/tashnimmonami/Waqto/"))
    }
}
