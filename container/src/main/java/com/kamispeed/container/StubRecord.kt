package com.kamispeed.container

import android.content.ComponentName
import android.content.Intent

data class StubRecord(
    val token: Long,
    val guest: GuestApp,
    val stub: ComponentName,
    val targetIntent: Intent,
    val activityClass: String,
    val isLauncherActivity: Boolean,
    var started: Boolean = false,
)
