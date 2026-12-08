package com.evcalex.testcard.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.tv.platform.UpdatePhase
import com.evcalex.testcard.core.db.HOME_FOCUS_DAYS
import com.evcalex.testcard.core.db.HomeFocus
import com.evcalex.testcard.core.db.one
import com.evcalex.testcard.core.db.resolveHomeFocus
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.core.text.plainReason
import com.evcalex.testcard.tv.AppController
import com.evcalex.testcard.tv.ui.components.AppButton
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.Focusable
import com.evcalex.testcard.tv.ui.components.MenuRow
import com.evcalex.testcard.tv.ui.components.Modal
import com.evcalex.testcard.tv.ui.components.trapFocus
import com.evcalex.testcard.tv.ui.profiles.ProfileSettings
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext



/** "just now", "5 min ago", "3 hours ago", "2 days ago". */
internal fun ago(at: Long, now: Long = nowMs()): String {
    val minutes = Math.max(0L, Math.round((now - at) / 60000.0))
    if (minutes < 1) return "just now"
    if (minutes < 60) return "$minutes min ago"
    val hours = Math.round(minutes / 60.0)
    if (hours < 24) return "$hours ${if (hours == 1L) "hour" else "hours"} ago"
    val days = Math.round(hours / 24.0)
    return "$days ${if (days == 1L) "day" else "days"} ago"
}

internal enum class Pane(val label: String) { Sources("Sources"), Home("Home"), Hidden("Hidden"), Profiles("Profiles"), Captions("Captions"), Account("Account and updates") }

/**
 * The Settings tab, as on Apple TV: one list of settings, each row saying what it is set to now. OK opens the setting as a page
 * of its own; Back comes back to the row it was opened from. Only the open page is built, and only the list has the remote
 * while it shows, so moving down the list loads nothing and focus never has two columns to choose between.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(app: AppController) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Pane?>(null) }
    var last by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Pane.Sources) }
    val rows = remember { Pane.entries.associateWith { FocusRequester() } }
    val page = remember { FocusRequester() }
    // Set by Back from a page, so the list takes the remote then (and not when the tab is merely shown from the nav bar).
    var returning by remember { mutableStateOf(false) }
    com.evcalex.testcard.tv.ui.sections.BackTo(open != null) { open = null; returning = true }
    val shown = open
    if (shown == null) {
        // Back from a page: the remote lands on the row it was opened from.
        LaunchedEffect(returning) {
            if (!returning) return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { }
            runCatching { rows.getValue(last).requestFocus() }
            returning = false
        }
        val summaries = settingsSummaries(app)
        // Down from the nav bar goes to the last row used, not the nearest one.
        Column(
            Modifier.fillMaxSize().padding(start = 120.dp, end = 120.dp, top = 140.dp).focusProperties { enter = { rows.getValue(last) } }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppText("Settings", 44, Palette.foreground, FontWeight.Bold, modifier = Modifier.padding(start = 28.dp, bottom = 18.dp))
            for (entry in Pane.entries) SettingRow(entry.label, summaries[entry].orEmpty(), { last = entry; open = entry }, rows.getValue(entry), onFocused = { last = entry })
        }
    } else {
        // A page of its own: the remote goes straight to its first control.
        LaunchedEffect(shown) { androidx.compose.runtime.withFrameNanos { }; runCatching { page.requestFocus() } }
        Box(Modifier.fillMaxSize().padding(start = 92.dp, top = 112.dp).focusRequester(page).focusGroup()) {
            when (shown) {
                Pane.Sources -> SourcesPane(app)
                Pane.Home -> HomePane(app)
                Pane.Hidden -> HiddenPane(app)
                Pane.Profiles -> ProfileSettings(app)
                Pane.Captions -> CaptionsPane(app)
                Pane.Account -> AccountPane(app)
            }
        }
    }
}

/** One row of the Settings list: the setting on the left, what it is set to on the right, and an arrow saying OK opens it. */
@Composable
private fun SettingRow(label: String, summary: String, onOpen: () -> Unit, requester: FocusRequester, onFocused: () -> Unit) {
    Focusable(
        onOpen, Modifier.fillMaxWidth().height(88.dp), RoundedCornerShape(18.dp),
        onFocusChange = { if (it) onFocused() }, focusRequester = requester, ring = false,
        background = Palette.raised, focusedBackground = Palette.foreground, contentAlignment = Alignment.CenterStart,
    ) { focused ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            AppText(label, 30, if (focused) Palette.background else Palette.foreground, FontWeight.Medium, maxLines = 1)
            AppText(summary, 24, if (focused) Palette.background.copy(alpha = 0.7f) else Palette.muted, modifier = Modifier.weight(1f), maxLines = 1, align = androidx.compose.ui.text.style.TextAlign.End)
            com.evcalex.testcard.tv.ui.components.GlyphIcon(com.evcalex.testcard.tv.ui.components.Glyph.Back, if (focused) Palette.background else Palette.faint, 26.dp, Modifier.graphicsLayer { rotationZ = 180f })
        }
    }
}

