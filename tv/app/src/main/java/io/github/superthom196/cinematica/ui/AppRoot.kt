package io.github.superthom196.cinematica.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.superthom196.cinematica.AppViewModel
import io.github.superthom196.cinematica.Phase
import io.github.superthom196.cinematica.session.LinkState
import io.github.superthom196.cinematica.session.isServerLost

@Composable
fun AppRoot(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val link by vm.linkState.collectAsStateWithLifecycle()
    val playJob by vm.play.job.collectAsStateWithLifecycle()
    val netState by vm.net.state.collectAsStateWithLifecycle()
    val autoNext by vm.autoNext.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? Activity

    val goBack: () -> Unit = goBack@{
        // The lock screen has nowhere to go but out.
        if (ui.locked) { activity?.finish(); return@goBack }
        // Each screen that has somewhere of its own to go handles Back itself (the grid scrolls to
        // the top, the detail screen cancels a buffering job); this is the fallback beneath them.
        when (ui.phase) {
            is Phase.Settings -> vm.back()
            is Phase.Search -> { vm.search.cancel(); vm.toLibrary() }
            is Phase.Detail -> vm.backFromDetail()
            is Phase.Player -> vm.stopPlayback()
            // Reached from Settings rather than from a cold start: there is a library behind it.
            is Phase.Connect -> if (ui.health != null) vm.toLibrary() else activity?.finish()
            // Nowhere else to go until setup is done elsewhere, same as the top of the library.
            is Phase.SetupRequired -> activity?.finish()
            // Back at the top of the library leaves the app, as it does in every TV launcher.
            else -> activity?.finish()
        }
    }
    BackHandler { goBack() }

    // The server has stopped answering: the screen goes under a popup that reconnects by itself (see
    // ReconnectPopup). Not over the player, which may still be playing what it has buffered, nor over
    // the connect screens, which are about the server already.
    val serverLost = isServerLost(link) && ui.phase !is Phase.Player && ui.phase !is Phase.Connecting &&
        ui.phase !is Phase.Connect

    Box(Modifier.fillMaxSize().background(CinematicaColors.Background)) {
        // Locked: the keypad and nothing else. No screen beneath it to take focus, no bars, no
        // toasts — the library goes on loading behind it and is there the moment the PIN is right.
        if (ui.locked) {
            PinScreen(vm, ui)
            return@Box
        }
        // Blurred under the reconnecting popup (Android 12 and later; before that the popup's dimming alone).
        Box(Modifier.fillMaxSize().then(if (serverLost) Modifier.blur(14.dp) else Modifier)) {
            when (val phase = ui.phase) {
                Phase.Connecting -> LoadingScreen(ui)
                is Phase.Connect -> ConnectScreen(vm, ui)
                Phase.Library -> LibraryScreen(vm, ui)
                is Phase.SetupRequired -> SetupRequiredScreen(phase.address)
                Phase.Search -> SearchScreen(vm)
                is Phase.Detail -> DetailScreen(vm, ui, phase.movie)
                Phase.Settings -> SettingsScreen(vm, ui)
                Phase.Player -> PlayerScreen(vm)
            }
        }
        if (serverLost) {
            ReconnectPopup(ui.host, (link as LinkState.Retrying).err, onChangeAddress = { vm.editServer() }, onBack = goBack)
        }
        // Everything else down here is transient by design: a film being prepared, and toasts.
        // No connection status, no now-playing line.
        playJob?.takeIf { ui.phase !is Phase.Player }?.let { job ->
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(CinematicaColors.Surface)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProgressBar(job.pct, Modifier.width(280.dp), height = 5.dp)
                HSpace(16.dp)
                Text(
                    job.msg.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CinematicaColors.Text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // A toast must never paint over the film.
        ui.toast?.takeIf { ui.phase !is Phase.Player }?.let { toast ->
            // Plain (non-focusable) box: a toast must never join the D-pad focus order.
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .background(if (toast.isError) CinematicaColors.Danger else CinematicaColors.SurfaceHigh, RoundedCornerShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(toast.text, style = MaterialTheme.typography.bodyMedium, color = CinematicaColors.Text)
            }
        }
        // After an episode, over the series page it came from: the countdown to the next one.
        autoNext?.let { AutoNextDialog(it, onPlayNow = vm::playAutoNextNow, onCancel = vm::cancelAutoNext) }
        // Calibration saturates the link: anything started while it runs would stall and look
        // broken, so it covers everything until the server says it is done.
        if (netState.overlay) CalibrationOverlay(netState.net)
    }
}

/**
 * "The server is gone": nothing this app does works until it answers, so the screen goes under this
 * popup rather than letting the remote press buttons that would only fail. It keeps no button for
 * retrying: the heartbeat goes on asking, the popup goes by itself on the first answer, and whatever
 * failed meanwhile is asked for again (AppViewModel.serverBack). A dialog window, so the remote's
 * focus stays in it, and goes back to where it was on the screen beneath when it closes.
 */
@Composable
private fun ReconnectPopup(host: String, err: String, onChangeAddress: () -> Unit, onBack: () -> Unit) {
    val change = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { change.requestFocus() } }
    TvDialog(onDismiss = onBack, width = 460.dp) { armed ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Reconnecting to the server", style = MaterialTheme.typography.titleLarge)
            VSpace(14.dp)
            IndeterminateBar(Modifier.fillMaxWidth(), height = 4.dp)
            VSpace(12.dp)
            Text(
                "$host — $err",
                style = MaterialTheme.typography.bodyMedium,
                color = CinematicaColors.Muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            VSpace(16.dp)
            PillButton(
                "Change address",
                onClick = { if (armed()) onChangeAddress() },
                dense = true,
                modifier = Modifier.focusRequester(change),
            )
        }
    }
}

/** The whole screen, while the server measures the link. Indeterminate until it can count streams. */
@Composable
private fun CalibrationOverlay(net: io.github.superthom196.cinematica.api.NetCheck?) {
    val want = net?.cal_want ?: 0
    val done = net?.cal_done ?: 0
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(Color(0xE6000000))
            .focusRequester(focusRequester).focusable()
            // Plain Box beneath still owns focus, so the D-pad would drive the hidden screen
            // unless every key but Back (which must still be able to leave the app) is eaten here.
            .onPreviewKeyEvent { it.key != Key.Back },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(520.dp).background(CinematicaColors.Surface, RoundedCornerShape(16.dp)).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Calibrating internet connection", style = MaterialTheme.typography.titleLarge)
            VSpace(16.dp)
            if (want > 0) {
                ProgressBar(done * 100.0 / want, Modifier.fillMaxWidth(), height = 5.dp)
                VSpace(10.dp)
                Text("$done of $want streams measured", style = MaterialTheme.typography.bodyMedium, color = CinematicaColors.Muted)
            } else {
                IndeterminateBar(Modifier.fillMaxWidth(), height = 5.dp)
                VSpace(10.dp)
                Text("Testing connection speed", style = MaterialTheme.typography.bodyMedium, color = CinematicaColors.Muted)
            }
        }
    }
}
