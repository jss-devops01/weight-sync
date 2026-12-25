package com.jssdevops.weightsync.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.health.HealthAccess
import com.jssdevops.weightsync.health.WriteAccess
import com.jssdevops.weightsync.settings.AppState
import com.jssdevops.weightsync.settings.CheckResult
import com.jssdevops.weightsync.settings.Problem
import com.jssdevops.weightsync.settings.SentWeight
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun MainScreen(
    state: AppState,
    format: Format,
    busy: Boolean,
    justChecked: Boolean,
    /** Null while it is not known yet. */
    access: HealthAccess?,
    backgroundAllowed: Boolean,
    onSync: () -> Unit,
    onUndo: () -> Unit,
    onAllowWriting: () -> Unit,
    onAllowBackground: () -> Unit,
    onChangeConnection: () -> Unit,
) {
    val sent = state.lastSent
    ScreenColumn {
        Header(state.selection?.personName.orEmpty())
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.last_sent), style = Type.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val weight = sent?.let { format.kg(it.weighing.kg) } ?: "–"
                // "120.45" does not fit next to the unit at full size.
                val style = if (weight.length > 5) Type.Hero.copy(fontSize = 76.sp) else Type.Hero
                Text(weight, Modifier.alignByBaseline(), style = style, maxLines = 1)
                Text(stringResource(R.string.kg), Modifier.alignByBaseline(), style = Type.Unit, fontSize = 24.sp)
            }
            if (sent != null) WeightRuler(sent.weighing.kg)
            Text(
                if (sent == null) {
                    stringResource(R.string.nothing_sent)
                } else {
                    stringResource(
                        R.string.weighed_and_sent,
                        format.dayAndTime(sent.weighing.time),
                        format.shortMoment(sent.sentAt),
                    )
                },
                style = Type.Body,
            )
            val bodyFat = sent?.bodyFatPercent
            if (bodyFat != null) {
                Text(stringResource(R.string.body_fat_sent, format.percent(bodyFat)), style = Type.Body)
            } else if (state.bodyFatDue && access?.bodyFat == WriteAccess.ALLOWED) {
                val text = if (state.bodyFatUnavailable) R.string.body_fat_unavailable else R.string.body_fat_due
                Text(stringResource(text), style = Type.Body, color = Colors.Body)
            }
        }
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            val half = Modifier.weight(1f).fillMaxHeight()
            PrimaryButton(stringResource(if (busy) R.string.syncing else R.string.sync_now), onSync, half, !busy)
            SecondaryButton(stringResource(R.string.undo_last), onUndo, half, enabled = !busy && sent != null)
        }
        Text(
            checkText(state, justChecked)?.let { stringResource(it) }.orEmpty(),
            Modifier.offset(y = (-8).dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = Type.Muted,
        )
        PushDown()
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).padding(vertical = 4.dp),
        ) {
            StatusRow(
                R.string.row_homey,
                state.lastContactAt?.let { stringResource(R.string.row_homey_reached, format.atMoment(it)) }.orEmpty(),
            )
            RowDivider()
            StatusRow(
                R.string.row_health,
                stringResource(
                    when {
                        access == null -> R.string.row_health_unknown
                        access.weight == WriteAccess.UNAVAILABLE -> R.string.row_health_unavailable
                        access.weight == WriteAccess.DENIED -> R.string.row_health_denied
                        access.bodyFat == WriteAccess.DENIED -> R.string.row_health_weight_only
                        access.bodyFat == WriteAccess.UNAVAILABLE -> R.string.row_health_unavailable
                        else -> R.string.row_health_allowed
                    },
                ),
                onClick = onAllowWriting.takeIf { access?.denied.orEmpty().isNotEmpty() },
            )
            RowDivider()
            StatusRow(
                R.string.row_background,
                stringResource(if (backgroundAllowed) R.string.row_background_ok else R.string.row_background_limited),
                onClick = onAllowBackground.takeUnless { backgroundAllowed },
            )
            RowDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onChangeConnection)
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.change_connection), style = Type.Label, color = Colors.Blue)
                Chevron(pointsRight = true)
            }
        }
    }
}

@StringRes
private fun checkText(state: AppState, justChecked: Boolean): Int? = when (state.lastCheck?.result) {
    null -> null
    CheckResult.SENT -> R.string.result_sent
    CheckResult.NOTHING_NEW -> if (justChecked) R.string.result_nothing_new_now else R.string.result_nothing_new
    CheckResult.NO_USABLE_WEIGHT -> R.string.result_no_usable_weight
    CheckResult.HOMEY_UNREACHABLE -> R.string.result_unreachable
    CheckResult.HOMEY_UNEXPECTED -> R.string.result_unexpected
    CheckResult.WRITE_FAILED -> R.string.result_write_failed
    CheckResult.BODY_FAT_FAILED -> R.string.result_body_fat_failed
    CheckResult.NEEDS_ATTENTION ->
        if (state.problem == Problem.HEALTH_PERMISSION) R.string.result_waiting else R.string.result_attention
}

@Composable
private fun StatusRow(@StringRes title: Int, detail: String, onClick: (() -> Unit)? = null) {
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(Modifier.fillMaxWidth().then(click).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(title), style = Type.Label)
        Text(detail, style = Type.Small, color = if (onClick == null) Colors.Muted else Colors.Blue)
    }
}

