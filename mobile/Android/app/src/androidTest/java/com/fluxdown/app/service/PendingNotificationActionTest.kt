package com.fluxdown.app.service

import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import junit.framework.TestCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class PendingNotificationActionTest : TestCase() {
    fun testRecreationDuringReadinessWaitReplaysPendingTapOnce() = runBlocking {
        val state = SavedStateHandle()
        val retained = PendingNotificationAction(state)
        retained.accept(Intent(NotificationIntents.ACTION_SHARE).putExtra(NotificationIntents.EXTRA_TASK, "task-one"))
        val ready = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var dispatched = 0
        val oldActivity = launch {
            started.complete(Unit)
            ready.await()
            dispatched++
            retained.consume(retained.revision)
        }
        started.await()
        oldActivity.cancelAndJoin()
        assertNotNull(retained.pending)
        // A replacement Activity receives the retained model or a model restored from its saved state.
        val replacement = PendingNotificationAction(state)
        val replay = launch {
            val pending = replacement.pending ?: return@launch
            val revision = replacement.revision
            ready.await()
            assertEquals("task-one", pending.getStringExtra(NotificationIntents.EXTRA_TASK))
            dispatched++
            replacement.consume(revision)
        }
        ready.complete(Unit)
        replay.join()
        assertEquals(1, dispatched)
        assertNull(replacement.pending)
        assertNull(PendingNotificationAction(state).pending)
    }

    fun testOlderCompletionCannotConsumeANewerNotification() {
        val requests = PendingNotificationAction(SavedStateHandle())
        requests.accept(Intent(NotificationIntents.ACTION_OPEN_FILE))
        val older = requests.revision
        requests.accept(Intent(NotificationIntents.ACTION_SHARE))
        requests.consume(older)
        assertEquals(NotificationIntents.ACTION_SHARE, requests.pending?.action)
        requests.consume(requests.revision)
        assertNull(requests.pending)
    }
}
