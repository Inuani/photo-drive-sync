package com.photodrivesync.app

import com.photodrivesync.app.update.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    private val checker = UpdateChecker()

    @Test
    fun detectsNewerSemverTags() {
        assertTrue(checker.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(checker.isNewerVersion("v1.2.0", "1.1.9"))
        assertTrue(checker.isNewerVersion("v2.0.0", "1.9.9"))
    }

    @Test
    fun ignoresSameOrOlderVersions() {
        assertFalse(checker.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(checker.isNewerVersion("v0.9.5", "1.0.0"))
        assertFalse(checker.isNewerVersion("1.0.0", "1.0.0"))
    }
}
