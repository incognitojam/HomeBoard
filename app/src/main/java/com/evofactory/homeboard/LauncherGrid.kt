package com.evofactory.homeboard

internal const val LiveChannelKey = "channel:nhk"

internal fun DashboardOverview.channelKeys(): List<String> {
    val keys = actions.ids.takeWhile(::isHaAction).mapIndexed { index, id ->
        "channel:$id:${actions.ids.take(index).count { it == id }}"
    }.toMutableList()
    if (nhkLive) keys.add(2, LiveChannelKey)
    return keys
}

// App order still belongs to Android. Only the channel positions need saving separately.
internal fun mixedTiles(apps: List<String>, channels: List<String>, slots: Map<String, Int>): List<String> {
    val result = apps.toMutableList()
    val positions = channels.mapIndexed { index, key -> key to (slots[key] ?: (2 * index + 1)) }
    var next = 0
    for ((key, position) in positions.sortedBy { it.second }) {
        val index = position.coerceIn(next, result.size)
        result.add(index, key)
        next = index + 1
    }
    return result
}
