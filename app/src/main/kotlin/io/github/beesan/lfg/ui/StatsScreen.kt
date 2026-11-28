// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.ReadingGoals
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.core.StatsPeriod
import io.github.beesan.lfg.data.Game
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A goal's time: "45 min", "2 h", "1 h 30 min". */
private fun goalTime(minutes: Int) = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

/** The daily goals the stats screen measures against. */
@Composable
fun GoalsScreen(prefs: Prefs, onChange: ((Prefs) -> Prefs) -> Unit, onBack: () -> Unit) = Page("Reading goals", onBack) {
    Group("Each day") {
        Card("Time per day", "As Stats counts it") {
            Stepper(if (prefs.goalMinutes == 0) "Off" else goalTime(prefs.goalMinutes), prefs.goalMinutes, ReadingGoals.MINUTE_STEPS) { v ->
                onChange { it.copy(goalMinutes = v) }
            }
        }
        Card("Characters per day", "No punctuation or spaces") {
            Stepper(if (prefs.goalChars == 0) "Off" else "%,d".format(prefs.goalChars), prefs.goalChars, ReadingGoals.CHAR_STEPS) { v ->
                onChange { it.copy(goalChars = v) }
            }
        }
        Card("Cards per day", "Made, added or waiting") {
            Stepper(if (prefs.goalCards == 0) "Off" else "${prefs.goalCards}", prefs.goalCards, ReadingGoals.CARD_STEPS) { v ->
                onChange { it.copy(goalCards = v) }
            }
        }
    }
    Group("Widget") {
        Card("Today widget", "Auto follows its size") {
            Choice(listOf("auto" to "Auto", "small" to "Small", "wide" to "Wide", "large" to "Large"), prefs.widgetSize) { v ->
                onChange { it.copy(widgetSize = v) }
            }
        }
    }
    Hint("A day runs from 4:00 to 4:00")
}

/**
 * Reading time, characters, speed and streak over a period, today's sessions,
 * each game, the daily goals, and a bar a day or a month. A game opens its own
 * page, over the same period.
 */
@Composable
fun StatsScreen(
    stats: StatsState,
    games: List<Game>,
    goals: ReadingGoals,
    onGoals: () -> Unit,
    onGame: (String, StatsPeriod) -> Unit,
    onBack: () -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(StatsPeriod.DAYS_30) }
    var showTime by rememberSaveable { mutableStateOf(false) }
    var picked by remember(period) { mutableIntStateOf(-1) }
    Page("Stats", onBack, actions = {
        Choice(StatsPeriod.entries.map { it.name to it.label }, period.name) { period = StatsPeriod.valueOf(it) }
    }) {
        // Moves on at 04:00 while the page stays open.
        val today = ReadingStats.dayOf(rememberNow(), ZoneId.systemDefault())
        if (!stats.loaded) return@Page
        val byId = remember(games) { games.associateBy { it.id } }
        if (stats.days.isEmpty()) {
            Text("Nothing has been read yet.", color = Lfg.Dim, fontSize = 15.sp)
            HorizontalDivider(color = Lfg.Border)
            Goals(goals, null, 0, onGoals)
            return@Page
        }
        val view = remember(stats, period, today) { period.view(stats.days, today) }
        val progress = remember(stats, goals, view, today) { goals.progress(stats.days, view.start, today) }
        val t = view.totals
        val before = view.before
        Text(view.range, color = Lfg.Dim, fontSize = 14.sp)
        SessionBanner(stats, byId, today, rememberNow())
        HorizontalDivider(color = Lfg.Border)
        Row(Modifier.fillMaxWidth()) {
            Tile(
                "Reading time", durationParts(t.seconds),
                when {
                    before != null -> StatsPeriod.change(t.seconds, before.seconds, view.beforeName)
                    t.seconds > 0 -> duration(t.seconds / view.dayCount) + " a day on average"
                    else -> ""
                },
            )
            Tile("Characters", listOf("%,d".format(t.chars) to ""), if (t.lines == 1) "1 line" else "%,d lines".format(t.lines))
            Tile(
                "Speed", listOf((if (t.charsPerHour == 0) "–" else "%,d".format(t.charsPerHour)) to if (t.charsPerHour > 0) "an hour" else ""),
                if (before != null && t.charsPerHour > 0) StatsPeriod.change(t.charsPerHour.toDouble(), before.charsPerHour.toDouble(), view.beforeName) else "",
            )
            // Against this page's day: the stats are counted as lines come, and the day can turn with none coming.
            val streaks = remember(stats.days, today) { ReadingStats.streaks(stats.days.map { it.day }, today) }
            Tile("Streak", listOf("${streaks.current}" to if (streaks.current == 1) "day" else "days"), "Longest ${streaks.longest}")
        }
        HorizontalDivider(color = Lfg.Border)
        GamesList(stats, byId, period, today) { onGame(it, period) }
        HorizontalDivider(color = Lfg.Border, modifier = Modifier.padding(top = 8.dp))
        Goals(goals, progress, view.dayCount, onGoals)
        HorizontalDivider(color = Lfg.Border)

        val value = { b: StatsPeriod.Bar -> if (showTime) b.seconds / 3600 else b.chars.toDouble() }
        val goal = when {
            !period.byDay -> null
            showTime -> if (goals.minutes > 0) goals.minutes / 60.0 else null
            else -> if (goals.chars > 0) goals.chars.toDouble() else null
        }
        val amount = { b: StatsPeriod.Bar -> if (showTime) duration(b.seconds) else "%,d characters".format(b.chars) }
        val top = view.bars.maxBy(value)
        val readout = when {
            picked in view.bars.indices -> view.bars[picked].let { b -> if (b.chars == 0) "${b.name} · Nothing read" else "${b.name} · ${amount(b)}" }
            top.chars == 0 -> "Nothing read"
            else -> "Read on ${view.daysRead} of ${view.dayCount} ${if (view.dayCount == 1) "day" else "days"} · Most: ${amount(top)}, ${top.name}"
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Text(if (period.byDay) "Each day" else "Each month", color = Lfg.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(readout, color = Lfg.Dim, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 16.dp))
            Choice(listOf("chars" to "Characters", "time" to "Time"), if (showTime) "time" else "chars") { showTime = it == "time" }
        }
        BarChart(view.bars.map(value), view.bars.map { it.axis }, showTime, goal, picked, view.bars.map { "${it.name} · ${amount(it)}" }) {
            picked = if (picked == it) -1 else it
        }
    }
}

