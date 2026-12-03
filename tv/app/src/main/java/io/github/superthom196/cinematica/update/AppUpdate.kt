package io.github.superthom196.cinematica.update

import io.github.superthom196.cinematica.api.AppsResp

/**
 * Where updating this app stands, for the Update row in Settings. The server is the authority: it
 * offers the TV app of the release it is, and only when that release is newer than this app.
 */
sealed interface AppUpdate {
    /** Up to date, or the server has said nothing yet. */
    data object None : AppUpdate

    /** The server is a newer release but was installed without its TV app, so there is no file to fetch. */
    data class NoFile(val version: String) : AppUpdate

    /** The server has the newer release's APK at [path] (a server path), [size] bytes. */
    data class Offer(val version: String, val path: String, val size: Long) : AppUpdate

    data class Downloading(val offer: Offer, val fraction: Float) : AppUpdate

    /** Handed to Android's installer: its confirm screen, then the app is replaced and opened again. */
    data class Installing(val offer: Offer) : AppUpdate

    data class Failed(val offer: Offer, val why: String) : AppUpdate
}

/** What the server's `/api/apps` answer means for an app at [appVersion]. */
internal fun updateFor(resp: AppsResp, appVersion: String): AppUpdate {
    val server = resp.version ?: return AppUpdate.None
    if (!isNewer(server, appVersion)) return AppUpdate.None
    val file = resp.files["tv"]
    val path = file?.url
    return if (file == null || path.isNullOrBlank()) AppUpdate.NoFile(server) else AppUpdate.Offer(server, path, file.size)
}

/**
 * Whether release [candidate] is newer than [current], by their leading numbers ("1.3.14" against
 * "1.3.13"; a development build's "0.215.40-dirty" counts as 0.215.40). A version with no leading
 * number is never newer, so a server that says something odd offers nothing.
 */
internal fun isNewer(candidate: String, current: String): Boolean {
    val a = numbers(candidate) ?: return false
    val b = numbers(current) ?: return true
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

private fun numbers(version: String): List<Int>? {
    val lead = Regex("^\\d+(\\.\\d+)*").find(version.trim().removePrefix("v"))?.value ?: return null
    return lead.split('.').map { it.toIntOrNull() ?: return null }
}
