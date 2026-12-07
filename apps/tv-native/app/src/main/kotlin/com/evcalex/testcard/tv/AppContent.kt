package com.evcalex.testcard.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.core.playback.PlayItem
import com.evcalex.testcard.core.playback.PlayKind
import com.evcalex.testcard.tv.ui.detail.MovieDetailScreen
import com.evcalex.testcard.tv.ui.player.MultiViewScreen
import com.evcalex.testcard.tv.ui.player.PlayerScreen
import com.evcalex.testcard.tv.ui.detail.SeriesDetailScreen
import com.evcalex.testcard.tv.ui.search.SearchScreen
import com.evcalex.testcard.tv.ui.settings.SettingsScreen
import com.evcalex.testcard.tv.ui.settings.SourceFormDialog
import com.evcalex.testcard.tv.ui.settings.UpdatePrompt
import com.evcalex.testcard.tv.ui.sections.*
import com.evcalex.testcard.tv.ui.shell.Route
import com.evcalex.testcard.tv.ui.shell.Section
import com.evcalex.testcard.tv.ui.shell.ShellContent
import com.evcalex.testcard.tv.ui.theme.Palette

/** How many title pages Back steps through before it reaches the shell. */
internal const val MAX_PAGE_HISTORY = 8

/** The title page [route], with the history behind it cut to [MAX_PAGE_HISTORY] pages so a long browse does not mean a long way back. */
internal fun trimmed(route: Route, depth: Int = 1): Route = when {
    depth > MAX_PAGE_HISTORY -> Route.Shell
    route is Route.Movie -> Route.Movie(route.id, route.title, trimmed(route.back, depth + 1))
    route is Route.Series -> Route.Series(route.id, route.title, trimmed(route.back, depth + 1))
    else -> route
}

/** Wires every screen into the shell. */
fun appContent(app: AppController) = ShellContent(
    section = { section, ctx ->
        when (section) {
            Section.Home -> StartSection(ctx)
            Section.Live -> LiveSection(ctx)
            Section.Movies -> MoviesSection(ctx)
            Section.Series -> SeriesSection(ctx)
            Section.Search -> SearchScreen(ctx.app, ctx.sourceId, ctx.openKeyboard, ctx.actions, ctx.active)
            Section.Settings -> SettingsScreen(ctx.app)
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppText(section.label, 40, Palette.muted) }
        }
    },
    overlay = { route, _, setRoute, controller ->
        when (route) {
            is Route.Movie -> MovieDetailScreen(
                controller, route.id,
                onPlay = { resume -> setRoute(Route.Play(PlayItem(PlayKind.Movie, route.id, route.title), null, null, resume, route)) },
                onBack = { setRoute(route.back) },
                // Another copy of the same film takes this one's place; a different film from More like this stacks on it, so Back returns here.
                onOpenVersion = { id, title -> setRoute(Route.Movie(id, title, route.back)) },
                onOpenRelated = { id, title -> setRoute(Route.Movie(id, title, trimmed(route))) },
            )
            is Route.Series -> SeriesDetailScreen(
                controller, route.id, route.title,
                onPlayEpisode = { episodeId, title, resume -> setRoute(Route.Play(PlayItem(PlayKind.Episode, episodeId, title), route.id, null, resume, route)) },
                sourceForm = { id, close -> SourceFormDialog(controller, id, close) },
                onBack = { setRoute(route.back) },
                onOpenVersion = { id, title -> setRoute(Route.Series(id, title, route.back)) },
                onOpenRelated = { id, title -> setRoute(Route.Series(id, title, trimmed(route))) },
            )
            is Route.Play -> PlayerScreen(
                controller, route.item, route.seriesId, route.resume, route.channels,
                onZap = { channel -> setRoute(Route.Play(channel, null, route.channels, false, route.returnTo)) },
                onMultiView = if (route.item.kind == PlayKind.Channel) ({ controller.startMultiFrom(route.item); setRoute(Route.Multi) }) else null,
                onNextEpisode = { episode -> setRoute(Route.Play(episode, route.seriesId, null, false, route.returnTo)) },
                onExit = { setRoute(route.returnTo) },
                sourceForm = { id, close -> SourceFormDialog(controller, id, close) },
            )
            Route.Multi -> MultiViewScreen(controller, onExit = { controller.multiQueue.clear(); setRoute(Route.Shell) }, onFullScreen = { item, channels -> setRoute(Route.Play(item, null, channels, false, Route.Multi)) })
            else -> {}
        }
    },
    updatePrompt = { UpdatePrompt(app.updates) },
)
