package com.dualcam.speech

import android.content.Context
import android.net.Uri
import com.dualcam.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ModelState {
    data object NotInstalled : ModelState
    data class Downloading(val progress: Float) : ModelState
    data object Installing : ModelState
    data object Installed : ModelState
    data class Failed(val message: String) : ModelState
}

/** Downloads, verifies, stores and removes offline speech models. */
@Singleton
class ModelRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
) {
    private val root = File(context.filesDir, "speech-models")
    private val jobs = HashMap<String, Job>()
    private val _states = MutableStateFlow(ModelCatalog.models.associate { it.name to (if (isInstalled(it)) ModelState.Installed else ModelState.NotInstalled) })
    val states: StateFlow<Map<String, ModelState>> = _states.asStateFlow()

    private fun isInstalled(m: SpeechModel) = File(root, m.name).isDirectory

    /**
     * The installed model for a language, or null when one still has to be downloaded. Any variant
     * will do: a script marked English (US) is followed with the English (India) model when that is
     * the one on this phone.
     */
    fun installedFor(language: String): SpeechModel? =
        ModelCatalog.forLanguage(language)?.takeIf(::isInstalled) ?: ModelCatalog.variants(language).firstOrNull(::isInstalled)

    fun directory(language: String): File? = installedFor(language)?.let { File(root, it.name) }

    /** Language for a new script: the last choice when it can be followed, or else what is installed. */
    fun languageForNewScript(last: String): String = installedFor(last)?.language
        ?: ModelCatalog.models.firstOrNull(::isInstalled)?.language
        ?: last

    fun download(m: SpeechModel) = run(m) { zip ->
        val c = URL(m.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw IOException("The model server answered ${c.responseCode}.")
            c.inputStream.use { copy(it, zip, m) }
        } finally {
            c.disconnect()
        }
    }

    /** Installs a model file that was copied to the phone, for phones without internet access. */
    fun import(m: SpeechModel, uri: Uri) = run(m) { zip ->
        (context.contentResolver.openInputStream(uri) ?: throw IOException("The file cannot be opened.")).use { copy(it, zip, m) }
    }

    private fun run(m: SpeechModel, fetch: suspend (File) -> Unit) {
        if (jobs[m.name]?.isActive == true) return
        jobs[m.name] = scope.launch {
            set(m, ModelState.Downloading(0f))
            val zip = File(context.cacheDir, "${m.name}.zip")
            try {
                withContext(Dispatchers.IO) {
                    if (context.filesDir.usableSpace < m.bytes * 4) throw IOException("Not enough free storage for this model.")
                    fetch(zip)
                    set(m, ModelState.Installing)
                    if (md5(zip) != m.md5) throw IOException("The file is damaged or is a different model. Nothing was installed.")
                    install(m, zip)
                }
                set(m, ModelState.Installed)
            } catch (e: CancellationException) {
                set(m, ModelState.NotInstalled)
                throw e
            } catch (e: IOException) {
                val offline = e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException
                set(m, ModelState.Failed(if (offline) "No internet connection. The model has to be downloaded once." else e.message ?: "The download failed."))
            } finally {
                zip.delete()
            }
        }
    }

    fun cancel(m: SpeechModel) { jobs.remove(m.name)?.cancel() }

    fun delete(m: SpeechModel) {
        scope.launch {
            withContext(Dispatchers.IO) { File(root, m.name).deleteRecursively() }
            set(m, ModelState.NotInstalled)
        }
    }

    private fun set(m: SpeechModel, s: ModelState) = _states.update { it + (m.name to s) }

    private suspend fun copy(from: InputStream, to: File, m: SpeechModel) {
        var done = 0L
        var shown = 0f
        to.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = from.read(buffer)
                if (n < 0) break
                done += n
                if (done > m.bytes) throw IOException("The file is larger than expected. Nothing was installed.")
                out.write(buffer, 0, n)
                val p = done.toFloat() / m.bytes
                if (p - shown >= 0.01f) { shown = p; set(m, ModelState.Downloading(p)) }
            }
        }
    }

    private fun md5(f: File): String {
        val d = MessageDigest.getInstance("MD5") // the checksum the publisher provides
        f.inputStream().use { s ->
            val b = ByteArray(64 * 1024)
            while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Unpacks next to the final place and renames at the end, so a half-installed model is never used. */
    private suspend fun install(m: SpeechModel, zip: File) {
        val tmp = File(root, "${m.name}.tmp").apply { deleteRecursively(); mkdirs() }
        try {
            Unzip.extract(zip.inputStream(), tmp) { currentCoroutineContext().ensureActive() }
            val content = tmp.listFiles()?.singleOrNull { it.isDirectory } ?: tmp
            val target = File(root, m.name)
            target.deleteRecursively()
            if (!content.renameTo(target)) throw IOException("The model could not be stored.")
        } finally {
            tmp.deleteRecursively()
        }
    }
}

object Unzip {
    suspend fun extract(input: InputStream, into: File, checkpoint: suspend () -> Unit = {}) {
        val base = into.canonicalPath + File.separator
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                checkpoint()
                val f = File(into, e.name)
                if (!(f.canonicalPath + File.separator).startsWith(base)) throw IOException("The archive contains an unsafe path.")
                if (e.isDirectory) f.mkdirs() else {
                    f.parentFile?.mkdirs()
                    f.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }
}
