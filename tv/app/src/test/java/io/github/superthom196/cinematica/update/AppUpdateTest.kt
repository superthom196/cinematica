package io.github.superthom196.cinematica.update

import io.github.superthom196.cinematica.api.AppFile
import io.github.superthom196.cinematica.api.AppsResp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    private val apk = AppFile(name = "Cinematica-TV-1.3.14.apk", size = 50_000_000, url = "/api/apps/files/Cinematica-TV-1.3.14.apk")

    @Test fun `a newer release is newer, by number not by text`() {
        assertTrue(isNewer("1.3.14", "1.3.13"))
        assertTrue(isNewer("1.10.0", "1.9.9"))
        assertTrue(isNewer("2.0", "1.99.99"))
        assertFalse(isNewer("1.3.13", "1.3.13"))
        assertFalse(isNewer("1.3.12", "1.3.13"))
    }

    @Test fun `a development build counts by its leading numbers`() {
        assertTrue(isNewer("1.3.14", "0.215.40-dirty"))
        assertFalse(isNewer("1.3.13", "1.3.13-2-gabc123"))
    }

    @Test fun `a server version that is not a number offers nothing`() {
        assertFalse(isNewer("main", "1.3.13"))
        assertFalse(isNewer("", "1.3.13"))
    }

    @Test fun `the server's newer apk is offered`() {
        val u = updateFor(AppsResp("1.3.14", mapOf("tv" to apk)), "1.3.13")
        assertEquals(AppUpdate.Offer("1.3.14", "/api/apps/files/Cinematica-TV-1.3.14.apk", 50_000_000), u)
    }

    @Test fun `a newer server without the apk says so`() {
        assertEquals(AppUpdate.NoFile("1.3.14"), updateFor(AppsResp("1.3.14", emptyMap()), "1.3.13"))
    }

    @Test fun `an up to date app, or a server with no version, gets nothing`() {
        assertEquals(AppUpdate.None, updateFor(AppsResp("1.3.13", mapOf("tv" to apk)), "1.3.13"))
        assertEquals(AppUpdate.None, updateFor(AppsResp(null, mapOf("tv" to apk)), "1.3.13"))
    }
}
