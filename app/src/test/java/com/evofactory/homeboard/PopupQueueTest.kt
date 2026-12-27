package com.evofactory.homeboard

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PopupQueueTest {
    private val queue = PopupQueue()
    private fun send(text: String, tag: String? = null) =
        HaPopup(HaPushMessage(text, null, text, 0, tag), null).also(queue::offer)

    @Test fun replacementSurvivesThePreviousTimer() {
        val old = send("Two minutes", "timer")
        val update = send("One minute", "timer")
        val next = send("Mail arrived")
        queue.finish(old)
        assertSame(update, queue.current.value)
        queue.clear("timer")
        assertSame(next, queue.current.value)
        queue.finish(next)
        assertNull(queue.current.value)
    }

    @Test fun frequentUpdatesLetWaitingMessagesThrough() {
        send("Two minutes", "timer")
        val next = send("Mail arrived")
        val update = send("One minute", "timer")
        assertSame(next, queue.current.value)
        queue.finish(next)
        assertSame(update, queue.current.value)
    }

    @Test fun queuedUpdatesKeepTheirPlaceAndCanBeCleared() {
        val first = send("One")
        send("Two", "door")
        send("Three", "oven")
        val update = send("Four", "door")
        queue.clear("oven")
        assertSame(first, queue.current.value)
        queue.finish(first)
        assertSame(update, queue.current.value)
        queue.finish(update)
        assertNull(queue.current.value)
    }

    @Test fun burstKeepsVisibleItemAndOnlyThreeWaiting() {
        val first = send("One")
        send("Two")
        val remaining = listOf(send("Three"), send("Four"), send("Five"))
        for (item in listOf(first) + remaining) {
            assertSame(item, queue.current.value)
            queue.finish(item)
        }
        assertNull(queue.current.value)
    }
}
