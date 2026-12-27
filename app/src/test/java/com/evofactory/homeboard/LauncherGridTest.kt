package com.evofactory.homeboard

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherGridTest {
    private val apps = listOf("player", "music", "video", "radio")
    private val channels = listOf("channel:one", "channel:two", LiveChannelKey)

    @Test fun interleavesInOrderAndLeavesRemainingAppsAtTheEnd() {
        assertEquals(listOf("player", "channel:one", "music", "channel:two", "video", LiveChannelKey, "radio"),
            mixedTiles(apps, channels, emptyMap()))
    }

    @Test fun restoresPositionsAfterDashboardReconnectsOrChangesOrder() {
        val slots = mapOf(LiveChannelKey to 0, "channel:one" to 1, "channel:two" to 5)
        assertEquals(apps, mixedTiles(apps, emptyList(), slots))
        assertEquals(listOf(LiveChannelKey, "channel:one", "player", "music", "video", "channel:two", "radio"),
            mixedTiles(apps, channels.reversed(), slots))
    }

    @Test fun keepsEveryChannelWhenThereAreFewerApps() {
        assertEquals(channels, mixedTiles(emptyList(), channels, emptyMap()))
    }

    @Test fun collidingSlotsKeepDashboardOrder() {
        val slots = channels.associateWith { 1 }
        assertEquals(listOf("player") + channels + apps.drop(1), mixedTiles(apps, channels, slots))
    }
}
