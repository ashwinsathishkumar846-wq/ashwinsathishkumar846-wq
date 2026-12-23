package com.dualcam.data

import android.content.Context
import com.dualcam.core.session.ConnectTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ticket for returning to the current session after the app was restarted. It lives in app-private
 * storage that is excluded from backups, expires after 12 hours and is deleted when a session ends.
 */
@Singleton
class ResumeStore @Inject constructor(@ApplicationContext context: Context) {
    private val file = File(context.noBackupFilesDir, "resume.json")
    private val _target = MutableStateFlow(read())
    val target: StateFlow<ConnectTarget?> = _target.asStateFlow()

    private fun read(): ConnectTarget? = runCatching { Json.decodeFromString<ConnectTarget>(file.readText()) }
        .getOrNull()?.takeIf { it.expiresAt > System.currentTimeMillis() }

    suspend fun save(target: ConnectTarget?) {
        _target.value = target
        withContext(Dispatchers.IO) {
            if (target == null) file.delete() else runCatching { file.writeText(Json.encodeToString(target)) }
        }
    }
}
