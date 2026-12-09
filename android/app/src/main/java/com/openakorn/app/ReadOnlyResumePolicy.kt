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
    ): Boolean = resumeIntent &&
        connection?.isValid() == true &&
        savedProcessId != currentProcessId &&
        savedBootCount != null &&
        savedBootCount >= 0 &&
        savedBootCount == currentBootCount
}
