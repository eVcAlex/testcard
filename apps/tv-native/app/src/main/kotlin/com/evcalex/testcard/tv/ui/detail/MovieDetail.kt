package com.evcalex.testcard.tv.ui.detail

import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.core.db.MovieRow
import com.evcalex.testcard.core.db.getMovieBackdrop
import com.evcalex.testcard.core.db.getMovieById
import com.evcalex.testcard.core.db.listMoreLikeMovie
import com.evcalex.testcard.core.db.listMovieVersions
import com.evcalex.testcard.core.db.removeMovieFromHistory
import com.evcalex.testcard.core.db.setWatched
import com.evcalex.testcard.core.db.toggleMovieFavourite
import com.evcalex.testcard.core.normalise.splitTitle
import com.evcalex.testcard.core.shouldPromptResume
import com.evcalex.testcard.tv.AppController
import com.evcalex.testcard.tv.ui.components.ActionGlyph
import com.evcalex.testcard.tv.ui.components.AppButton
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.ArtImage
import com.evcalex.testcard.tv.ui.components.Backdrop
import com.evcalex.testcard.tv.ui.components.BackArrow
import com.evcalex.testcard.tv.ui.components.DetailAction
import com.evcalex.testcard.tv.ui.components.DetailActions
import com.evcalex.testcard.tv.ui.components.Facts
import com.evcalex.testcard.tv.ui.components.OptionsSheet
import com.evcalex.testcard.tv.ui.components.PosterRow
import com.evcalex.testcard.tv.ui.components.PrimaryAction
import com.evcalex.testcard.tv.ui.components.ROW_EDGE
import com.evcalex.testcard.tv.ui.components.SheetOption
import com.evcalex.testcard.tv.ui.home.HomeItem
import com.evcalex.testcard.tv.ui.home.homeMovie
import com.evcalex.testcard.tv.ui.home.progressOf
import com.evcalex.testcard.tv.ui.home.runtimeLabel
import com.evcalex.testcard.tv.ui.sections.movieDetail
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.launch

/** "1:23:45" / "23:45" from seconds. */
fun positionLabel(secs: Double): String {
    val total = Math.max(0, Math.floor(secs).toInt())
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

/** "5.0 rating" only for a rating that means something (the provider sends 0 and 10 for unknown). */
fun ratingFact(rating: String?): String? {
    val value = rating?.trim()?.toDoubleOrNull() ?: return null
    return if (value > 0 && value < 10) "${"%.1f".format(java.util.Locale.ROOT, value)} rating" else null
}

private val VERSION_TAG = Regex("^(.{1,12}?)\\s+-\\s+")

/** Where the page's text starts from the left: the same line the rows below start on. */
internal const val PAGE_EDGE = 44 + ROW_EDGE

private class MovieState(val movie: MovieRow?, val versions: List<MovieRow>, val backdrop: String?, val moreLike: List<HomeItem>)

/**
 * The art behind a title's page, filling the screen: the provider's wide picture where there is one, faded into the page on
 * the left (where the text sits) and at the foot (where the rows are). Without one, the poster blurred, with the poster itself
 * standing at the right. [dim] darkens it as the page scrolls down to its rows.
 */
@Composable
internal fun HeroArt(backdrop: String?, poster: String?, dim: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (!backdrop.isNullOrEmpty()) {
            ArtImage(backdrop, Modifier.fillMaxSize(), large = true)
        } else if (!poster.isNullOrEmpty()) {
            Backdrop(poster)
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 120.dp, bottom = 120.dp).width(380.dp).aspectRatio(2f / 3f)
                    // Gone once the page moves down to its rows: it would sit over them.
                    .graphicsLayer { alpha = (1f - dim * 3f).coerceAtLeast(0f) }
                    .shadow(28.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(Palette.raised),
            ) { ArtImage(poster, Modifier.fillMaxSize(), large = true) }
        }
        val ground = Palette.background
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to ground.copy(alpha = 0.92f), 0.38f to ground.copy(alpha = 0.6f), 0.7f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 0.85f to ground.copy(alpha = 0.85f), 1f to ground)))
        Box(Modifier.fillMaxSize().alpha(dim).background(ground))
    }
}

