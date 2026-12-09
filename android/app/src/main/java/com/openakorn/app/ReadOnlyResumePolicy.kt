package com.openakorn.app

/** Resume only a previously live, explicitly selected monitor after a process restart. */
object ReadOnlyResumePolicy {
    fun shouldResume(
        resumeIntent: Boolean,
        connection: LastConnection?,
        savedProcessId: String?,
        currentProcessId: String,
        savedBootCount: Int?,
        currentBootCount: Int,
        savedActivitySession: Boolean = false,
    ): Boolean = resumeIntent &&
        connection?.isValid() == true &&
        (savedProcessId != currentProcessId || savedActivitySession) &&
        savedBootCount != null &&
        savedBootCount >= 0 &&
        savedBootCount == currentBootCount
}
