package com.dualcam

import com.dualcam.data.SettingsRepository
import com.dualcam.primary.PrimarySession
import com.dualcam.secondary.SecondarySession
import com.dualcam.speech.VoskEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets instrumented tests reach the running sessions. Not part of release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugAccess {
    fun primary(): PrimarySession
    fun secondary(): SecondarySession
    fun settings(): SettingsRepository
    fun engine(): VoskEngine
}
