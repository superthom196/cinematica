package io.github.superthom196.cinematica.browse

import io.github.superthom196.cinematica.api.CinematicaApi
import io.github.superthom196.cinematica.api.Genre
import io.github.superthom196.cinematica.api.Movie
import io.github.superthom196.cinematica.api.Shelf
import io.github.superthom196.cinematica.api.ViewProgress
import io.github.superthom196.cinematica.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The three sorts the server understands, with the phone page's wording for each. */
val SORTS: List<Triple<String, String, String>> = listOf(
    Triple("top", "Top rated", "Best IMDb score, all time"),
    Triple("balanced", "Balanced", "Rating plus a recency boost"),
    Triple("recent", "Recent", "Last 5 years, best rated first"),
)

fun sortName(key: String): String = SORTS.firstOrNull { it.first == key }?.second ?: "Top rated"

data class LibraryState(
    /** Films actually on the grid — always a whole number of rows unless the list is exhausted. */
    val movies: List<Movie> = emptyList(),
    val loading: Boolean = false,
    val exhausted: Boolean = false,
    /** The last `/api/movies` failed. Nothing retries on its own; moving focus on asks again. */
    val failed: Boolean = false,
    val sort: String = "top",
    /** "movie" or "tv" — which pool the grid, genres, and include/exclude sets belong to. */
    val kind: String = "movie",
    val include: Set<String> = emptySet(),
    val exclude: Set<String> = emptySet(),
    val genres: List<Genre> = emptyList(),
    /** The UK/US bias in Settings, for both kinds. See [Prefs.ukUsBias]. */
    val bias: Boolean = true,
    /** While the grid is empty and a request is out: what the server says it is doing. */
    val progress: ViewProgress? = null,
    /** Channels only: channels not yet followed, offered as discovery below [movies]. */
    val popular: List<Movie> = emptyList(),
    /** Channels only: the `channel_ops` this server's channel provider supports. */
    val channelOps: Set<String> = emptySet(),
    /**
     * [movies] are the wall as it stood last time (see [LibraryStore.showSaved]), drawn at once on a
     * cold start while the server is asked for the same rows again. Their picks may be out of date.
     */
    val fromDisk: Boolean = false,
)

/**
 * The poster wall's paging.
 *
 * `/api/movies` resolves real torrents, so it is asked for exactly one grid row at a time and only
 * while focus is within [ROWS_AHEAD] rows of the end — the same shape as the phone page's
 * fetchRow/drip/pump, minus the scroll maths a lazy grid does for us. Every response has to prove
 * it still belongs to the current view ([loadGen]) before it is rendered: a sort or genre change
 * while a request is in flight would otherwise paint the old view's films into the new grid and
 * skip the new view's real first page.
 */
