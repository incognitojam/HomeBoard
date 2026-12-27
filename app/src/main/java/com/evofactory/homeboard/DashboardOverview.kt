package com.evofactory.homeboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

internal val OverviewColors = AppColorScheme.copy(
    surface = Color(0xFF132234), surfaceVariant = Color(0xFF223346),
    onSurface = Color(0xFFF3F6FC), onSurfaceVariant = Color(0xFFB6C6D5),
)
internal val OverviewAccent = Color(0xFF9FCEFF)
internal val OverviewDetail = HomeBody.copy(fontSize = 14.sp, lineHeight = 18.sp)

internal fun summaryIconColor(entity: HaEntity?): Color {
    val neutral = OverviewColors.onSurface
    if (entity == null || entity.state in setOf("unknown", "unavailable", "")) return neutral
    val color = entity.attributes.optString("homeboard_icon_color")
    return if (color.length == 7 && color.startsWith('#')) haColor(color) ?: neutral else neutral
}

internal class Reading(val id: String, val name: String?, val icon: String?) {
    fun value(connection: HaConnection) = connection.entities[id]?.reading ?: "—"
    fun symbol(connection: HaConnection) = icon ?: connection.entities[id]?.icon.orEmpty()
}

internal class DashboardOverview(
    val weather: String,
    val rainEntity: String?,
    val nhkLive: Boolean,
    val indoor: List<Reading>,
    val summary: Reading,
    val costs: List<Reading>,
    val notices: List<Reading>,
    val actions: SensorCard,
    val switches: SensorCard,
) {
    // Reserve at most two rows, leaving more room for a long first alert.
    val noticeRows: List<List<Reading>>
        get() {
            if (notices.size <= 2) return listOfNotNull(notices.takeIf { it.isNotEmpty() })
            val split = maxOf(2, notices.size / 2)
            return listOf(notices.take(split), notices.drop(split))
        }
}

// Only replace the standard renderer when every visible item fits the requested layout.
internal fun DashboardView.overview(): DashboardOverview? {
    if (!combined) return null
    val groups = mutableMapOf<String, MutableList<Reading>>()
    val weather = mutableListOf<String>()
    val actions = mutableListOf<SensorCard>()
    val switches = mutableListOf<SensorCard>()
    for (card in cards) {
        for ((i, id) in card.ids.withIndex()) {
            val role = card.roles[i]
            when {
                role != null -> {
                    if (role !in setOf("indoor", "summary", "cost", "notice") || !id.startsWith("sensor.") || i in card.taps) return null
                    groups.getOrPut(role) { mutableListOf() }.add(Reading(id, card.labels[i], card.icons[i]))
                }
                isHaWeather(id) -> weather.add(id)
                isHaAction(id) -> actions.add(card)
                isHaToggle(id) && i !in card.taps -> switches.add(card)
                else -> return null
            }
        }
    }
    // Controls precede any passive rows in each section, preserving original tap indices.
    val grid = actions.distinct().singleOrNull() ?: return null
    val list = switches.distinct().singleOrNull() ?: return null
    if (grid === list || actions.size !in 4..5 || !grid.ids.take(actions.size).all(::isHaAction)) return null
    if (switches.size !in 1..5 || !list.ids.take(switches.size).all(::isHaToggle)) return null
    if (groups["indoor"]?.size != 2 || groups["cost"]?.size != 2) return null
    return DashboardOverview(
        weather.singleOrNull() ?: return null, rainEntity, nhkLive, groups.getValue("indoor"),
        groups["summary"]?.singleOrNull() ?: return null, groups.getValue("cost"),
        groups["notice"].orEmpty(), grid, list,
    )
}

// The display sensors append a reporting date. Suppliers can update at different times.
internal fun sharedCostDay(values: List<String>): String? {
    val date = values.map { it.substringAfterLast(" · ", "") }.distinct().singleOrNull()?.ifBlank { null } ?: return null
    val day = DayOfWeek.values().find { it.getDisplayName(TextStyle.SHORT, Locale.UK) == date }
    return day?.getDisplayName(TextStyle.FULL, Locale.UK) ?: date
}

@Composable
internal fun Overview(
    board: DashboardOverview, connection: HaConnection, up: FocusRequester,
    entry: FocusRequester, modifier: Modifier,
) {
    Column(modifier) {
        val panel = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(42f).fillMaxHeight().then(panel).padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
                val id = board.weather
                WeatherReading(connection.entities[id], connection.hourly[id], connection.daily[id], board.rainEntity?.let { connection.entities[it] }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MdiIcon(board.indoor.first().symbol(connection), size = 24.dp, color = MaterialTheme.colorScheme.onSurface)
                        Text(board.indoor.joinToString(" · ") { it.value(connection) }, style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Column(Modifier.weight(25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EnergyCard(board.costs, connection, Modifier.weight(3f).fillMaxWidth().then(panel))
                CollectionCard(board.summary, connection, Modifier.weight(2f).fillMaxWidth().then(panel))
            }
            Box(Modifier.weight(31f)) { OverviewLights(board.switches, connection, up, entry) }
        }
        Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
            val status = haStatusMessage(connection)
            if (status != null) {
                Text(status, style = HomeBody)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    board.noticeRows.forEach { notices ->
                        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                            notices.forEach { notice ->
                                Row(
                                    if (notice === board.notices.first() && notices.size > 1) Modifier.widthIn(max = 540.dp)
                                    else Modifier.weight(1f, fill = false),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    MdiIcon(notice.symbol(connection), size = 20.dp, color = OverviewAccent)
                                    val name = notice.name ?: connection.entities[notice.id]?.name.orEmpty()
                                    Text("$name  ${notice.value(connection)}", style = HomeBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EnergyCard(costs: List<Reading>, connection: HaConnection, modifier: Modifier) {
    val values = costs.map { it.value(connection) }
    val day = sharedCostDay(values)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.SpaceEvenly) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Energy", style = HomeHeading)
            if (day != null) Text(day, style = OverviewDetail, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        costs.forEachIndexed { index, cost ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val icon = cost.symbol(connection)
                MdiIcon(icon, size = 20.dp, color = if (icon.substringAfter(':') == "flash") SunYellow else Color(0xFFFFAD77))
                val label = cost.name ?: connection.entities[cost.id]?.name.orEmpty()
                val date = values[index].substringAfterLast(" · ", "")
                Column(Modifier.weight(1f)) {
                    Text(label, style = HomeBody, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (day == null && date.isNotBlank()) Text(date, style = OverviewDetail, color = dim, maxLines = 1)
                }
                Text(values[index].substringBeforeLast(" · "), style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CollectionCard(summary: Reading, connection: HaConnection, modifier: Modifier) {
    val value = summary.value(connection)
    val parts = value.split(" · ", ", ", limit = 2)
    Row(modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MdiIcon(summary.symbol(connection), size = 24.dp, color = summaryIconColor(connection.entities[summary.id]))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (parts.size == 2) Text(parts.first(), style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(parts.last(), style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
