package com.tashnimmonami.waqto.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun comparesVersionsByNumber() {
        assertTrue(Release.isNewer("1.0.1", "1.0.0"))
        assertTrue(Release.isNewer("v1.10.0", "1.9.9"))
        assertTrue(Release.isNewer("2", "1.9"))
        assertFalse(Release.isNewer("1.0", "1.0.0"))
        assertFalse(Release.isNewer("v1.0.0", "1.0.0"))
        assertFalse(Release.isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun ignoresTagsThatAreNotVersions() {
        assertFalse(Release.isNewer("nightly", "1.0.0"))
        assertFalse(Release.isNewer("", "1.0.0"))
        assertFalse(Release.isNewer("1.x", "1.0.0"))
    }
}
