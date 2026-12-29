package com.evofactory.homeboard

internal fun DashboardOverview.channelKeys(): List<String> {
    val keys = actions.ids.takeWhile(::isHaAction).mapIndexed { index, id ->
        "channel:$id:${actions.ids.take(index).count { it == id }}"
    }.toMutableList()
    keys.addAll(2, liveChannels.map { it.key })
    return keys
}

// App order still belongs to Android. Only the channel positions need saving separately.
internal fun mixedTiles(apps: List<String>, channels: List<String>, slots: Map<String, Int>): List<String> {
    val result = apps.toMutableList()
    // New channels take the next free spot if their usual position is already saved.
    val reserved = channels.mapNotNull { slots[it] }.toMutableSet()
    val positions = channels.mapIndexed { index, key ->
        var position = slots[key] ?: (2 * index + 1)
        if (key !in slots) {
            while (position in reserved) position++
            reserved.add(position)
        }
        key to position
    }
    var next = 0
    for ((key, position) in positions.sortedBy { it.second }) {
        val index = position.coerceIn(next, result.size)
        result.add(index, key)
        next = index + 1
    }
    return result
}
