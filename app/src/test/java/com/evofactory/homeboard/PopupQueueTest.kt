package com.evofactory.homeboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PopupQueueTest {
    private val dashboard = MutableStateFlow(false)
    private val queue = PopupQueue(dashboard)
    private fun send(text: String, tag: String? = null) =
        HaPopup(HaPushMessage(text, null, text, 0, tag), null).also(queue::offer)

    @Test fun homeDismissesCurrentAndDropsWaitingAndNewMessages() = runBlocking {
        val shown = CompletableDeferred<HaPopup>()
        val closed = CompletableDeferred<Unit>()
        val display = launch {
            queue.display { popup ->
                shown.complete(popup)
                try {
                    awaitCancellation()
                } finally {
                    closed.complete(Unit)
                }
            }
        }
        withTimeout(3_000) {
            val first = send("First")
            assertSame(first, shown.await())
            send("Waiting")
            dashboard.value = true
            closed.await()
            queue.current.first { it == null }
            send("At home")
            assertNull(queue.current.value)
            dashboard.value = false
            val fresh = send("Away again")
            assertSame(fresh, queue.current.value)
        }
        display.cancelAndJoin()
    }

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