@Composable
private fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Colors.Divider)

/** The part of a scale around [kg]: a tick every 0.2 kg, a long one every kg, a number every 2 kg. */
@Composable
private fun WeightRuler(kg: Double) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxWidth().height(72.dp).clipToBounds()) {
        val center = size.width / 2
        val pxPerKg = 40.dp.toPx()
        val halfRangeKg = center / pxPerKg
        fun x(value: Double) = center + ((value - kg) * pxPerKg).toFloat()

        val firstTick = ceil((kg - halfRangeKg) * TICKS_PER_KG).toInt()
        val lastTick = floor((kg + halfRangeKg) * TICKS_PER_KG).toInt()
        for (tick in firstTick..lastTick) {
            val wholeKg = tick % TICKS_PER_KG == 0
            tick(x(tick.toDouble() / TICKS_PER_KG), if (wholeKg) Colors.Ink else Colors.Outline, if (wholeKg) 14f else 26f)
        }
        // Same parity as the weight, so that a number is always close to the marker.
        val nearest = floor(kg).roundToInt()
        val reach = ceil(halfRangeKg / 2).toInt()
        for (step in -reach..reach) {
            val label = nearest + 2 * step
            number(measurer, label.toString(), x(label.toDouble()))
        }
        drawLine(
            Colors.Blue, Offset(center, 4.dp.toPx()), Offset(center, 44.dp.toPx()), 4.dp.toPx(), StrokeCap.Round,
        )
    }
}

private const val TICKS_PER_KG = 5

private fun DrawScope.tick(x: Float, color: Color, topDp: Float) =
    drawLine(color, Offset(x, topDp.dp.toPx()), Offset(x, 40.dp.toPx()), 1.5.dp.toPx())

private fun DrawScope.number(measurer: TextMeasurer, text: String, x: Float) {
    val layout = measurer.measure(text, Type.Small.copy(fontSize = 13.sp))
    val left = x - layout.size.width / 2f
    // A number that would be cut off at the edge is left out.
    if (left >= 0 && left + layout.size.width <= size.width) drawText(layout, topLeft = Offset(left, 50.dp.toPx()))
}

@Composable
private fun Chevron(pointsRight: Boolean) {
    Canvas(Modifier.padding(start = 4.dp).height(12.dp)) {
        val tip = if (pointsRight) 0f else (-6).dp.toPx()
        val back = if (pointsRight) (-6).dp.toPx() else 0f
        val stroke = 2.dp.toPx()
        drawLine(Colors.Blue, Offset(back, 0f), Offset(tip, size.height / 2), stroke, StrokeCap.Round)
        drawLine(Colors.Blue, Offset(tip, size.height / 2), Offset(back, size.height), stroke, StrokeCap.Round)
    }
}

@Composable
fun UndoScreen(
    sent: SentWeight,
    format: Format,
    busy: Boolean,
    failed: Boolean,
    onRemove: () -> Unit,
    onKeep: () -> Unit,
) {
    ScreenColumn {
        Row(
            Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onKeep).padding(start = 6.dp),
            Arrangement.spacedBy(6.dp),
            Alignment.CenterVertically,
        ) {
            Chevron(pointsRight = false)
            Text(stringResource(R.string.back), style = Type.Label, color = Colors.Blue)
        }
        TitleBlock(
            stringResource(R.string.undo_title, format.kg(sent.weighing.kg)),
            stringResource(
                if (sent.bodyFatPercent == null) R.string.undo_intro else R.string.undo_intro_body_fat,
                format.dayAndTime(sent.weighing.time),
            ),
        )
        Column(
            Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(16.dp),
            Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.undo_note_title), style = Type.Label)
            Text(stringResource(R.string.undo_note), style = Type.Body, color = Colors.Body)
        }
        PushDown()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (failed) ErrorText(R.string.undo_failed)
            PrimaryButton(stringResource(R.string.undo_confirm), onRemove, enabled = !busy, color = Colors.Red)
            SecondaryButton(stringResource(R.string.undo_cancel), onKeep, enabled = !busy)
        }
    }
}

/** The layout shared by all four "something broke" screens. */
@Composable
fun ProblemScreen(
    person: String,
    @StringRes source: Int,
    title: String,
    text: String,
    lastSent: SentWeight?,
    format: Format,
    actions: @Composable ColumnScope.() -> Unit,
) {
    ScreenColumn {
        Header(person)
        Column(
            Modifier.fillMaxWidth().background(Colors.Warning, RoundedCornerShape(16.dp)).padding(20.dp),
            Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(source), style = Type.Label.copy(fontSize = 14.sp), color = Colors.OnWarning)
            Text(title, Modifier.semantics { heading() }, style = Type.ProblemTitle)
            Text(text, style = Type.Body, color = Colors.OnWarning)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = actions)
        if (lastSent != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.last_sent), style = Type.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        format.kg(lastSent.weighing.kg),
                        Modifier.alignByBaseline(),
                        style = Type.Hero.copy(fontSize = 48.sp, lineHeight = 52.sp, letterSpacing = (-1.6).sp),
                    )
                    Text(stringResource(R.string.kg), Modifier.alignByBaseline(), style = Type.Unit, fontSize = 18.sp)
                }
                Text(stringResource(R.string.weighed, format.dayAndTime(lastSent.weighing.time)), style = Type.Body)
            }
        }
    }
}
