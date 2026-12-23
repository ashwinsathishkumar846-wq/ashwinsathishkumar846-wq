package com.dualcam.ui.screens

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dualcam.core.prompter.AutoScroller
import com.dualcam.core.prompter.CursorSource
import com.dualcam.core.prompter.DeviceRole
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.text.WordSplitter
import com.dualcam.data.PrompterStyle
import com.dualcam.data.ScriptEntity
import com.dualcam.speech.ModelCatalog
import com.dualcam.ui.Draft
import com.dualcam.ui.EditorViewModel
import com.dualcam.ui.Icons
import com.dualcam.ui.LabeledSlider
import com.dualcam.ui.Palette
import com.dualcam.ui.PrimaryButton
import com.dualcam.ui.QuietButton
import com.dualcam.ui.RoundIcon
import com.dualcam.ui.ScriptsViewModel
import com.dualcam.ui.Teleprompter
import com.dualcam.ui.TopBar
import kotlinx.coroutines.delay

@Composable
fun ScriptsScreen(onBack: () -> Unit, onEdit: (String) -> Unit, onUsed: () -> Unit, vm: ScriptsViewModel = hiltViewModel()) {
    val scripts by vm.scripts.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    ScriptsContent(scripts, active, onBack, onEdit, { vm.use(it); onUsed() }, vm::rename, vm::delete)
}

@Composable
fun ScriptsContent(scripts: List<ScriptEntity>?, active: String?, onBack: () -> Unit, onEdit: (String) -> Unit, onUse: (ScriptEntity) -> Unit, onRename: (String, String) -> Unit, onDelete: (String) -> Unit) {
    var renaming by remember { mutableStateOf<ScriptEntity?>(null) }
    var deleting by remember { mutableStateOf<ScriptEntity?>(null) }
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar("Scripts", onBack) { RoundIcon(Icons.Add, "New script", { onEdit("new") }) }
        if (scripts?.isEmpty() == true) Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Write or paste what you want to say", style = MaterialTheme.typography.titleMedium)
            PrimaryButton("New script", { onEdit("new") }, icon = Icons.Add)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(scripts.orEmpty(), key = { it.id }) { s ->
                val shape = MaterialTheme.shapes.large
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(Palette.charcoal).border(1.dp, if (s.id == active) Palette.amber.copy(alpha = 0.5f) else Palette.line, shape)
                        .clickable(role = Role.Button) { onEdit(s.id) }.padding(start = 18.dp, end = 10.dp, top = 16.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.text.trim().replace('\n', ' '), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Palette.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (s.id == active) "On the teleprompter" else ModelCatalog.label(s.language), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = if (s.id == active) Palette.amber else Palette.dim)
                        RoundIcon(Icons.Edit, "Rename ${s.title}", { renaming = s })
                        RoundIcon(Icons.Delete, "Delete ${s.title}", { deleting = s })
                        PrimaryButton("Use", { onUse(s) })
                    }
                }
            }
        }
    }
    renaming?.let { s ->
        var title by remember(s) { mutableStateOf(s.title) }
        AlertDialog({ renaming = null }, title = { Text("Rename script") }, text = { OutlinedTextField(title, { title = it.take(80) }, singleLine = true, label = { Text("Title") }) },
            confirmButton = { TextButton({ onRename(s.id, title); renaming = null }) { Text("Rename", color = Palette.amber) } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel", color = Palette.text) } }, containerColor = Palette.charcoal)
    }
    deleting?.let { s ->
        AlertDialog({ deleting = null }, title = { Text("Delete “${s.title}”?") }, text = { Text("The script is removed from this phone. This cannot be undone.", color = Palette.dim) },
            confirmButton = { TextButton({ onDelete(s.id); deleting = null }) { Text("Delete", color = Palette.tally) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep", color = Palette.text) } }, containerColor = Palette.charcoal)
    }
}

@Composable
fun EditorScreen(onBack: () -> Unit, onUsed: () -> Unit, vm: EditorViewModel = hiltViewModel()) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    var preview by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }
    // Leaving never loses work: the draft is stored on the way out and when the app is hidden.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (draft.changed) vm.save() }
    val leave = { if (draft.changed) vm.save(); onBack() }
    BackHandler { if (preview) preview = false else leave() }
    if (preview) return PrompterPreview(draft.text) { preview = false }
    EditorContent(
        draft, onEdit = vm::edit, onBack = leave, onPreview = { preview = true }, onOpen = { open.launch(arrayOf("text/*")) }, onSave = { vm.save() }, onUse = { vm.save(use = true); onUsed() },
        onPaste = {
            val clip = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (clip.isNotEmpty()) vm.edit { d -> d.copy(text = (if (d.text.isBlank()) clip else d.text.trimEnd() + "\n\n" + clip).take(EditorViewModel.MAX_CHARS)) }
        },
    )
}

@Composable
fun EditorContent(d: Draft, onEdit: ((Draft) -> Draft) -> Unit, onBack: () -> Unit, onPreview: () -> Unit, onOpen: () -> Unit, onSave: () -> Unit, onUse: () -> Unit, onPaste: () -> Unit) {
    var languages by remember { mutableStateOf(false) }
    val words = remember(d.text) { WordSplitter.split(d.text).size }
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))) {
        TopBar(if (d.title.isBlank()) "New script" else d.title, onBack) {
            RoundIcon(Icons.Eye, "Preview teleprompter", onPreview, enabled = words > 0)
            RoundIcon(Icons.Check, "Save", onSave, enabled = d.changed, active = d.changed)
        }
        Column(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(d.title, { t -> onEdit { it.copy(title = t.take(80)) } }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Paste", onPaste, icon = Icons.Paste)
                QuietButton("Open", onOpen, icon = Icons.Open)
                Box {
                    QuietButton(ModelCatalog.label(d.language), { languages = true })
                    DropdownMenu(languages, { languages = false }, containerColor = Palette.raised) {
                        ModelCatalog.models.forEach { m -> DropdownMenuItem({ Text(m.label) }, { onEdit { it.copy(language = m.language) }; languages = false }) }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.large).background(Palette.charcoal).border(1.dp, Palette.line, MaterialTheme.shapes.large)) {
                BasicTextField(
                    d.text, { t -> onEdit { it.copy(text = t.take(EditorViewModel.MAX_CHARS)) } }, Modifier.fillMaxSize().padding(18.dp).semantics { contentDescription = "Script text" },
                    textStyle = MaterialTheme.typography.bodyLarge, cursorBrush = SolidColor(Palette.amber),
                )
                if (d.text.isEmpty()) Text("Type or paste your script here", Modifier.padding(18.dp), style = MaterialTheme.typography.bodyLarge, color = Palette.dim)
            }
            Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                val seconds = words * 60 / AutoScroller.DEFAULT_WPM
                Text("$words words, about ${seconds / 60}:${"%02d".format(seconds % 60)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
                PrimaryButton("Save and use", onUse, enabled = words > 0)
            }
        }
    }
}

