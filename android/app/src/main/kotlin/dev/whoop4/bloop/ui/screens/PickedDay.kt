// Looking at an earlier day by tapping a chart bar on Recovery, Sleep or Strain.
package dev.whoop4.bloop.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * Which night a Sleep / Recovery screen shows: today unless one was tapped in its history list. Held with plain
 * `remember` (not saveable), so leaving the screen and coming back always starts at today again. Back returns to
 * today first.
 */
internal class PickedDay(val scroll: ScrollState, private val scope: kotlinx.coroutines.CoroutineScope) {
    var picked by mutableStateOf<LocalDate?>(null)
        private set
    val day: LocalDate get() = picked ?: LocalDate.now()
    val isToday: Boolean get() = picked == null

    fun open(date: LocalDate) {
        picked = if (date == LocalDate.now()) null else date
        scope.launch { scroll.animateScrollTo(0) }
    }

    fun backToToday() = open(LocalDate.now())

    @Composable
    fun Banner(dayLabel: Boolean = false) {
        val p = picked ?: return
        CardBox(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (dayLabel) p.format(DateTimeFormatter.ofPattern("EEEE d MMM"))
                        else "Night of " + p.minusDays(1).format(DateTimeFormatter.ofPattern("EEE d MMM")) + " → " + p.format(DateTimeFormatter.ofPattern("EEE d MMM")),
                        style = MaterialTheme.typography.titleMedium)
                    Text(if (dayLabel) "You're looking at an earlier day." else "You're looking at an earlier night.", color = BloopColors.Muted, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton({ backToToday() }) { Text("Back to today", color = BloopColors.Recovery) }
            }
        }
    }
}

@Composable
internal fun rememberPickedDay(): PickedDay {
    val scroll = rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val p = remember { PickedDay(scroll, scope) }
    BackHandler(enabled = p.picked != null && dev.whoop4.bloop.ui.LocalPageActive.current) { p.backToToday() }
    return p
}
