@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.evcalex.testcard.tv.ui.shell

import androidx.compose.foundation.focusGroup
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.core.playback.PlayItem
import com.evcalex.testcard.core.playback.PlayKind
import com.evcalex.testcard.core.playback.SLEEP_WARNING_MS
import com.evcalex.testcard.core.sync.SyncAccount
import com.evcalex.testcard.tv.AppController
import com.evcalex.testcard.core.db.CategoryKind
import com.evcalex.testcard.tv.ui.browse.openCategoryNext
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.sections.BROWSE
import com.evcalex.testcard.tv.ui.components.AvatarDisc
import com.evcalex.testcard.tv.ui.components.Glyph
import com.evcalex.testcard.tv.ui.components.NavTab
import com.evcalex.testcard.tv.ui.components.SetupOverlay
import com.evcalex.testcard.tv.ui.components.SourcePicker
import com.evcalex.testcard.tv.ui.components.Toast
import com.evcalex.testcard.tv.ui.components.trapFocus
import com.evcalex.testcard.tv.ui.profiles.ProfileOffer
import com.evcalex.testcard.tv.ui.profiles.WhoIsWatching
import com.evcalex.testcard.tv.ui.signin.SignInScreen
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.delay

enum class Section(val label: String) { Home("Home"), Live("Live TV"), Sports("Sports"), Movies("Movies"), Series("Series"), Search("Search"), Settings("Settings") }

/** Where the app is: the shell (Home and its sections), a detail page over it, or the player over everything. */
sealed interface Route {
    data object Shell : Route
    /** [back] is where Back goes: the shell, or the title page "More like this" was opened from. */
    class Series(val id: String, val title: String, val back: Route = Shell) : Route
    class Movie(val id: String, val title: String, val back: Route = Shell) : Route
    class Play(val item: PlayItem, val seriesId: String?, val channels: List<PlayItem>?, val resume: Boolean, val returnTo: Route) : Route
    /** Several live channels on one screen; the channels are in [AppController.multiQueue]. */
    data object Multi : Route
}

/** What a section can ask the shell to do. */
class ShellActions(
    val openMovie: (id: String, title: String) -> Unit,
    val openSeries: (id: String, title: String) -> Unit,
    val playMovie: (id: String, title: String, resume: Boolean) -> Unit,
    val playEpisode: (episodeId: String, title: String, resume: Boolean, seriesId: String) -> Unit,
    val playChannel: (channelId: String, title: String, zap: List<Pair<String, String>>) -> Unit,
    /** Opens Multi view on the channels picked for it. */
    val openMulti: () -> Unit,
    /** Opens a category's own list: [kind] is the pin's kind ("live", "movies", "series"), [categoryId] the local category id. */
    val openCategory: (kind: String, categoryId: String) -> Unit,
)

/** Everything a section needs from the shell: the source it is scoped to, whether it is the one showing, and the actions. */
class SectionContext(
    val app: AppController,
    val sourceId: String?,
    val active: Boolean,
    /** Bumped when Back sends the remote up to the nav bar: a landing page starts again from its top. */
    val backToTop: Int,
    val actions: ShellActions,
    /** Names for each source, when posters of more than one should say which they come from; else null. */
    val sourceNames: Map<String, String>?,
    /** Gives the shell the page's own Back: Browse and Guide use it for "Browse all" and the guide grid. */
    val browsing: Browsing,
    /** Bumped each time Search is chosen in the nav bar: the keyboard opens, ready to type. */
    val openKeyboard: Int = 0,
    /** Puts the remote on the open section's tab in the nav bar (Up from a page's top edge). */
    val focusNav: () -> Unit = {},
    /** A category the viewer asked to be taken to (Live TV opens its list); [consumeGoTo] says it has been done. */
    val goToCategory: String? = null,
    val consumeGoTo: () -> Unit = {},
    /** Goes up by one each time the player (or a page over the sections) closes and this section is under the remote again. */
    val uncovered: Int = 0,
)

/** Movies, Series and Live open on a landing page of rows; "Browse all" swaps it for the full category list. */
class Browsing(val mode: String?, val set: (String?) -> Unit)

/** A second back press within this long leaves the app. */
private const val EXIT_WINDOW_MS = 2500L

/** The sections kept built once visited; Search and Settings are cheap and start afresh each time. */
private val KEPT = setOf(Section.Home, Section.Live, Section.Sports, Section.Movies, Section.Series)


private val SECTIONS = listOf(Section.Home, Section.Live, Section.Sports, Section.Movies, Section.Series)

/**
 * The frame every screen plugs into (`App.tsx`): sign-in when signed out, the profile chooser, then the nav bar with its
 * sections. Detail pages and the player cover the shell rather than replace it, so Back returns to the same place.
 */
