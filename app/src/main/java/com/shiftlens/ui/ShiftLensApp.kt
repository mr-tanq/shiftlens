package com.shiftlens.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shiftlens.core.ShiftType
import com.shiftlens.data.Settings
import com.shiftlens.data.SettingsRepository
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

enum class Screen { Home, Setup, Schedule, Exceptions, Appearance, Apps }

@Composable
fun ShiftLensApp(repo: SettingsRepository, accessibilityOn: Boolean) {
    val settings by repo.state.collectAsState()
    var screen by rememberSaveable { mutableStateOf(if (accessibilityOn) Screen.Home else Screen.Setup) }
    val back = { screen = Screen.Home }
    BackHandler(enabled = screen != Screen.Home) { back() }
    val today = remember { LocalDate.now() }

    when (screen) {
        Screen.Home -> HomeScreen(settings, accessibilityOn, today, repo) { screen = it }
        Screen.Setup -> SetupScreen(accessibilityOn, back)
        Screen.Schedule -> ScheduleScreen(settings, today, repo, back)
        Screen.Exceptions -> ExceptionsScreen(settings, today, repo, back)
        Screen.Appearance -> AppearanceScreen(settings, repo, back)
        Screen.Apps -> AppsScreen(settings, repo, back)
    }
}

private val dayTitle = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

@Composable
private fun HomeScreen(
    settings: Settings,
    accessibilityOn: Boolean,
    today: LocalDate,
    repo: SettingsRepository,
    go: (Screen) -> Unit,
) {
    var overrideFor by remember { mutableStateOf<LocalDate?>(null) }
    val schedule = settings.schedule

    Page("ShiftLens", onBack = null) {
        if (!accessibilityOn) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFFFFF1D6))
                    .clickable { go(Screen.Setup) }
                    .padding(16.dp),
            ) {
                Column {
                    Text("Finish setup", fontWeight = FontWeight.Bold, color = Color(0xFF4A3200))
                    Text(
                        "Turn on the ShiftLens accessibility service so badges can appear next to dates. Tap to continue.",
                        color = Color(0xFF4A3200),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // Status + switch
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Shift badges", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            !accessibilityOn -> "Needs the accessibility permission"
                            settings.enabled -> "Active in all apps that show text"
                            else -> "Paused"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.enabled, onCheckedChange = { repo.setEnabled(it) })
            }
        }

        // Today
        val todayShift = schedule.shiftOn(today)
        val tomorrow = schedule.shiftOn(today.plusDays(1))
        Section("Today") {
            Text(today.format(dayTitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            ShiftPill(todayShift, large = true)
            Spacer(Modifier.height(10.dp))
            Text(
                buildString {
                    append(todayShift.description.removePrefix(todayShift.type.symbol).trim().replaceFirstChar { it.uppercase() })
                    append(" · cycle day ${todayShift.cycleDay} of ${schedule.cycleLength}")
                    if (todayShift.isOverride) append(" · exception${if (todayShift.note.isNotBlank()) ": ${todayShift.note}" else ""}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tomorrow", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                ShiftPill(tomorrow)
            }
        }

        Section("Next weeks") {
            ShiftCalendar(settings, today, weeks = 5) { d -> if (!d.isBefore(today)) overrideFor = d }
            Spacer(Modifier.height(8.dp))
            Text(
                "Tap a day to add an exception (leave, swap, extra day off).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section("Settings") {
            NavRow("Schedule", "Cycle of ${schedule.cycleLength} days · ${schedule.referenceDate.format(shortDate)} = day ${schedule.referenceDay}") { go(Screen.Schedule) }
            NavRow(
                "Exceptions",
                schedule.overrides.keys.count { !it.isBefore(today) }.let { if (it == 0) "None" else "$it day(s) changed" },
            ) { go(Screen.Exceptions) }
            NavRow("Badges", "Size ${(settings.badgeScale * 100).toInt()}% · opacity ${(settings.badgeOpacity * 100).toInt()}%") { go(Screen.Appearance) }
            NavRow("Excluded apps", if (settings.excludedPackages.isEmpty()) "Sensitive apps are always skipped" else "${settings.excludedPackages.size} excluded") { go(Screen.Apps) }
            NavRow("Permission & privacy", if (accessibilityOn) "Accessibility service on · offline" else "Setup required") { go(Screen.Setup) }
        }

        Text(
            "No internet permission · nothing on your screen is stored or sent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    overrideFor?.let { d ->
        OverrideDialog(initialFrom = d, schedule = schedule, onDismiss = { overrideFor = null }, repo = repo)
    }
}

internal val shortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Month-style grid starting on the Monday of the current week. */
@Composable
fun ShiftCalendar(settings: Settings, today: LocalDate, weeks: Int, onDay: (LocalDate) -> Unit) {
    val start = today.with(DayOfWeek.MONDAY)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            DayOfWeek.entries.forEach {
                Text(
                    it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(2),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        for (w in 0 until weeks) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (d in 0 until 7) {
                    val date = start.plusDays((w * 7 + d).toLong())
                    val info = settings.schedule.shiftOn(date)
                    val past = date.isBefore(today)
                    val isToday = date == today
                    Column(
                        Modifier
                            .weight(1f)
                            .aspectRatio(0.78f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(shiftFill(info.type).copy(alpha = 0.16f))
                            .then(
                                if (isToday) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(10.dp))
                                else Modifier,
                            )
                            .alpha(if (past) 0.4f else 1f)
                            .clickable { onDay(date) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (date.dayOfMonth == 1) date.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) else "${date.dayOfMonth}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            )
                            if (info.isOverride) {
                                Spacer(Modifier.width(2.dp))
                                Dot(MaterialTheme.colorScheme.onSurface, 4)
                            }
                        }
                        Box(
                            Modifier
                                .padding(horizontal = 3.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(shiftFill(info.type)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (info.hasIcon) {
                                    ShiftIcon(info.type, shiftOnFill(info.type), 10.dp, info.endsNightShift)
                                    Spacer(Modifier.width(2.dp))
                                }
                                Text(
                                    info.compactLabel,
                                    color = shiftOnFill(info.type),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