/**
 * A film's own page, in the manner of the big streaming apps: its picture across the whole screen, what it is and what you
 * can do with it at the lower left (play, resume, start over, My list), and more from its shelf underneath. The plot, length
 * and picture are fetched from the provider the first time it is opened (`MovieDetail.tsx`; the layout is native TV only).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MovieDetailScreen(
    app: AppController,
    movieId: String,
    onPlay: (resume: Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenVersion: (id: String, title: String) -> Unit,
    onOpenRelated: (id: String, title: String) -> Unit = onOpenVersion,
) {
    var tick by remember { mutableIntStateOf(0) }
    var choosingVersion by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val state by produceState<MovieState?>(null, movieId, app.version, tick) {
        value = app.db.read {
            MovieState(it.getMovieById(movieId), it.listMovieVersions(movieId), it.getMovieBackdrop(movieId), it.listMoreLikeMovie(movieId).map(::homeMovie))
        }
    }
    val loaded = state ?: return Box(Modifier.fillMaxSize().background(Palette.background))
    val movie = loaded.movie
    val needsDetails = movie != null && movie.detailsFetchedAt == null
    LaunchedEffect(movieId, needsDetails) {
        if (!needsDetails) return@LaunchedEffect
        // The page works without a plot.
        runCatching { movieDetail(app, movieId) }.onSuccess { tick++ }
    }
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(movieId, movie == null) { runCatching { primaryFocus.requestFocus() } }

    if (movie == null) {
        Column(Modifier.fillMaxSize().background(Palette.background).padding(120.dp), verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
            AppText("That movie is no longer in your library.", 28, Palette.muted)
            AppButton("Back", onBack, primary = true, focusRequester = primaryFocus)
        }
        return
    }

    val parts = splitTitle(movie.name)
    val position = movie.positionSecs
    val resume = position != null && shouldPromptResume(position, movie.durationSecs)
    val versions = loaded.versions
    fun providerOf(row: MovieRow) = app.sources.firstOrNull { it.id == row.sourceId }?.name
    val facts = listOfNotNull(
        parts.year?.takeIf { it.isNotEmpty() },
        movie.durationSecs?.takeIf { it > 0 }?.let { runtimeLabel(it) },
        ratingFact(movie.rating),
        if (parts.is4k) "4K" else null,
        // With other versions on offer, say whose this one is, so the list of the others reads as who's who.
        if (versions.isNotEmpty()) providerOf(movie)?.takeIf { it.isNotEmpty() } else null,
    )
    fun versionLabel(row: MovieRow): String {
        val tag = VERSION_TAG.find(row.name.trim())?.groupValues?.get(1)
        val source = providerOf(row)
        return listOfNotNull(
            if (splitTitle(row.name).is4k) "4K" else "HD",
            tag?.takeIf { it != "4K" }?.replace(Regex("^4K-?"), ""),
            source,
        ).filter { it.isNotEmpty() }.joinToString("  ·  ")
    }
    val change = { app.sync.notifyLocalChange(); tick++ }
    // A film opened from More like this starts at the top of its own page.
    val list = remember(movieId) { androidx.compose.foundation.lazy.LazyListState() }
    val scope = rememberCoroutineScope()
    // Down to the rows, the picture steps back; up to the buttons again, the page returns to the top.
    val dim by animateFloatAsState(if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) 0.55f else 0f, tween(260), label = "dim")

    Box(Modifier.fillMaxSize().background(Palette.background)) {
        HeroArt(loaded.backdrop, movie.posterUrl, dim)
        // The page moves a section at a time in code (header, More like this), never stopping half way.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.evcalex.testcard.tv.ui.components.StillSpec) {
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            item(key = "hero") {
                Box(Modifier.fillParentMaxWidth().fillParentMaxHeight(0.8f)) {
                    Column(
                        Modifier.align(Alignment.BottomStart).padding(start = PAGE_EDGE.dp, bottom = 12.dp).width(1060.dp)
                            .onFocusChanged { if (it.hasFocus) scope.launch { list.animateScrollToItem(0) } },
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        AppText(parts.title, 76, Palette.foreground, FontWeight.Bold, maxLines = 2, letterSpacing = -1.5f, lineHeight = 84)
                        Facts(facts)
                        if (!movie.plot.isNullOrEmpty()) AppText(movie.plot!!, 26, Color(0xD9F2EEE7), modifier = Modifier.width(880.dp), maxLines = 3, lineHeight = 38)
                        DetailActions(
                            primary = PrimaryAction(if (resume && position != null) "Resume from ${positionLabel(position)}" else "Play", { onPlay(resume) }, if (resume) progressOf(position, movie.durationSecs) else null),
                            actions = buildList {
                                if (resume) add(DetailAction("restart", "Start over", ActionGlyph.Restart) { onPlay(false) })
                                add(DetailAction("list", if (movie.isFavourite) "Remove from My list" else "Add to My list", if (movie.isFavourite) ActionGlyph.Check else ActionGlyph.Plus) {
                                    app.scope.launch { app.db.write { it.toggleMovieFavourite(movieId) }; change() }
                                })
                                add(DetailAction("watched", if (movie.watched) "Mark as unwatched" else "Mark as watched", if (movie.watched) ActionGlyph.Unwatched else ActionGlyph.Watched) {
                                    app.scope.launch { app.db.write { it.setWatched("movie", listOf(movieId), !movie.watched) }; change() }
                                })
                                if (versions.isNotEmpty()) add(DetailAction("versions", "Other versions (${versions.size})", ActionGlyph.Versions) { choosingVersion = true })
                                if (resume) add(DetailAction("remove", "Remove from Continue watching", ActionGlyph.Cross) {
                                    app.scope.launch { app.db.write { it.removeMovieFromHistory(movieId) }; app.sync.notifyLocalChange(); app.bump(); onBack() }
                                })
                            },
                            primaryFocus = primaryFocus,
                            hintBeside = true,
                        )
                    }
                }
            }
            if (loaded.moreLike.isNotEmpty()) item(key = "more") {
                PosterRow(
                    "More like this", loaded.moreLike, { onOpenRelated(it.id, it.name) },
                    Modifier.fillMaxWidth().padding(start = 44.dp, top = 28.dp, bottom = 60.dp).onFocusChanged { if (it.hasFocus) scope.launch { list.animateScrollToItem(1) } },
                )
            }
        }
        }
        BackArrow(onBack, Modifier.padding(start = 24.dp, top = 44.dp))
        if (choosingVersion) {
            OptionsSheet(
                title = "Other versions of ${parts.title}",
                options = versions.map { SheetOption(it.id, versionLabel(it)) },
                onChoose = { id -> versions.firstOrNull { it.id == id }?.let { onOpenVersion(it.id, it.name) } },
                onClose = { choosingVersion = false },
            )
        }
    }
}
