package com.openakorn.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadOnlyResumePolicyTest {
    private val savedBle = LastConnection(GrillProfileTransport.BLUETOOTH, "Akorn-123456")

    @Test
    fun `resumes only a previously live valid connection after process recreation`() {
        assertTrue(ReadOnlyResumePolicy.shouldResume(true, savedBle, "old-process", "new-process", 17, 17))
        assertTrue(ReadOnlyResumePolicy.shouldResume(true, savedBle, null, "new-process", 17, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(false, savedBle, "old-process", "new-process", 17, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, null, "old-process", "new-process", 17, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, savedBle, "same-process", "same-process", 17, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, savedBle, "old-process", "new-process", 16, 17))
    }

    @Test
    fun `does not resume an invalid or unknown saved endpoint`() {
        val invalid = LastConnection(GrillProfileTransport.WIFI_TCP, "8.8.8.8")
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, invalid, "old-process", "new-process", 17, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, savedBle, "old-process", "new-process", null, 17))
        assertFalse(ReadOnlyResumePolicy.shouldResume(true, savedBle, "old-process", "new-process", -1, -1))
    }
}