class LibraryStore(
    private val scope: CoroutineScope,
    private val api: CinematicaApi,
    private val prefs: Prefs,
    /** Where the first rows of the wall are kept between runs; none keeps nothing. */
    private val cache: WallCache? = null,
    /** The server the wall came from: a wall saved from another server is never shown. */
    private val host: () -> String = { "" },
) {
    companion object {
        /** Columns in the grid, and therefore the `limit` on every request. */
        const val COLUMNS = 6
        const val ROWS_AHEAD = 3

        /** How much of the wall is kept for the next cold start: more than one screenful. */
        const val SAVED_FILMS = COLUMNS * 4

        /**
         * The third segment of the header switch: the watchlist, films and series mixed, less
         * whatever has been watched since it was saved.
         * It lives in [LibraryState.kind] like the other two, but is never persisted — a cold
         * start always lands on a pool, so a server with no shelf can never open on an empty wall.
         */
        const val KIND_FAV = "fav"

        /** The fourth segment of the header switch: followed channels plus a discovery row. Like
         *  [KIND_FAV] it is a place to visit, not a pool with genres of its own — but unlike it,
         *  the choice is persisted, the same as "movie"/"tv". */
        const val KIND_CHANNEL = "channel"
    }

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    /** Fetched but not yet placed: a short row waits here rather than leaving a ragged gap. */
    private val pending = mutableListOf<Movie>()
    private var offset = 0
    private var loadGen = 0
    private var lastVisible = -1
    private var pumpJob: Job? = null

    /** Which tile to put focus back on when the grid returns from a detail or search screen. */
    var focusIndex: Int = 0
        private set

    fun rememberFocus(index: Int) { focusIndex = index }

    /** Restores the saved kind, sort and that kind's genre selection. Call before the first [pump]. */
    suspend fun restore() {
        val kind = prefs.kind.first()
        val sort = prefs.sort.first()
        val include = if (kind == "tv") prefs.genresIncludeTv.first() else prefs.genresInclude.first()
        val exclude = if (kind == "tv") prefs.genresExcludeTv.first() else prefs.genresExclude.first()
        val bias = prefs.ukUsBias.first()
        _state.update { it.copy(kind = kind, sort = sort, include = include, exclude = exclude, bias = bias) }
    }

    /**
     * The genre names, fetched once per kind. A failure leaves the menu empty on purpose — the grid
     * does not depend on it, and a hanging `/api/genres` must not hold up the first row of films.
     */
    fun loadGenres() {
        val kind = _state.value.kind
        // Neither the watchlist nor the channels list is a pool with a genre menu of its own.
        if (kind == KIND_FAV || kind == KIND_CHANNEL) return
        scope.launch {
            val resp = withTimeoutOrNull(20_000) { runCatching { api.genres(kind) }.getOrNull() }
            val genres = resp?.genres.orEmpty().filter { it.id != null && it.name != null }
            if (genres.isNotEmpty()) _state.update { it.copy(genres = genres) }
        }
    }

    /**
     * A cold start: the wall this view showed last time, drawn at once from disk instead of waiting
     * for the server to resolve its first rows. [pump] then asks the server for the same rows again
     * ([confirmSaved]) and puts its answer in their place. Call after [restore], before the first
     * [pump]; does nothing when there is no wall saved for this view on this server.
     */
    suspend fun showSaved() {
        val view = wallView(_state.value) ?: return
        val saved = cache?.read() ?: return
        if (saved.host != host() || saved.view != view || saved.movies.isEmpty()) return
        if (_state.value.movies.isNotEmpty() || wallView(_state.value) != view) return
        savedSig = (view to saved.movies).hashCode()
        _state.update { it.copy(movies = saved.movies, fromDisk = true, exhausted = false, failed = false) }
    }

    /** The grid says how far it has got; that is the only thing that asks for more films. */
    fun onVisible(index: Int) {
        if (index > lastVisible) lastVisible = index
        pump()
    }

    fun setSort(sort: String) {
        if (sort == _state.value.sort) return
        _state.update { it.copy(sort = sort) }
        scope.launch { prefs.setSort(sort) }
        reload()
    }

    /**
     * Films vs series: persists the choice, swaps in that kind's saved genre selection, and starts
     * the view over — new genre list, empty grid, paging from the top.
     */
    fun setKind(k: String) {
        if (k == _state.value.kind) return
        scope.launch {
            val include = if (k == "tv") prefs.genresIncludeTv.first() else prefs.genresInclude.first()
            val exclude = if (k == "tv") prefs.genresExcludeTv.first() else prefs.genresExclude.first()
            // The wall is a place to visit, not a view to come back to: only a real pool is saved.
            if (k != KIND_FAV) prefs.setKind(k)
            _state.update { it.copy(kind = k, include = include, exclude = exclude, genres = emptyList()) }
            loadGenres()
            reload()
        }
    }

    /** The UK/US bias switch in Settings: persisted, and a brand-new view. */
    fun setBias(bias: Boolean) {
        if (bias == _state.value.bias) return
        _state.update { it.copy(bias = bias) }
        scope.launch { prefs.setUkUsBias(bias) }
        reload()
    }

    /** A genre toggle: persisted at once (so the header count follows), but no reload until Apply. */
    fun setGenres(include: Set<String>, exclude: Set<String>) {
        _state.update { it.copy(include = include, exclude = exclude) }
        val kind = _state.value.kind
        scope.launch {
            if (kind == "tv") {
                prefs.setGenresIncludeTv(include)
                prefs.setGenresExcludeTv(exclude)
            } else {
                prefs.setGenresInclude(include)
                prefs.setGenresExclude(exclude)
            }
        }
    }

    /** Apply / Clear in the genre menu, and any sort change: a brand-new view. */
    fun reload() {
        loadGen++
        pumpJob?.cancel()
        pumpJob = null
        pending.clear()
        offset = 0
        lastVisible = -1
        focusIndex = 0
        // popular too: switching back to Channels must not show the last visit's Suggested row
        // under an empty followed row while the fresh lists are on their way.
        _state.update { it.copy(movies = emptyList(), popular = emptyList(), loading = false, exhausted = false, failed = false, fromDisk = false) }
        pump()
    }

    fun pump() {
        if (pumpJob?.isActive == true) return
        if (_state.value.kind == KIND_FAV) { pumpShelf(); return }
        if (_state.value.kind == KIND_CHANNEL) { pumpChannels(); return }
        if (_state.value.fromDisk) { confirmSaved(); return }
        if (!needMore()) { drip(); return }
        val gen = loadGen
        pumpJob = scope.launch {
            while (isActive && gen == loadGen && needMore()) {
                _state.update { it.copy(loading = true, failed = false) }
                val s = _state.value
                // An empty grid gets the server's progress ring while its first row is on the way;
                // later rows arrive behind what is already on screen and need no such reassurance.
                val poll = if (s.movies.isEmpty() && pending.isEmpty()) launch {
                    while (isActive) {
                        val p = withTimeoutOrNull(5_000) { runCatching { api.progress(s.sort, s.include, s.exclude, s.kind, s.bias) }.getOrNull() }
                        if (p != null && gen == loadGen) _state.update { it.copy(progress = p) }
                        delay(1_500)
                    }
                } else null
                val resp = runCatching { api.movies(offset, COLUMNS, s.sort, s.include, s.exclude, s.kind, s.bias) }
                poll?.cancel()
                _state.update { it.copy(progress = null) }
                if (gen != loadGen) return@launch
                val value = resp.getOrNull()
                if (value == null) {
                    // Never retried on a timer: /api/movies is not a cheap list call. The next time
                    // focus moves further down the grid asks again, and nothing else does.
                    _state.update { it.copy(loading = false, failed = true) }
                    return@launch
                }
                val page = value.movies.orEmpty()
                // The pinned strip rides on the offset-0 response only, and goes in front of the
                // catalogue. Being first in `got` is also what makes the dedupe below drop the
                // catalogue's own copy of a pinned title rather than the other way round.
                val got = if (offset == 0) value.pinned + page else page
                // A film can repeat across pages when the pool re-sorts between requests, and a
                // repeated id crashes the lazy grid's keys: drop anything already shown or waiting.
                val seen = HashSet<String>()
                _state.value.movies.forEach { m -> m.id?.let(seen::add) }
                pending.forEach { m -> m.id?.let(seen::add) }
                pending += got.filter { m -> val id = m.id; id == null || seen.add(id) }
                // Paging is the catalogue's alone: the pinned strip is not part of the offset.
                offset += page.size
                _state.update { it.copy(loading = false, exhausted = value.more != true || got.isEmpty()) }
                drip()
            }
            if (gen == loadGen) { _state.update { it.copy(loading = false) }; drip() }
        }
    }

    /**
     * The rows drawn from disk, asked of the server again: as many films as are on the grid, from
     * the top, one row at a time as [pump] asks. The answer replaces the saved films whole (the grid
     * keys tiles by id, so focus stays on a film that is in both), and paging carries on from there.
     * A failure leaves the saved wall up and marked failed; the next [pump] asks again.
     */
    private fun confirmSaved() {
        val gen = loadGen
        val want = _state.value.movies.size
        pumpJob = scope.launch {
            _state.update { it.copy(loading = true, failed = false) }
            val s = _state.value
            val fresh = ArrayList<Movie>()
            val seen = HashSet<String>()
            var at = 0
            var more = true
            while (more && fresh.size < want) {
                val value = runCatching { api.movies(at, COLUMNS, s.sort, s.include, s.exclude, s.kind, s.bias) }.getOrNull()
                if (gen != loadGen) return@launch
                if (value == null) {
                    _state.update { it.copy(loading = false, failed = true) }
                    return@launch
                }
                val page = value.movies.orEmpty()
                // As in pump: the pinned strip leads the first page, and a repeated id is dropped.
                val got = if (at == 0) value.pinned + page else page
                got.forEach { m -> val id = m.id; if (id == null || seen.add(id)) fresh += m }
                at += page.size
                more = value.more == true && got.isNotEmpty()
            }
            // Whole rows on the grid; a short row waits in pending like any page's, unless the list is done.
            val take = if (more) (fresh.size / COLUMNS) * COLUMNS else fresh.size
            pending.clear()
            pending += fresh.drop(take)
            offset = at
            _state.update { it.copy(movies = fresh.take(take), fromDisk = false, loading = false, exhausted = !more) }
            save()
            pumpJob = null
            pump()
        }
    }

    /**
     * The first rows of the wall, kept for the next cold start ([showSaved]): written once they are
     * all on the grid (or the list is shorter), and again only when they change.
     */
    private var savedSig = 0

    private fun save() {
        val cache = cache ?: return
        val s = _state.value
        if (s.fromDisk) return
        val view = wallView(s) ?: return
        val first = s.movies.take(SAVED_FILMS)
        if (first.isEmpty() || (first.size < SAVED_FILMS && !s.exhausted)) return
        val sig = (view to first).hashCode()
        if (sig == savedSig) return
        savedSig = sig
        val wall = SavedWall(host(), view, first)
        scope.launch { cache.write(wall) }
    }

    /**
     * The watchlist: one request for the lot, no paging, no progress ring — the server is
     * reading its own file, not resolving torrents. A server that has never heard of the route
     * answers 404, and an empty wall with its one quiet line is the right thing to show for that
     * as much as for a viewer who has not saved anything yet.
     */
    private fun pumpShelf() {
        if (_state.value.exhausted) return
        val gen = loadGen
        pumpJob = scope.launch {
            _state.update { it.copy(loading = true, failed = false) }
            val items = runCatching { api.shelf() }.getOrNull()?.items.orEmpty()
            if (gen != loadGen) return@launch
            _state.update { it.copy(movies = items, loading = false, exhausted = true) }
        }
    }

    /**
     * Channels: one request for the lot, like the watchlist — the server does its own ranking of
     * followed vs. discovery internally and hands back both at once, so there is no paging here
     * either. [LibraryState.movies] ends up the followed channels, [LibraryState.popular] the
     * discovery row beneath them.
     */
    private fun pumpChannels() {
        if (_state.value.exhausted) return
        val gen = loadGen
        pumpJob = scope.launch {
            _state.update { it.copy(loading = true, failed = false) }
            val s = _state.value
            val resp = runCatching { api.movies(0, 50, "top", emptySet(), emptySet(), KIND_CHANNEL, s.bias) }
            if (gen != loadGen) return@launch
            val value = resp.getOrNull()
            if (value == null) {
                _state.update { it.copy(loading = false, failed = true) }
                return@launch
            }
            _state.update {
                it.copy(
                    movies = value.movies.orEmpty(),
                    popular = value.popular,
                    channelOps = value.channel_ops.toSet(),
                    loading = false,
                    exhausted = true,
                    failed = false,
                )
            }
        }
    }

    /**
     * The channels list again, in place: what is on screen stays until the fresh lists replace
     * it, so coming back from the app that played a video (or from standby) never blanks the
     * followed row. A failed refresh keeps the rows already shown — stale badges beat an empty
     * wall — and only a wall with nothing on it yet is marked failed, which offers Try again.
     */
    private fun refreshChannels() {
        // A first load still in flight will bring the same answer.
        if (pumpJob?.isActive == true) return
        val gen = loadGen
        pumpJob = scope.launch {
            val s = _state.value
            val value = runCatching { api.movies(0, 50, "top", emptySet(), emptySet(), KIND_CHANNEL, s.bias) }.getOrNull()
            if (gen != loadGen) return@launch
            if (value == null) {
                _state.update { if (it.movies.isEmpty() && it.popular.isEmpty()) it.copy(failed = true) else it }
                return@launch
            }
            _state.update {
                it.copy(
                    movies = value.movies.orEmpty(),
                    popular = value.popular,
                    channelOps = value.channel_ops.toSet(),
                    loading = false,
                    exhausted = true,
                    failed = false,
                )
            }
        }
    }

    /**
     * A shelf change made elsewhere — the Watchlist button on a detail screen, a long-press on a tile. The grid's
     * own copy follows at once so the tile says what just happened without waiting for a page.
     */
    fun patchShelf(id: String, transform: (Shelf) -> Shelf) {
        _state.update { st ->
            st.copy(movies = st.movies.map { m -> if (m.id == id) m.copy(shelf = transform(m.shelf ?: Shelf())) else m })
        }
        save()
    }

    /**
     * A channel change made elsewhere — follow/unfollow, or clearing a NEW badge once its videos
     * have been seen. Applies to both [LibraryState.movies] (followed) and [LibraryState.popular]
     * (discovery); when [transform] flips `followed`, the channel also moves to the list that now
     * matches it, so a follow/unfollow shows up on the right row without waiting for a reload.
     */
    fun patchChannel(id: String, transform: (Movie) -> Movie) {
        _state.update { applyChannelPatch(it, id, transform) }
    }

    /**
     * Back from a film: ask for the first page again — the server has just served it, so it is
     * cheap — and let its fresh `shelf` objects land on the tiles already on screen, with anything
     * newly pinned going in front. Never re-pages and never empties the grid.
     */
    fun refreshShelf() {
        if (_state.value.kind == KIND_CHANNEL) { refreshChannels(); return }
        if (_state.value.kind == KIND_FAV) { reload(); return }
        val gen = loadGen
        scope.launch {
            val s = _state.value
            val page = runCatching { api.movies(0, COLUMNS, s.sort, s.include, s.exclude, s.kind, s.bias) }.getOrNull()
                ?: return@launch
            if (gen != loadGen) return@launch
            val fresh = HashMap<String, Shelf?>()
            (page.pinned + page.movies.orEmpty()).forEach { m -> m.id?.let { fresh[it] = m.shelf } }
            _state.update { st ->
                val patched = st.movies.map { m ->
                    val id = m.id
                    if (id != null && fresh.containsKey(id)) m.copy(shelf = fresh[id]) else m
                }
                val have = patched.mapNotNull { it.id }.toHashSet()
                st.copy(movies = page.pinned.filter { m -> m.id?.let { it !in have } == true } + patched)
            }
            save()
        }
    }

    private fun needMore(): Boolean {
        val s = _state.value
        if (s.exhausted) return false
        val have = s.movies.size + pending.size
        return have - (lastVisible + 1) < COLUMNS * ROWS_AHEAD
    }

    /** Moves whole rows onto the grid; a short row only lands when the list is genuinely finished. */
    private fun drip() {
        val exhausted = _state.value.exhausted
        val take = if (exhausted) pending.size else (pending.size / COLUMNS) * COLUMNS
        if (take <= 0) return
        val row = ArrayList<Movie>(take)
        repeat(take) { row += pending.removeAt(0) }
        _state.update { it.copy(movies = it.movies + row) }
        save()
    }
}

/**
 * The pure half of [LibraryStore.patchChannel], pulled out so it can be covered by a plain JVM
 * test without a [LibraryStore] (which needs a real [Prefs], and so a [android.content.Context]).
 * A channel not found in either list leaves [state] untouched.
 */
internal fun applyChannelPatch(state: LibraryState, id: String, transform: (Movie) -> Movie): LibraryState {
    val before = state.movies.firstOrNull { it.id == id } ?: state.popular.firstOrNull { it.id == id } ?: return state
    val after = transform(before)
    val wasFollowed = before.followed == true
    val nowFollowed = after.followed == true
    return when {
        wasFollowed == nowFollowed -> state.copy(
            movies = state.movies.map { if (it.id == id) after else it },
            popular = state.popular.map { if (it.id == id) after else it },
        )
        nowFollowed -> state.copy(
            movies = state.movies.filterNot { it.id == id } + after,
            popular = state.popular.filterNot { it.id == id },
        )
        else -> state.copy(
            movies = state.movies.filterNot { it.id == id },
            popular = state.popular.filterNot { it.id == id } + after,
        )
    }
}