/**
 * The daily goals: what today still needs, then a tile for each goal set with
 * today against it and the period's days that met it, and the run of days
 * that met them all. [progress] is null when nothing has been read.
 */
@Composable
private fun Goals(goals: ReadingGoals, progress: ReadingGoals.Progress?, dayCount: Int, onGoals: () -> Unit) {
    val chars = { n: Int -> "%,d characters".format(n) }
    val readout = when {
        !goals.any -> "None set"
        progress == null -> listOfNotNull(
            goalTime(goals.minutes).takeIf { goals.minutes > 0 },
            chars(goals.chars).takeIf { goals.chars > 0 },
        ).joinToString(" and ") + " a day"
        else -> {
            val t = progress.today
            val left = listOfNotNull(
                goalTime(ceil((goals.minutes * 60 - t.seconds) / 60).toInt()).takeIf { goals.minutes > 0 && !goals.timeMet(t) },
                chars(goals.chars - t.chars).takeIf { goals.chars > 0 && !goals.charsMet(t) },
            )
            when {
                left.isNotEmpty() -> left.joinToString(" and ") + " to go today"
                goals.minutes > 0 && goals.chars > 0 -> "Both met today"
                else -> "Met today"
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
        Text("Daily goals", color = Lfg.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(readout, color = Lfg.Dim, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 16.dp))
        LfgButton(if (goals.any) "Change goals" else "Set goals", onGoals)
    }
    if (!goals.any || progress == null) return
    val t = progress.today
    val met = { n: Int -> "Met on $n of $dayCount ${if (dayCount == 1) "day" else "days"}" }
    Row(Modifier.fillMaxWidth()) {
        if (goals.minutes > 0) {
            val parts = durationParts(t.seconds)
            Tile(
                "Time per day", parts.dropLast(1) + parts.last().let { (n, unit) -> n to "$unit of ${goalTime(goals.minutes)}" },
                met(progress.timeDays), (t.seconds / (goals.minutes * 60)).toFloat(), goals.timeMet(t),
            )
        }
        if (goals.chars > 0) {
            Tile(
                "Characters per day", listOf("%,d".format(t.chars) to "of " + "%,d".format(goals.chars)),
                met(progress.charDays), t.chars.toFloat() / goals.chars, goals.charsMet(t),
            )
        }
        val s = progress.streaks
        Tile("Goal streak", listOf("${s.current}" to if (s.current == 1) "day" else "days"), "Longest ${s.longest}")
        // Empty columns keep the tiles under the four above.
        repeat(if (goals.minutes > 0 && goals.chars > 0) 1 else 2) { Spacer(Modifier.weight(1f)) }
    }
}

/** A figure with its units smaller beside it, under its name; with [progress], a bar of it, full in green once [done]. */
@Composable
internal fun RowScope.Tile(label: String, parts: List<Pair<String, String>>, sub: String, progress: Float? = null, done: Boolean = false) {
    Column(Modifier.weight(1f).padding(top = 14.dp, bottom = 16.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Lfg.Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(
            buildAnnotatedString {
                parts.forEachIndexed { i, (n, unit) ->
                    append(n)
                    if (unit.isNotEmpty()) {
                        withStyle(SpanStyle(fontSize = 16.sp, color = Lfg.Dim, fontWeight = FontWeight.Normal)) {
                            append(if (i < parts.size - 1) " $unit " else " $unit")
                        }
                    }
                }
            },
            // Two lines: on a narrow screen the unit ("an hour") moves under the number instead of being cut off.
            color = Lfg.Text, fontSize = 32.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
        )
        if (progress != null) {
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Lfg.Soft)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).background(if (done) Lfg.Ok else Lfg.Accent))
            }
        }
        if (sub.isNotEmpty()) Text(sub, color = Lfg.Dim, fontSize = 13.sp)
    }
}

