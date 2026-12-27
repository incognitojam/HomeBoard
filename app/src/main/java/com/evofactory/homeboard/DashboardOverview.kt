package com.evofactory.homeboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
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
)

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
        val panel = Modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(68f).then(panel).padding(horizontal = 14.dp), verticalArrangement = Arrangement.SpaceEvenly) {
                val id = board.weather
                WeatherReading(connection.entities[id], connection.hourly[id], connection.daily[id], board.rainEntity?.let { connection.entities[it] }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MdiIcon(board.indoor.first().symbol(connection), size = 24.dp, color = MaterialTheme.colorScheme.onSurface)
                        Text(board.indoor.joinToString(" · ") { it.value(connection) }, style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                val costs = board.costs.map { it.value(connection) }
                val day = sharedCostDay(costs)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    board.costs.forEachIndexed { index, cost ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val icon = cost.symbol(connection)
                            MdiIcon(icon, size = 24.dp, color = if (icon.substringAfter(':') == "flash") SunYellow else Color(0xFFFFAD77))
                            val price = if (day == null) costs[index] else costs[index].substringBeforeLast(" · ")
                            Text(price, style = HomeHeading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (day != null) Text(day, style = HomeBody, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box(Modifier.weight(32f)) { OverviewLights(board.switches, connection, up, entry) }
        }
        val status = haStatusMessage(connection)
        if (status != null) {
            Box(Modifier.fillMaxWidth().height(50.dp), contentAlignment = Alignment.Center) { Text(status, style = HomeBody) }
            return@Column
        }
        Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MdiIcon(board.summary.symbol(connection), size = 24.dp, color = summaryIconColor(connection.entities[board.summary.id]))
                Text(board.summary.value(connection), style = HomeBody, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (board.notices.isNotEmpty()) Column(Modifier.weight(2f, fill = false)) {
                // Give the first notice its natural width so a long alert keeps its location text.
                val split = if (board.notices.size <= 2) 1 else 2
                for (row in listOf(board.notices.take(split), board.notices.drop(split))) {
                    if (row.isEmpty()) continue
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally)) {
                        row.forEach { notice ->
                            Row(
                                Modifier.height(25.dp).then(
                                    if (notice === board.notices.first()) Modifier else Modifier.weight(1f, fill = false)
                                ),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MdiIcon(notice.symbol(connection), color = OverviewAccent)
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
