package com.fluxdown.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNotificationPolicyTest {
    @Test fun choosesXiaomiBeforeLiveActivityOnlyWithAReadyPrivilegeMethod() {
        for (live in listOf(false, true)) {
            assertEquals(DownloadNotificationStyle.SuperIsland, downloadNotificationStyle(true, true, live))
        }
    }

    @Test fun absentIslandOrLostPrivilegeFallsBackToTheSupportedNativePresentation() {
        for (island in listOf(false, true)) {
            for (ready in listOf(false, true)) {
                if (island && ready) continue
                assertEquals(DownloadNotificationStyle.LiveActivity, downloadNotificationStyle(island, ready, true))
                assertEquals(DownloadNotificationStyle.Ordinary, downloadNotificationStyle(island, ready, false))
            }
        }
    }
}
