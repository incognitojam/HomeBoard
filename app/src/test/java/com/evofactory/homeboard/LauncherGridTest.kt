package com.evofactory.homeboard

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherGridTest {
    private val apps = listOf("player", "music", "video", "radio")
    private val channels = listOf("channel:one", "channel:two", "channel:nhk")

    @Test fun interleavesInOrderAndLeavesRemainingAppsAtTheEnd() {
        assertEquals(listOf("player", "channel:one", "music", "channel:two", "video", "channel:nhk", "radio"),
            mixedTiles(apps, channels, emptyMap()))
    }

    @Test fun restoresPositionsAfterDashboardReconnectsOrChangesOrder() {
        val slots = mapOf("channel:nhk" to 0, "channel:one" to 1, "channel:two" to 5)
        assertEquals(apps, mixedTiles(apps, emptyList(), slots))
        assertEquals(listOf("channel:nhk", "channel:one", "player", "music", "video", "channel:two", "radio"),
            mixedTiles(apps, channels.reversed(), slots))
    }

    @Test fun addingRtLeavesSavedChannelsInPlace() {
        val installed = apps + listOf("news", "games")
        val slots = mapOf("channel:nhk" to 2, "channel:one" to 7, "channel:two" to 8)
        val before = listOf("player", "music", "channel:nhk", "video", "radio", "news", "games", "channel:one", "channel:two")
        assertEquals(before, mixedTiles(installed, channels, slots))
        assertEquals(before + "channel:rt", mixedTiles(installed, channels + "channel:rt", slots))
    }

    @Test fun keepsEveryChannelWhenThereAreFewerApps() {
        assertEquals(channels, mixedTiles(emptyList(), channels, emptyMap()))
    }

    @Test fun collidingSlotsKeepDashboardOrder() {
        val slots = channels.associateWith { 1 }
        assertEquals(listOf("player") + channels + apps.drop(1), mixedTiles(apps, channels, slots))
    }
}
