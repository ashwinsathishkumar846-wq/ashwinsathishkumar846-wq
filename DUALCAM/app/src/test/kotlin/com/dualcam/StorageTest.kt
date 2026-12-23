package com.dualcam

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dualcam.camera.RecordingVerifier
import com.dualcam.core.camera.VideoResolution
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.session.AuthMethod
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.Endpoint
import com.dualcam.data.AppDatabase
import com.dualcam.data.PromptPosition
import com.dualcam.data.PrompterStyle
import com.dualcam.data.ResumeStore
import com.dualcam.data.ScriptEntity
import com.dualcam.data.ScriptLibrary
import com.dualcam.data.SessionEntity
import com.dualcam.data.SettingsRepository
import com.dualcam.speech.ModelCatalog
import com.dualcam.speech.Unzip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
@Config(application = android.app.Application::class)
class StorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun database() = Room.databaseBuilder(context, AppDatabase::class.java, "test.db").build()

    /** Opens the store, runs [block] and closes it completely, as a process restart would. */
    private fun <T> settings(file: File, block: suspend (SettingsRepository) -> T): T = runBlocking {
        val job = Job()
        try { block(SettingsRepository(PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file })) } finally { job.cancelAndJoin() }
    }

    @Test fun `scripts survive a restart and can be renamed and deleted`() = runBlocking {
        val script = ScriptEntity("a", "Intro", "hi", "नमस्ते दुनिया. Second line.", 5)
        database().run { scripts().save(script); scripts().save(script.copy(id = "b", updatedAt = 9)); close() }
        database().run {
            assertEquals(listOf("b", "a"), scripts().all().first().map { it.id })
            assertEquals(script, scripts().find("a"))
            scripts().rename("a", "Opening", 20)
            assertEquals("Opening", scripts().find("a")?.title)
            scripts().delete("b")
            assertEquals(1, scripts().all().first().size)
            close()
        }
    }

    @Test fun `sessions count their recordings`() = runBlocking {
        val db = database()
        db.sessions().save(SessionEntity("s", DeviceRole.PRIMARY, "Phone B", 1, 1))
        db.sessions().touch("s", 50, 1); db.sessions().touch("s", 60, 1)
        assertEquals(SessionEntity("s", DeviceRole.PRIMARY, "Phone B", 1, 60, 2), db.sessions().recent().first().single())
        db.close()
    }

    @Test fun `settings and the installation id survive a restart`() {
        val f = File(tmp.root, "s.preferences_pb")
        val style = PrompterStyle(false, 40f, 0.1f, 0.9f, PromptPosition.BOTTOM, true)
        val id = settings(f) { r -> r.update { it.copy(lastRole = DeviceRole.SECONDARY, resolution = VideoResolution.UHD, fps = 24, prompter = style, deviceName = "Tripod") }; r.clientId() }
        settings(f) { r ->
            val s = r.current()
            assertEquals(DeviceRole.SECONDARY to VideoResolution.UHD, s.lastRole to s.resolution)
            assertEquals(style, s.prompter)
            assertEquals("Tripod", s.deviceName)
            assertEquals(id, r.clientId())
        }
    }

    @Test fun `the active script comes back after a restart and a newer one from the other phone wins`() {
        val f = File(tmp.root, "t.preferences_pb")
        val db = database()
        val before = SharedPrompter(DeviceRole.PRIMARY)
        settings(f) { r -> ScriptLibrary(db.scripts(), r).remember(before.activate("x", "T", "en", "One two three.")) }
        settings(f) { r ->
            val after = SharedPrompter(DeviceRole.SECONDARY)
            ScriptLibrary(db.scripts(), r).restoreInto(after, DeviceRole.SECONDARY)
            assertEquals("One two three.", after.state.value.script?.text)
            assertEquals(before.state.value.script?.version, after.state.value.script?.version)
            assertTrue(after.receive(after.state.value.script!!.copy(scriptId = "y", version = after.state.value.script!!.version + 1)))
        }
        db.close()
    }

    @Test fun `the resume ticket is stored privately and expires`() = runBlocking {
        val t = ConnectTarget(listOf(Endpoint("192.168.1.2", 47820)), AuthMethod.RESUME, "secret", "sid", "Tripod", System.currentTimeMillis() + 60_000)
        ResumeStore(context).save(t)
        assertEquals(t, ResumeStore(context).target.value)
        assertTrue(File(context.noBackupFilesDir, "resume.json").exists())
        ResumeStore(context).save(t.copy(expiresAt = System.currentTimeMillis() - 1))
        assertNull(ResumeStore(context).target.value)
        ResumeStore(context).save(null)
        assertFalse(File(context.noBackupFilesDir, "resume.json").exists())
    }

    @Test fun `model archives cannot write outside their folder`() = runBlocking {
        fun zip(name: String) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry(name)); z.write(byteArrayOf(1, 2)); z.closeEntry() } }.toByteArray().inputStream()
        val into = tmp.newFolder("into")
        Unzip.extract(zip("model/conf/a.conf"), into)
        assertEquals(2, File(into, "model/conf/a.conf").length())
        for (bad in listOf("../evil", "model/../../evil", "../into-other/x")) {
            try { Unzip.extract(zip(bad), into); fail(bad) } catch (_: IOException) { }
        }
        assertFalse(File(tmp.root, "evil").exists())
    }

    @Test fun `every language finds a model with a checksum`() {
        assertEquals("en-IN", ModelCatalog.forLanguage("en-in")?.language)
        assertEquals("fr", ModelCatalog.forLanguage("fr-CA")?.language)
        assertNull(ModelCatalog.forLanguage("xx"))
        ModelCatalog.models.forEach { assertTrue(it.name, it.md5.matches(Regex("[0-9a-f]{32}")) && it.bytes > 1_000_000 && it.url.startsWith("https://")) }
        assertEquals(ModelCatalog.models.size, ModelCatalog.models.map { it.name }.toSet().size)
    }

    @Test fun `a recording that differs from the request is reported`() {
        fun w(width: Int, height: Int, fps: Float, audio: Boolean, ms: Long = 10_000) = RecordingVerifier.warnings(width, height, fps, ms, audio, VideoResolution.FHD, 30, true)
        assertEquals(emptyList<String>(), w(1920, 1080, 29.9f, true))
        assertEquals("portrait files are stored rotated", emptyList<String>(), w(1080, 1920, 30f, true))
        assertEquals(1, w(1280, 720, 30f, true).size)
        assertEquals(1, w(1920, 1080, 15f, true).size)
        assertEquals(1, w(1920, 1080, 30f, false).size)
        assertEquals("too short to judge the rate", emptyList<String>(), w(1920, 1080, 5f, true, ms = 500))
    }
}