/** What each setting is set to now, in a few words, from what the app already holds (only Hidden reads the database). */
@Composable
private fun settingsSummaries(app: AppController): Map<Pane, String> {
    val hidden by androidx.compose.runtime.produceState<Pair<Long, Long>?>(null, app.version) {
        value = app.db.read { c -> c.one("SELECT (SELECT COUNT(*) FROM hidden_categories), (SELECT COUNT(*) FROM hidden_channels)") { it.getLong(0) to it.getLong(1) } }
    }
    val sources = app.sources
    val sourcesLine = when {
        sources.isEmpty() -> "None yet"
        sources.any { it.refreshing } -> "Updating..."
        sources.any { it.failures.isNotEmpty() } -> "${sources.size} ${if (sources.size == 1) "source" else "sources"} · one needs a look"
        else -> "${sources.size} ${if (sources.size == 1) "source" else "sources"}" + (sources.mapNotNull { it.lastRefreshedAt }.maxOrNull()?.let { " · updated ${ago(it)}" } ?: "")
    }
    fun plural(n: Long, one: String) = "$n $one${if (n == 1L) "" else "s"}"
    val hiddenLine = hidden?.let { (categories, channels) ->
        listOfNotNull(if (categories > 0) plural(categories, "category").replace("categorys", "categories") else null, if (channels > 0) plural(channels, "channel") else null).joinToString(", ").ifEmpty { "Nothing hidden" }
    } ?: ""
    val status = app.status
    val account = status.email ?: if (app.localMode) "This TV only" else "Signed out"
    return mapOf(
        Pane.Sources to sourcesLine,
        Pane.Home to app.homeFocus.label,
        Pane.Hidden to hiddenLine,
        Pane.Profiles to if (app.profiles.size > 1) "${app.profile.name} · ${app.profiles.size} profiles" else app.profile.name,
        Pane.Captions to if (app.captions.always) "On for films and episodes" else "Off",
        Pane.Account to account + if (app.updates.available != null) " · update available" else "",
    )
}

@Composable
internal fun PaneColumn(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 44.dp, top = 40.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) { content() }
}

