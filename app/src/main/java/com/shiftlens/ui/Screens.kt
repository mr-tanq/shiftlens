package com.shiftlens.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.shiftlens.core.BadgePosition
import com.shiftlens.core.ShiftOverride
import com.shiftlens.core.ShiftSchedule
import com.shiftlens.core.ShiftType
import com.shiftlens.data.Settings
import com.shiftlens.data.SettingsRepository
import com.shiftlens.service.BadgeRenderer
import com.shiftlens.service.SensitiveGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

// ------------------------------------------------------------------ setup / consent

@Composable
fun SetupScreen(accessibilityOn: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    Page("Permission & privacy", onBack) {
        Section {
            Text("How ShiftLens works", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "ShiftLens uses Android's Accessibility Service to read the text apps already show on screen " +
                    "(Chrome, Instagram, ticket and sports apps…). When it finds a future date it draws a small, " +
                    "non-clickable badge with your shift next to it.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            listOf(
                "Works fully offline: the app has no internet permission.",
                "Screen text is only scanned in memory for dates. Nothing is stored, logged or sent.",
                "No screenshots and no screen recording.",
                "Password fields, keyboards, payment forms, banking, wallet and password-manager apps are never read.",
                "Pause any time from this app or the Quick Settings tile.",
            ).forEach { line ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text("•  ", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text(line, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Section("Turn it on") {
            StatusLine(accessibilityOn)
            Spacer(Modifier.height(12.dp))
            if (Build.VERSION.SDK_INT >= 33) {
                Text("1. Allow restricted settings", fontWeight = FontWeight.SemiBold)
                Text(
                    "Because ShiftLens is installed from an APK, Android may grey out its accessibility switch. " +
                        "Open App info, tap ⋮ (top right) → “Allow restricted settings”, and confirm. " +
                        "If you don't see that option, try step 2 first: Android only shows it after one blocked attempt.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { openAppInfo(ctx) }) { Text("Open App info") }
                Spacer(Modifier.height(14.dp))
                Text("2. Enable the service", fontWeight = FontWeight.SemiBold)
            }
            Text(
                "In Accessibility, open “Installed apps” → “ShiftLens shift badges” and switch it on. " +
                    "By switching it on you agree that ShiftLens reads on-screen text as described above.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = {
                ctx.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (accessibilityOn) "Open Accessibility settings" else "I agree — open Accessibility settings") }
        }

        Section("Quick Settings tile") {
            Text(
                "Pull down Quick Settings twice, tap ✎ (edit) and drag the “ShiftLens” tile into your tiles. " +
                    "Tap it to pause or resume the badges; it also shows today's shift.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun StatusLine(on: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(if (on) shiftFill(ShiftType.OFF) else Color(0xFFE0A100), 10)
        Spacer(Modifier.width(8.dp))
        Text(
            if (on) "Accessibility service is on" else "Accessibility service is off",
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun openAppInfo(ctx: Context) {
    ctx.startActivity(
        Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

// ------------------------------------------------------------------ schedule

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleScreen(settings: Settings, today: LocalDate, repo: SettingsRepository, onBack: () -> Unit) {
    val schedule = settings.schedule
    var pickRef by remember { mutableStateOf(false) }

    Page("Schedule", onBack) {
        Section("Quick correction") {
            Text("Today is cycle day", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            val todayDay = schedule.cycleIndex(today) + 1
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 1..schedule.cycleLength) {
                    val t = schedule.pattern[i - 1]
                    FilterChip(
                        selected = i == todayDay,
                        onClick = { repo.setReference(today, i) },
                        label = { Text("$i · ${t.displayName}") },
                    )
                }
            }
        }

        Section("Reference date") {
            Text(
                "${schedule.referenceDate.format(shortDate)} is day ${schedule.referenceDay} of the cycle.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickRef = true }) { Text("Change date") }
                OutlinedButton(onClick = {
                    val next = schedule.referenceDay % schedule.cycleLength + 1
                    repo.setReference(schedule.referenceDate, next)
                }) { Text("Day ${schedule.referenceDay} → ${schedule.referenceDay % schedule.cycleLength + 1}") }
            }
        }

        Section("Cycle (${schedule.cycleLength} days)") {
            Text(
                "Tap a day to change its shift. The cycle repeats forever, across months, years and holidays.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            schedule.pattern.forEachIndexed { i, t ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            val types = ShiftType.cycleTypes
                            val next = types[(types.indexOf(t) + 1) % types.size]
                            repo.setPattern(schedule.pattern.toMutableList().also { it[i] = next })
                        }
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Day ${i + 1}", Modifier.weight(1f))
                    ShiftTypePill(t)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { repo.setPattern(schedule.pattern + ShiftType.OFF) },
                    enabled = schedule.cycleLength < 42,
                ) { Text("+ Day") }
                OutlinedButton(
                    onClick = { repo.setPattern(schedule.pattern.dropLast(1)) },
                    enabled = schedule.cycleLength > 1,
                ) { Text("− Day") }
                TextButton(onClick = { repo.resetSchedule() }) { Text("Reset to default") }
            }
        }

        Section("Preview") {
            ShiftCalendar(settings, today, weeks = 3) {}
        }
    }

    if (pickRef) {
        PickDateDialog(schedule.referenceDate, onDismiss = { pickRef = false }) { d ->
            repo.setReference(d, schedule.referenceDay)
        }
    }
}

// ------------------------------------------------------------------ exceptions

@Composable
fun ExceptionsScreen(settings: Settings, today: LocalDate, repo: SettingsRepository, onBack: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val items = settings.schedule.overrides.entries.filter { !it.key.isBefore(today) }.sortedBy { it.key }
    Page("Exceptions", onBack) {
        Section {
            Text(
                "Temporary changes for leave, swapped shifts or extra days off. They replace the cycle only on those dates " +
                    "and are removed automatically once they are in the past.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = { adding = true }) { Text("Add exception") }
        }
        if (items.isNotEmpty()) {
            Section("Upcoming") {
                items.forEachIndexed { i, (date, o) ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(date.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.ENGLISH)))
                            val normal = ShiftSchedule(settings.schedule.pattern, settings.schedule.referenceDate, settings.schedule.referenceDay)
                                .shiftOn(date)
                            Text(
                                "Normally ${normal.description}" + if (o.note.isNotBlank()) " · ${o.note}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ShiftTypePill(o.type)
                        TextButton(onClick = { repo.removeOverride(date) }) { Text("Remove") }
                    }
                }
            }
        }
    }
    if (adding) OverrideDialog(today, settings.schedule, { adding = false }, repo)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OverrideDialog(initialFrom: LocalDate, schedule: ShiftSchedule, onDismiss: () -> Unit, repo: SettingsRepository) {
    var from by remember { mutableStateOf(initialFrom) }
    var to by remember { mutableStateOf(initialFrom) }
    var type by remember { mutableStateOf(if (schedule.typeOn(initialFrom).isWork) ShiftType.LEAVE else ShiftType.DAY) }
    var note by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(0) }
    val existing = schedule.overrides[initialFrom]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Exception") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Normally: ${ShiftSchedule(schedule.pattern, schedule.referenceDate, schedule.referenceDay).shiftOn(from).description}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picking = 1 }) { Text("From ${from.format(shortDate)}") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picking = 2 }) { Text("To ${to.format(shortDate)}") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ShiftType.LEAVE, ShiftType.OFF, ShiftType.DAY, ShiftType.EVENING, ShiftType.NIGHT).forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(if (t.isWork) "${t.symbol} ${t.displayName}" else t.displayName) })
                    }
                }
                OutlinedTextField(value = note, onValueChange = { note = it.take(40) }, label = { Text("Note (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val (a, b) = if (to.isBefore(from)) to to from else from to to
                repo.addOverride(a, b, ShiftOverride(type, note.trim()))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (existing != null) TextButton(onClick = { repo.removeOverride(initialFrom); onDismiss() }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
    if (picking != 0) {
        PickDateDialog(if (picking == 1) from else to, onDismiss = { picking = 0 }) { d ->
            if (picking == 1) { from = d; if (to.isBefore(d)) to = d } else to = d
        }
    }
}

// ------------------------------------------------------------------ appearance

@Composable
fun AppearanceScreen(settings: Settings, repo: SettingsRepository, onBack: () -> Unit) {
    var scale by remember(settings.badgeScale) { mutableFloatStateOf(settings.badgeScale) }
    var opacity by remember(settings.badgeOpacity) { mutableFloatStateOf(settings.badgeOpacity) }
    Page("Badges", onBack) {
        Section("Preview") {
            BadgePreview(settings.schedule, scale, opacity, dark = false)
            Spacer(Modifier.height(8.dp))
            BadgePreview(settings.schedule, scale, opacity, dark = true)
        }
        Section("Size") {
            Text("${(scale * 100).toInt()}%")
            Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.7f..1.6f, onValueChangeFinished = { repo.setBadgeScale(scale) })
        }
        Section("Opacity") {
            Text("${(opacity * 100).toInt()}%")
            Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.4f..1f, onValueChangeFinished = { repo.setBadgeOpacity(opacity) })
        }
        Section("Position") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = settings.position == BadgePosition.BESIDE, onClick = { repo.setPosition(BadgePosition.BESIDE) }, label = { Text("After the date") })
                FilterChip(selected = settings.position == BadgePosition.ABOVE, onClick = { repo.setPosition(BadgePosition.ABOVE) }, label = { Text("Above the date") })
            }
            Text(
                "If there is no room, the badge moves to the other side. It is never placed where the date's position is unknown.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Section("Detection") {
            ToggleRow("Dates without a year", "“Fri 25 Jun”, “25 June”: uses the next future occurrence. A weekday makes it certain.", settings.allowYearless) { repo.setAllowYearless(it) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ToggleRow("Day first in numbers", if (settings.dayFirst) "05/06/2027 = 5 June" else "05/06/2027 = May 6", settings.dayFirst) { repo.setDayFirst(it) }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Draws sample lines with the real overlay renderer, on a light or dark background. */
@Composable
private fun BadgePreview(schedule: ShiftSchedule, scale: Float, opacity: Float, dark: Boolean) {
    val bg = if (dark) Color(0xFF15171C) else Color(0xFFFFFFFF)
    AndroidView(
        factory = { PreviewView(it) },
        update = { it.set(schedule, scale, opacity, dark) },
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
    )
}

private class PreviewView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private val renderer = BadgeRenderer(density)
    private var schedule = ShiftSchedule()
    private var dark = false
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * resources.displayMetrics.scaledDensity }

    fun set(s: ShiftSchedule, scale: Float, opacity: Float, dark: Boolean) {
        schedule = s; renderer.scale = scale; renderer.opacity = opacity; this.dark = dark
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val base = LocalDate.now()
        val samples = listOf(
            base.plusDays(3).let { it to it },
            base.plusDays(8).let { it to it },
            base.plusDays(20).let { it to it.plusDays(2) },
        )
        text.color = if (dark) 0xFFE8EAED.toInt() else 0xFF202124.toInt()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH)
        var y = 30 * density
        for ((a, b) in samples) {
            val label = if (a == b) a.format(fmt) else "${a.dayOfMonth}–${b.format(fmt)}"
            canvas.drawText(label, 14 * density, y, text)
            val end = 14 * density + text.measureText(label)
            val shifts = schedule.shiftsBetween(a, b)
            val (_, h) = renderer.measure(shifts)
            val cy = y + (text.ascent() + text.descent()) / 2
            renderer.draw(canvas, end + 4 * density, cy - h / 2f, shifts)
            y += 34 * density
        }
    }
}

// ------------------------------------------------------------------ excluded apps

private data class AppEntry(val label: String, val pkg: String, val alwaysSkipped: Boolean)

@Composable
fun AppsScreen(settings: Settings, repo: SettingsRepository, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.Default) { loadApps(ctx) }
    }
    Page("Excluded apps", onBack) {
        Section {
            Text(
                "ShiftLens never reads keyboards, system settings, banking, payment, wallet or password-manager apps. " +
                    "Tick any other app where you don't want badges.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Section {
            val list = apps
            if (list == null) {
                Text("Loading…")
            } else {
                val q = query.trim().lowercase()
                list.filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.contains(q) }.forEach { app ->
                    val excluded = app.alwaysSkipped || app.pkg in settings.excludedPackages
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !app.alwaysSkipped) { repo.setExcluded(app.pkg, app.pkg !in settings.excludedPackages) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(app.label)
                            Text(
                                if (app.alwaysSkipped) "Always skipped (sensitive)" else app.pkg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Checkbox(checked = excluded, enabled = !app.alwaysSkipped, onCheckedChange = { repo.setExcluded(app.pkg, it) })
                    }
                }
            }
        }
    }
}

private fun loadApps(ctx: Context): List<AppEntry> {
    val pm = ctx.packageManager
    val guard = SensitiveGuard(ctx)
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val infos = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
    }
    return infos
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .filter { it.first != ctx.packageName }
        .map { (pkg, label) -> AppEntry(label, pkg, guard.isBlockedPackage(pkg, emptySet())) }
        .sortedWith(compareBy({ it.alwaysSkipped }, { it.label.lowercase() }))
}
