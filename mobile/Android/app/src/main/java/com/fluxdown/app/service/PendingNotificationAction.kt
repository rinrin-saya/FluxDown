package com.fluxdown.app.service

import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel

/** Retains an unconsumed notification tap across Activity recreation and saved-state restoration. */
internal class PendingNotificationAction(private val state: SavedStateHandle) : ViewModel() {
    val pending: Intent? get() = state[KEY_PENDING]
    val revision: Long get() = state[KEY_REVISION] ?: 0L

    fun accept(intent: Intent) {
        state[KEY_REVISION] = revision + 1
        state[KEY_PENDING] = Intent(intent)
    }

    fun consume(expectedRevision: Long) {
        if (revision == expectedRevision) clear()
    }

    fun clear() {
        state[KEY_PENDING] = null
    }

    private companion object {
        const val KEY_PENDING = "notification.pendingIntent"
        const val KEY_REVISION = "notification.pendingRevision"
    }
}
