package com.craftforge.app.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.util.TweakTrial
import kotlinx.coroutines.delay

private const val TICK_MS = 100L

/** Запит, чи залишити ризиковану зміну. Видно на всіх екранах, доки триває випробування. */
@Composable
fun TrialBanner(pending: TweakTrial.Pending?, onKeep: () -> Unit, onRevert: () -> Unit) {
    // Під час зникнення показуємо останній стан, а не порожню картку.
    val shown = remember { arrayOfNulls<TweakTrial.Pending>(1) }
    if (pending != null) shown[0] = pending
    AnimatedVisibility(pending != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        shown[0]?.let { TrialCard(it, onKeep, onRevert) }
    }
}

@Composable
private fun TrialCard(pending: TweakTrial.Pending, onKeep: () -> Unit, onRevert: () -> Unit) {
    var leftMs by remember(pending.id) { mutableLongStateOf(pending.durationMs) }
    LaunchedEffect(pending.id) {
        do {
            leftMs = (pending.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            delay(TICK_MS)
        } while (leftMs > 0L)
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            LinearProgressIndicator(
                progress = { leftMs.toFloat() / pending.durationMs },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                drawStopIndicator = {}
            )
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                val spacing = Arrangement.spacedBy(8.dp)
                if (maxWidth < 420.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                    Column(verticalArrangement = spacing) {
                        TrialMessage(leftMs)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) {
                            TrialActions(onKeep, onRevert, Modifier.weight(1f))
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) {
                        TrialMessage(leftMs, Modifier.weight(1f))
                        TrialActions(onKeep, onRevert)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrialMessage(leftMs: Long, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            stringResource(R.string.trial_question),
            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            style = MaterialTheme.typography.titleSmall
        )
        Text(stringResource(R.string.trial_countdown, (leftMs + 999) / 1000), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TrialActions(onKeep: () -> Unit, onRevert: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onRevert, modifier = modifier) { Text(stringResource(R.string.trial_revert)) }
    Button(onClick = onKeep, shapes = ButtonDefaults.shapes(), modifier = modifier) { Text(stringResource(R.string.trial_keep)) }
}
