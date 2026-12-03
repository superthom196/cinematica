package io.github.superthom196.cinematica.browse

import io.github.superthom196.cinematica.api.Movie
import io.github.superthom196.cinematica.api.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/** The first rows of a view's wall as they last stood, so the next cold start draws them at once. */
@Serializable
data class SavedWall(val host: String, val view: String, val movies: List<Movie>)

/**
 * The view a wall belongs to: kind, sort, genres and bias. Null for the watchlist and the channels,
 * which are one quick request each and are not kept.
 */
internal fun wallView(s: LibraryState): String? {
    if (s.kind != "movie" && s.kind != "tv") return null
    return listOf(
        s.kind, s.sort,
        s.include.sorted().joinToString(","),
        s.exclude.sorted().joinToString(","),
        s.bias.toString(),
    ).joinToString("|")
}

/**
 * One file in the app's own storage holding the last wall. Only one view is kept: the one the app
 * opens on next time is the one it was last showing. A file that cannot be read is no wall.
 */
class WallCache(private val file: File) {
    private val lock = Mutex()

    suspend fun read(): SavedWall? = withContext(Dispatchers.IO) {
        lock.withLock { runCatching { json.decodeFromString<SavedWall>(file.readText()) }.getOrNull() }
    }

    suspend fun write(wall: SavedWall) = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(json.encodeToString(SavedWall.serializer(), wall))
                if (!tmp.renameTo(file)) tmp.delete()
            }
        }
    }
}