/** A lower-key button for a row of controls that isn't the page's main action: smaller than the standard button. */
@Composable
internal fun SmallButton(label: String, onClick: () -> Unit, primary: Boolean = false, muted: Boolean = false, enabled: Boolean = true, dimmed: Boolean = false) {
    Focusable(
        onClick, Modifier.alpha(if (enabled && !dimmed) 1f else 0.5f), CircleShape, enabled = enabled, ring = !muted,
        background = if (primary) Palette.accent else if (muted) Color.Transparent else Palette.card,
        focusedBackground = if (muted) Color(0x1AF0745C) else if (primary) Palette.accent else Palette.card,
    ) { focused ->
        Box(Modifier.then(if (muted) Modifier.border(2.dp, if (focused) Palette.fault else Palette.border, CircleShape) else Modifier).padding(horizontal = 26.dp, vertical = 14.dp)) {
            AppText(label, 22, if (primary) Palette.accentInk else if (muted) Palette.muted else Palette.foreground, FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun Card(modifier: Modifier = Modifier, failed: Boolean = false, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().background(Palette.raised, RoundedCornerShape(16.dp)).border(1.dp, if (failed) Color(0x59F0745C) else Palette.border, RoundedCornerShape(16.dp)).padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

// ---- Sources

// ---- The source form

@Composable
internal fun Chip(label: String, on: Boolean, onClick: () -> Unit, focusRequester: FocusRequester? = null) {
    Focusable(
        onClick, shape = CircleShape, focusRequester = focusRequester, ring = false,
        background = if (on) Palette.accentSoft else Color.Transparent, focusedBackground = Palette.foreground, contentAlignment = Alignment.Center,
    ) { focused ->
        Box(Modifier.border(2.dp, if (focused) Palette.foreground else if (on) Palette.accent else Palette.border, CircleShape).padding(horizontal = 28.dp, vertical = 14.dp)) {
            AppText(label, 24, if (focused) Palette.background else if (on) Palette.foreground else Palette.muted, FontWeight.Medium, maxLines = 1)
        }
    }
}

// ---- Home

/** What Home leads with (native TV only): live TV, films and series, or whichever this profile watches more. */
@Composable
internal fun HomePane(app: AppController) {
    val chosen = app.homeFocus
    // What Automatic comes to right now, so the choice says what it will do.
    val resolved by androidx.compose.runtime.produceState<HomeFocus?>(null, chosen, app.version) { value = app.db.read { it.resolveHomeFocus(chosen) } }
    PaneColumn {
        AppText("Home", 40, Palette.foreground, FontWeight.Bold)
        AppText("Choose what Home shows first. Live TV and films and series are always there; this sets the order.", 24, Palette.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (focus in HomeFocus.entries) Chip(focus.label, chosen == focus, { app.changeHomeFocus(focus) })
        }
        val line = when (chosen) {
            HomeFocus.Auto -> "Automatic leads with what you have watched more in the last $HOME_FOCUS_DAYS days, and with live TV when it's even. " +
                (resolved?.let { "Right now that's ${if (it == HomeFocus.Live) "live TV" else "films and series"}." } ?: "")
            HomeFocus.Live -> "Your recent and favourite channels first, then what's on now in Entertainment, Sports and News, then films and series."
            HomeFocus.Watch -> "Continue watching, My list and what's new first, then your channels."
        }
        AppText(line, 22, Palette.faint, modifier = Modifier.width(1000.dp))
    }
}

// ---- Hidden

// ---- Captions

// ---- Account and updates

/** Who this TV is signed in as, syncing, and the app's version and updates. */
@Composable
internal fun AccountPane(app: AppController) {
    val scope = rememberCoroutineScope()
    var confirmingSignOut by remember { mutableStateOf(false) }
    val status = app.status
    val context = androidx.compose.ui.platform.LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0" }
    PaneColumn {
        AppText("Account and updates", 40, Palette.foreground, FontWeight.Bold)
        Card {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AppText(status.email ?: if (app.localMode) "No account: your sources are on this TV only" else "Signed out", 26, Palette.foreground, FontWeight.Medium, maxLines = 2)
                status.lastSyncedAt?.let { AppText("✓ Synced ${ago(it)}", 22, Palette.faint) }
            }
            if (app.localMode && status.account != com.evcalex.testcard.core.sync.SyncAccount.SignedIn) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallButton("Sign in or create an account", { app.leaveLocalMode() }, primary = true)
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallButton("Sync now", { scope.launch { withContext(Dispatchers.Default) { app.sync.triggerNow() } } })
                SmallButton("Sign out", { confirmingSignOut = true })
            }
        }
        Card {
            AppText("Live TV: switch to another feed when a channel buffers", 24, Palette.muted, modifier = Modifier.weight(1f))
            SmallButton(if (app.switchOnBuffering) "On" else "Off", { app.changeSwitchOnBuffering(!app.switchOnBuffering) })
        }
        val update = app.updates
        Card {
            val line = when {
                update.phase == UpdatePhase.Error && update.error != null -> "Couldn't ${if (update.available != null) "update" else "check for updates"}. ${plainReason(update.error!!, "the update server")}"
                update.phase == UpdatePhase.Downloading -> "Downloading ${Math.round(update.progress * 100)}%"
                update.phase == UpdatePhase.Checking -> "Checking for updates..."
                update.available != null -> "Version ${update.available!!.versionName} is available."
                update.checked -> "You are up to date."
                else -> "Not checked yet."
            }
            AppText("Testcard $version  ·  $line", 24, if (update.phase == UpdatePhase.Error) Palette.fault else Palette.muted, modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallButton("Check automatically: ${if (update.auto) "On" else "Off"}", { update.changeAuto(!update.auto) })
                SmallButton(
                    if (update.available != null) "Update now" else "Check for updates", { if (update.available != null) update.showPrompt() else update.check() },
                    // Dimmed while busy, not disabled: a disabled button gives up the remote's focus, which then jumped to the nav bar's search.
                    // The updater ignores a press while it is already working.
                    primary = update.available != null, dimmed = update.phase == UpdatePhase.Downloading || update.phase == UpdatePhase.Checking || update.phase == UpdatePhase.Installing,
                )
            }
        }
    }
    if (confirmingSignOut) {
        val stay = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { stay.requestFocus() } }
        Modal({ confirmingSignOut = false }) {
            Box(Modifier.fillMaxSize().background(Color(0xCC05080B)), contentAlignment = Alignment.Center) {
                Column(Modifier.width(760.dp).trapFocus().background(Palette.raised, RoundedCornerShape(18.dp)).border(1.dp, Palette.border, RoundedCornerShape(18.dp)).padding(40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    AppText("Sign out?", 36, Palette.foreground, FontWeight.SemiBold)
                    AppText("Syncing stops on this TV until you sign in again. You will need your account password.", 22, Palette.muted)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End)) {
                        AppButton("Stay signed in", { confirmingSignOut = false }, primary = true, focusRequester = stay)
                        AppButton("Sign out", { confirmingSignOut = false; scope.launch { withContext(Dispatchers.Default) { app.signOut() } } })
                    }
                }
            }
        }
    }
}
