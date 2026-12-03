package io.github.superthom196.cinematica.browse

import io.github.superthom196.cinematica.api.Movie
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WallCacheTest {

    @Test
    fun `a view is its kind, sort, genres and bias, genres in any order`() {
        val a = LibraryState(kind = "movie", sort = "top", include = setOf("Drama", "Crime"), exclude = setOf("Horror"), bias = true)
        val b = a.copy(include = setOf("Crime", "Drama"))
        assertEquals(wallView(a), wallView(b))
        assertNotEquals(wallView(a), wallView(a.copy(sort = "recent")))
        assertNotEquals(wallView(a), wallView(a.copy(kind = "tv")))
        assertNotEquals(wallView(a), wallView(a.copy(bias = false)))
        assertNotEquals(wallView(a), wallView(a.copy(exclude = emptySet())))
    }

    @Test
    fun `the watchlist and the channels are not kept`() {
        assertNull(wallView(LibraryState(kind = LibraryStore.KIND_FAV)))
        assertNull(wallView(LibraryState(kind = LibraryStore.KIND_CHANNEL)))
    }

    @Test
    fun `a wall written is read back whole`() = runBlocking {
        val dir = Files.createTempDirectory("wall").toFile()
        try {
            val cache = WallCache(File(dir, "wall.json"))
            val wall = SavedWall("http://192.0.2.1:8090", "movie|top|||true", listOf(Movie(id = "a", title = "A"), Movie(id = "b", year = "")))
            cache.write(wall)
            assertEquals(wall, cache.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a missing or broken file is no wall`() = runBlocking {
        val dir = Files.createTempDirectory("wall").toFile()
        try {
            val file = File(dir, "wall.json")
            assertNull(WallCache(file).read())
            file.writeText("{not json")
            assertNull(WallCache(file).read())
        } finally {
            dir.deleteRecursively()
        }
    }
}
