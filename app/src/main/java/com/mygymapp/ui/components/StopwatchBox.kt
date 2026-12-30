package com.mygymapp.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.mygymapp.ui.theme.SkippedColor

private val BoxPadding = 12.dp

/**
 * Stretch countdown and its START/STOP button inside one grey-bordered box, so the button
 * clearly belongs to the timer. Narrower than the screen: the button keeps the width of the
 * 4 Poliquin boxes. Time turns red in the last 5s of a running loop.
 */
@Composable
fun StopwatchBox(
    remainingSeconds: Int,
    isRunning: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    timeStyle: TextStyle = MaterialTheme.typography.displaySmall,
) {
    val formatted = remember(remainingSeconds) {
        "%02d:%02d".format(remainingSeconds / 60, remainingSeconds % 60)
    }
    Column(
        modifier = modifier
            .width(TempoBoxesRowWidth + BoxPadding * 2)
            .border(1.dp, SkippedColor, RoundedCornerShape(12.dp))
            .padding(BoxPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = formatted,
            style = timeStyle,
            color = when {
                isRunning && remainingSeconds <= 5 -> MaterialTheme.colorScheme.error
                isRunning -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            },
        )
        Button(
            onClick = onToggle,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRunning) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.secondary
                },
            ),
        ) {
            ActionButtonText(if (isRunning) "STOP" else "START")
        }
    }
}
