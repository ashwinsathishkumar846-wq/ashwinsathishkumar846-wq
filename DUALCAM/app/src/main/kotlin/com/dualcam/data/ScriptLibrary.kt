package com.dualcam.data

import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.ScriptPayload
import com.dualcam.core.prompter.SharedPrompter
import javax.inject.Inject
import javax.inject.Singleton

/** Keeps the active script of either role across restarts. */
@Singleton
class ScriptLibrary @Inject constructor(
    private val dao: ScriptDao,
    private val settings: SettingsRepository,
) {
    val scripts = dao.all()

    suspend fun find(id: String) = dao.find(id)

    /** Loads the script that was active when the app was last used. */
    suspend fun restoreInto(prompter: SharedPrompter, role: DeviceRole) {
        val s = settings.current()
        val e = s.activeScriptId?.let { dao.find(it) } ?: return
        prompter.receive(ScriptPayload(e.id, maxOf(1, s.activeScriptVersion), e.title, e.language, e.text, role))
    }

    /** Stores a script that became active, whether it was chosen here or on the other phone. */
    suspend fun remember(p: ScriptPayload) {
        val old = dao.find(p.scriptId)
        if (old == null || old.text != p.text || old.title != p.title || old.language != p.language) {
            dao.save(ScriptEntity(p.scriptId, p.title, p.language, p.text, System.currentTimeMillis()))
        }
        settings.update { it.copy(activeScriptId = p.scriptId, activeScriptVersion = p.version) }
    }
}