/** Rehearsal on this phone only. Uses the same view and scrolling as a real session. */
@Composable
private fun PrompterPreview(text: String, onClose: () -> Unit) {
    val prompter = remember(text) { SharedPrompter(DeviceRole.PRIMARY).apply { activate("preview", "", "en", text) } }
    val state by prompter.state.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(true) }
    var speed by rememberSaveable { mutableIntStateOf(AutoScroller.DEFAULT_WPM) }
    LaunchedEffect(running, prompter) {
        val scroller = AutoScroller()
        while (running) {
            delay(100)
            val n = scroller.advance(android.os.SystemClock.elapsedRealtime(), speed)
            if (n > 0) prompter.move(prompter.state.value.cursor.tokenIndex + n, CursorSource.AUTO)
            if (prompter.state.value.let { it.cursor.tokenIndex >= it.index.words.size }) running = false
        }
    }
    Column(Modifier.fillMaxSize().background(Palette.ink).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar("Preview", onClose) {
            RoundIcon(Icons.Top, "Back to the start", { prompter.move(0, CursorSource.MANUAL) })
            RoundIcon(if (running) Icons.Pause else Icons.Play, if (running) "Pause" else "Play", { running = !running }, active = running)
        }
        Teleprompter(state, PrompterStyle(fontSize = 32f), { prompter.move(it, CursorSource.MANUAL) }, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp))
        LabeledSlider("Speed", speed.toFloat(), AutoScroller.MIN_WPM.toFloat()..AutoScroller.MAX_WPM.toFloat(), { speed = it.toInt() }, Modifier.padding(20.dp)) { "${it.toInt()} words/min" }
    }
}