@Composable
fun Shell(app: AppController, update: UpdateState, content: ShellContent, exit: () -> Unit) {
    if (!app.ready) { Box(Modifier.fillMaxSize().background(Palette.background), contentAlignment = Alignment.Center) { AppText("testcard", 40, Palette.foreground, FontWeight.SemiBold) }; return }
    val status = app.status
    // Signed out (or the session ended): only the sign-in screen makes sense.
    if (status.account != SyncAccount.SignedIn && !app.localMode) { SignInScreen(app); return }

    val sources = app.sources
    val pickedSource = app.sourcePick
    // The source every page shows: all of them, or one. One setting for the whole app, kept across launches, and treated as All if that source is later removed.
    val sourceId = pickedSource?.takeIf { id -> sources.any { it.id == id } }
    var picking by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(Section.Home) }
    var route by remember { mutableStateOf<Route>(Route.Shell) }
    var browsing by remember { mutableStateOf<String?>(null) }
    var backToTop by remember { mutableIntStateOf(0) }
    var searchPing by remember { mutableIntStateOf(0) }
    var exitHint by remember { mutableStateOf(false) }
    var goTo by remember { mutableStateOf<String?>(null) }
    var lastBack by remember { mutableStateOf(0L) }
    // "Who's watching?": on launch when there is more than one profile, and from the profile button in the nav bar.
    var choosing by remember { mutableStateOf<String?>(if (app.profiles.size > 1) "launch" else null) }
    // Only an account created on this TV is offered a profile, once. Signing in to an existing account never is: its profiles are
    // still on their way when the sign-in finishes, so "no profiles yet" would be a guess.
    LaunchedEffect(app.profileOfferPending, app.profiles.size) {
        if (app.profileOfferPending && choosing == null) {
            if (app.profiles.size == 1) choosing = "offer" else app.answerProfileOffer()
        }
    }
    val holder = rememberSaveableStateHolder()
    // The main sections visited so far, kept built (see where they are drawn); another profile starts them afresh.
    val kept = remember(app.profile.id) { mutableStateListOf<Section>() }
    val backOwner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
    // Where a section that is not showing registers its Back handlers: nothing ever presses Back there.
    val parkedBack = remember(backOwner) {
        object : OnBackPressedDispatcherOwner {
            override val onBackPressedDispatcher = OnBackPressedDispatcher()
            override val lifecycle get() = backOwner.lifecycle
        }
    }

    val sourceNames = remember(sourceId, sources) {
        if (sourceId == null && sources.count { it.movies + it.series > 0 } > 1) sources.associate { it.id to it.name } else null
    }

    if (choosing == "offer") {
        ProfileOffer(onCreate = { app.answerProfileOffer(); choosing = "create" }, onSkip = { app.answerProfileOffer(); choosing = null })
        return
    }
    if (choosing != null) {
        WhoIsWatching(
            app,
            onDone = { choosing = null; route = Route.Shell; section = Section.Home; browsing = null },
            onCancel = if (choosing == "switch" || choosing == "create") ({ choosing = null }) else null,
            onExit = exit,
            startAdding = choosing == "create",
        )
        return
    }

    val setup = app.setup
    val settingUp = setup != null && route is Route.Shell
    val covered = route !is Route.Shell || settingUp
    val atRoot = route is Route.Shell && browsing == null

    // Each tab's focus handle, so Back can send focus to it; and whether the nav bar has focus at all.
    val tabFocus = remember { Section.entries.associateWith { FocusRequester() } }
    var navFocused by remember { mutableIntStateOf(0) }
    val onNavFocus = { focused: Boolean -> navFocused = (navFocused + if (focused) 1 else -1).coerceAtLeast(0) }

    // Back on a page goes up to the nav bar, onto the open section's tab, and the page starts again from its top, so the bar is
    // one press away however deep in the rows the viewer is. Back on the nav bar asks twice before leaving.
    BackHandler(enabled = atRoot && !settingUp && !picking) {
        if (navFocused == 0) {
            runCatching { tabFocus.getValue(section).requestFocus() }
            backToTop += 1
        } else if (nowMs() - lastBack < EXIT_WINDOW_MS) exit()
        else { lastBack = nowMs(); exitHint = true }
    }
    // The setup screen has no focusable parts; Back there also asks twice.
    BackHandler(enabled = settingUp) {
        if (nowMs() - lastBack < EXIT_WINDOW_MS) exit() else { lastBack = nowMs(); exitHint = true }
    }
    LaunchedEffect(exitHint) { if (exitHint) { delay(EXIT_WINDOW_MS); exitHint = false } }

    val actions = remember {
        ShellActions(
            openMovie = { id, title -> route = Route.Movie(id, title) },
            openSeries = { id, title -> route = Route.Series(id, title) },
            playMovie = { id, title, resume -> route = Route.Play(PlayItem(PlayKind.Movie, id, title), null, null, resume, Route.Shell) },
            playEpisode = { episodeId, title, resume, seriesId -> route = Route.Play(PlayItem(PlayKind.Episode, episodeId, title), seriesId, null, resume, Route.Shell) },
            playChannel = { id, title, zap -> route = Route.Play(PlayItem(PlayKind.Channel, id, title), null, zap.map { PlayItem(PlayKind.Channel, it.first, it.second) }, false, Route.Shell) },
            openMulti = { route = Route.Multi },
            openCategory = { kind, categoryId ->
                when (kind) {
                    CategoryKind.Live.wire -> { goTo = categoryId; section = Section.Live; browsing = null }
                    CategoryKind.Movies.wire -> { openCategoryNext("movies", categoryId); section = Section.Movies; browsing = BROWSE }
                    CategoryKind.Series.wire -> { openCategoryNext("series", categoryId); section = Section.Series; browsing = BROWSE }
                }
            },
        )
    }

    // The app sent to the back (Home pressed, another app opened): the player closes, back to where it was opened from, and the
    // guide's preview stops. Nothing may play, or keep a provider connection, unseen: a player left running behind the TV's
    // home screen reconnected on its own and was heard over the profile screen on the next launch.
    var inFront by remember { mutableStateOf(true) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    inFront = false
                    when (val current = route) {
                        is Route.Play -> route = current.returnTo
                        Route.Multi -> { app.multiQueue.clear(); route = Route.Shell }
                        else -> {}
                    }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> inFront = true
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Counts returns to the pages from the player (or a page over them), so the page can put the remote back where it was.
    var uncovered by remember { mutableIntStateOf(0) }
    var wasCovered by remember { mutableStateOf(false) }
    LaunchedEffect(route) {
        val nowCovered = route !is Route.Shell
        if (wasCovered && !nowCovered) uncovered += 1
        wasCovered = nowCovered
    }

    Box(Modifier.fillMaxSize().background(Palette.background)) {
        // The shell stays composed under the player and the detail pages, so Back returns to the same scroll position and
        // highlighted poster; it takes no focus while covered. Nothing inside it can be reached either: when the player drops its
        // focus for a moment (changing channel), the next key would otherwise search the whole window and land on the page behind.
        Box(Modifier.fillMaxSize().then(if (covered) Modifier.focusProperties { canFocus = false; enter = { FocusRequester.Cancel } }.focusGroup() else Modifier)) {
            // The main sections stay built once visited, so going back to one is instant rather than building its rows and art
            // again (seconds on a Fire TV Stick). The others are laid out but not placed: nothing is drawn, the remote cannot
            // reach them, their Back handlers are parked, and they are told they are not showing, which pauses their work.
            if (section in KEPT && section !in kept) kept.add(section)
            val built = if (section in KEPT) kept.toList() else kept.toList() + section
            // One layout holds them and measures and places only the section showing; the others stay composed (their rows, art and
            // scroll kept) but are left out of layout altogether. Measuring them without placing them crashed Compose on a Fire TV,
            // twice, both times moving through Live TV: "Place was called on a node which was placed already" (a lazy list measured
            // while its parent was not placed).
            Layout(
                content = {
                    for (each in built) key(each) {
                    val shown = each == section
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides if (shown) backOwner else parkedBack) {
                            holder.SaveableStateProvider(each.name) {
                                content.section(
                                    each,
                                    SectionContext(
                                        app, sourceId, shown && !covered && inFront, backToTop, actions, sourceNames,
                                        if (shown) Browsing(browsing) { browsing = it } else Browsing(null) {}, searchPing,
                                        focusNav = { runCatching { tabFocus.getValue(each).requestFocus() } },
                                        goToCategory = if (shown) goTo else null, consumeGoTo = { goTo = null },
                                        uncovered = if (shown) uncovered else 0,
                                    ),
                                )
                            }
                        }
                    }
                }
                },
                modifier = Modifier.fillMaxSize(),
            ) { measurables, constraints ->
                val shown = measurables.getOrNull(built.indexOf(section))?.measure(constraints)
                layout(constraints.maxWidth, constraints.maxHeight) { shown?.place(0, 0) }
            }
            // The nav bar floats over the page so the Movies and Series art can run behind it.
            // The sections sit in one quiet capsule in the middle, as on the big streaming apps; the name on the left, the rest on the right.
            // Up from a page lands on that page's own tab, not whichever tab sits nearest above the control the remote was on.
            Box(Modifier.fillMaxWidth().padding(start = 64.dp, end = 44.dp, top = 28.dp, bottom = 12.dp).focusProperties { enter = { tabFocus.getValue(section) } }.focusGroup()) {
                Row(Modifier.align(Alignment.CenterStart)) {
                    AppText("test", 30, Palette.foreground, FontWeight.SemiBold, letterSpacing = -0.5f)
                    AppText("card", 30, Palette.accent, FontWeight.SemiBold, letterSpacing = -0.5f)
                }
                val pick = { target: Section -> section = target; browsing = null; if (target == Section.Search) searchPing += 1 }
                Row(
                    Modifier.align(Alignment.Center).background(Color(0x14FFFFFF), CircleShape).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    NavTab(section == Section.Search, { pick(Section.Search) }, glyph = Glyph.Search, focusRequester = tabFocus.getValue(Section.Search), onFocusChange = onNavFocus)
                    for (entry in SECTIONS) NavTab(section == entry, { pick(entry) }, label = entry.label, focusRequester = tabFocus.getValue(entry), onFocusChange = onNavFocus)
                }
                Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (app.syncing) AppText("Syncing…", 22, Palette.faint, modifier = Modifier.padding(end = 8.dp))
                    if (sources.size > 1 && section != Section.Settings) {
                        NavTab(picking, { picking = true }, label = sources.firstOrNull { it.id == sourceId }?.name ?: "All sources", chip = true, trailing = Glyph.ArrowDown, onFocusChange = onNavFocus)
                    }
                    if (app.profiles.size > 1) NavTab(false, { choosing = "switch" }, icon = { AvatarDisc(app.profile, 46.dp) }, onFocusChange = onNavFocus)
                    NavTab(section == Section.Settings, { pick(Section.Settings) }, glyph = Glyph.Settings, badge = update.available, focusRequester = tabFocus.getValue(Section.Settings), onFocusChange = onNavFocus)
                }
            }
            if (picking) {
                SourcePicker(sources.map { it.id to it.name }, sourceId, { app.pickSource(it); picking = false }, { picking = false })
            }
            // A new version is offered over the pages, never over the player or while a source loads.
            if (!covered) content.updatePrompt()
            if (exitHint && !settingUp) Toast("Press back again to exit", Modifier.align(Alignment.BottomCenter))
            // A refresh of sources already loaded: a small card in the corner, the pages carry on under it.
            val refresh = app.refreshProgress
            if (refresh != null && !covered) com.evcalex.testcard.tv.ui.components.RefreshCard(refresh, Modifier.align(Alignment.BottomEnd).padding(end = 44.dp, bottom = 36.dp))
        }
        when (val current = route) {
            Route.Shell -> {}
            // A group of its own, so the remote only moves between the page on top: the shell under it is composed too, and without this
            // Down from the page picks the nearest control of the shell behind it, which cannot be seen.
            is Route.Movie, is Route.Series, is Route.Play, Route.Multi -> Box(Modifier.fillMaxSize().trapFocus()) { content.overlay(current, actions, { route = it }, app) }
        }
        // First sync or a refresh: the shell stays composed but covered, so there is nothing to navigate to until it finishes.
        if (settingUp && setup != null) SetupOverlay(setup, if (exitHint) "Press back again to exit" else null)
        // A programme the viewer asked to be reminded of: over everything, the player too.
        val due = app.dueReminder
        if (due != null && !settingUp) ReminderCard(
            due,
            onWatch = {
                app.finishReminder()
                if (route == Route.Multi) app.multiQueue.clear()
                route = Route.Play(PlayItem(PlayKind.Channel, due.channelId, due.channelName), null, null, false, Route.Shell)
            },
            onDismiss = { app.finishReminder() },
        )
        // The sleep timer: a minute's warning over the picture, then the picture stops and the TV is left to go to sleep.
        val sleepAt = app.sleepAt
        if (sleepAt != null) {
            var sleepNow by remember { androidx.compose.runtime.mutableLongStateOf(nowMs()) }
            val watching = route is Route.Play || route == Route.Multi
            LaunchedEffect(sleepAt) {
                while (true) {
                    sleepNow = nowMs()
                    if (sleepNow >= sleepAt) {
                        app.cancelSleep()
                        if (route == Route.Multi) app.multiQueue.clear()
                        if (route is Route.Play || route == Route.Multi) route = Route.Shell
                        break
                    }
                    delay(1_000)
                }
            }
            if (watching && sleepNow >= sleepAt - SLEEP_WARNING_MS) SleepCard(sleepAt) { app.cancelSleep() }
        }
    }
}

/** What the update check says (see the updater in Phase 15): only whether to badge the settings tab. */
class UpdateState(val available: Boolean)

/** The parts of the shell that other packages provide, so the shell does not depend on every screen. */
class ShellContent(
    val section: @Composable (Section, SectionContext) -> Unit,
    val overlay: @Composable (Route, ShellActions, (Route) -> Unit, AppController) -> Unit,
    val updatePrompt: @Composable () -> Unit,
)
