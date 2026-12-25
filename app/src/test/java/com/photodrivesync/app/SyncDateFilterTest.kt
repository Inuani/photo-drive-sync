package com.photodrivesync.app

import com.photodrivesync.app.data.SyncSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class SyncDateFilterTest {

    @Test
    fun parsesIsoDateToStartOfDayUtc() {
        val epochSec = SyncSettings.parseIsoDateToEpochSeconds("2026-12-23", ZoneOffset.UTC)
        assertEquals(1797984000L, epochSec)
    }

    @Test
    fun blankDateMeansNoCutoff() {
        assertEquals(0L, SyncSettings.parseIsoDateToEpochSeconds("", ZoneOffset.UTC))
        assertEquals("Toutes les dates", SyncSettings(syncFromDateIso = "").formattedSyncFromDate())
    }

    @Test
    fun defaultCutoffIsDec23_2026() {
        val settings = SyncSettings()
        assertEquals("2026-12-23", settings.syncFromDateIso)
        assertEquals("23/12/2026", settings.formattedSyncFromDate())
        assertTrue(settings.minEpochSeconds(ZoneOffset.UTC) > 0L)
    }
}