/**
 * Bars on round grid lines, with their labels underneath. A bar is picked
 * with a tap or the pad, which puts its day in the line above. A [goal], in
 * the bars' units, is a dashed line across them.
 */
@Composable
internal fun BarChart(values: List<Double>, axis: List<String>, hours: Boolean, goal: Double?, picked: Int, names: List<String>, onPick: (Int) -> Unit) {
    val (step, lines) = gridFor(maxOf(values.maxOrNull() ?: 0.0, goal ?: 0.0), hours)
    val height = 200.dp
    val label = { v: Double ->
        when {
            hours && v < 1 -> "${(v * 60).roundToInt()} min"
            hours -> if (v % 1.0 == 0.0) "${v.toInt()} h" else "%.1f h".format(v)
            v >= 1000 -> (v / 1000).let { if (it % 1.0 == 0.0) "${it.toInt()}k" else "%.1fk".format(it) }
            else -> v.roundToInt().toString()
        }
    }
    val top = step * lines
    val goalY = goal?.let { height * (1 - (it / top).toFloat()) }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Box(Modifier.width(48.dp).height(height)) {
            for (k in 1..lines) {
                val y = height * (1 - k.toFloat() / lines)
                // The goal's label takes the place of a grid label it would overlap.
                if (goalY != null && abs((y - goalY).value) < 14) continue
                Text(
                    label(step * k), color = Lfg.Dim, fontSize = 11.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp).offset(y = y - 7.dp),
                )
            }
            if (goalY != null) {
                Text(
                    "Goal", color = Lfg.Ok, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp).offset(y = goalY - 7.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Box(
                Modifier.fillMaxWidth().height(height).drawWithContent {
                    drawContent()
                    if (goal != null) {
                        val y = size.height * (1 - (goal / top).toFloat())
                        drawLine(
                            Lfg.Ok, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                        )
                    }
                },
            ) {
                Canvas(Modifier.matchParentSize()) {
                    for (k in 1..lines) {
                        val y = size.height * (1 - k.toFloat() / lines)
                        drawLine(Lfg.Soft, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                    drawLine(Lfg.BorderStrong, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
                }
                Row(Modifier.matchParentSize()) {
                    values.forEachIndexed { i, v ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight().focusRing(RoundedCornerShape(4.dp))
                                // The pad picks the bar it is on, as a tap does.
                                .onFocusChanged { if (it.isFocused && picked != i) onPick(i) }.clickable { onPick(i) }.semantics { contentDescription = names[i] },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            val fraction = if (top > 0) (v / top).toFloat().coerceIn(0f, 1f) else 0f
                            Box(
                                Modifier.fillMaxWidth(0.7f).widthIn(max = 18.dp).fillMaxHeight(fraction)
                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                    .background(if (picked < 0 || picked == i) Lfg.Accent else Lfg.Soft),
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                axis.forEach { a ->
                    Box(Modifier.weight(1f)) {
                        Text(
                            a, color = Lfg.Dim, fontSize = 12.sp, maxLines = 1, softWrap = false,
                            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                        )
                    }
                }
            }
        }
    }
}

/** A round step and how many lines of it reach the highest bar: up to four. */
private fun gridFor(max: Double, hours: Boolean): Pair<Double, Int> {
    val steps = if (hours) {
        listOf(0.25, 0.5, 1.0, 2.0, 3.0, 5.0, 10.0, 20.0, 25.0, 50.0, 100.0, 200.0, 250.0, 500.0, 1000.0)
    } else {
        generateSequence(1.0) { it * 10 }.take(10).flatMap { sequenceOf(it, it * 2, it * 5) }.toList()
    }
    val step = steps.firstOrNull { ceil(max / it) <= 4 } ?: steps.last()
    return step to ceil(max / step).toInt().coerceAtLeast(1)
}
