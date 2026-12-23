package com.dualcam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dualcam.core.prompter.SharedPrompter
import com.dualcam.core.text.ScriptIndex
import com.dualcam.data.PrompterStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp

/**
 * The script, scrolled so that the next word to be spoken stays on the reading line. Movement is
 * animated on this phone; the other phone only sends positions.
 *
 * Dragging or tapping a word calls [onMoveTo] with the word that should be spoken next.
 */
@Composable
fun Teleprompter(state: SharedPrompter.State, style: PrompterStyle, onMoveTo: (Int) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.clip(shape).background(Color.Black.copy(alpha = style.plateOpacity)).semantics { contentDescription = "Teleprompter" }) {
        key(state.script?.scriptId, state.script?.version) { Page(state, style, onMoveTo) }
        Box(
            Modifier.align(Alignment.BottomStart).padding(start = 22.dp, end = 22.dp, bottom = 9.dp).fillMaxWidth(state.index.progress(state.cursor.tokenIndex).coerceAtLeast(0.001f))
                .height(2.dp).background(Palette.amber.copy(alpha = 0.8f)),
        )
    }
}

@Composable
private fun Page(state: SharedPrompter.State, style: PrompterStyle, onMoveTo: (Int) -> Unit) {
    val index = state.index
    val list = remember { LazyListState(firstVisibleItemIndex = state.cursor.sentenceIndex) }
    val layouts = remember { HashMap<Int, TextLayoutResult>() }
    val word by rememberUpdatedState(state.cursor.tokenIndex)
    val move by rememberUpdatedState(onMoveTo)
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var byHand by remember { mutableStateOf(false) }

    // Hand: report where the reading line is while the text moves, and once more at the end.
    LaunchedEffect(dragged) {
        if (dragged) byHand = true
        else if (byHand) {
            snapshotFlow { list.isScrollInProgress }.first { !it }
            wordAtReadingLine(list, layouts, index)?.let { if (it != word) move(it) }
            delay(200)
            byHand = false
        }
    }
    LaunchedEffect(byHand) {
        while (byHand) {
            delay(120)
            if (list.isScrollInProgress) wordAtReadingLine(list, layouts, index)?.let { if (it != word) move(it) }
        }
    }

    // Position changed: glide there. The speed depends on the distance only, so new positions that
    // arrive on the way do not cause a jolt.
    LaunchedEffect(style.fontSize) {
        snapshotFlow { word to byHand }.collectLatest { (w, hand) ->
            if (hand || index.isEmpty) return@collectLatest
            try {
                val sentence = index.sentenceOfWord(w)
                val visible = list.layoutInfo.visibleItemsInfo
                if (visible.none { it.index == sentence }) {
                    val near = abs((visible.firstOrNull()?.index ?: 0) - sentence) < 12
                    if (near && visible.isNotEmpty()) list.animateScrollToItem(sentence) else list.scrollToItem(sentence)
                }
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
                    last = now
                    val error = distanceToReadingLine(list, layouts, index, w) ?: break
                    if (abs(error) < 1f) break
                    if (list.scrollBy(error * (1 - exp(-GLIDE * dt))) == 0f && !list.canScrollForward && error > 0) break
                }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive() // a finger took over: not the end of this effect
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val reading = maxHeight * READING_LINE
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(top = reading, bottom = maxHeight - reading, start = 20.dp, end = 20.dp),
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = style.textOpacity; if (style.mirrored) scaleX = -1f }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.16f to Color.Black, 0.74f to Color.Black, 0.93f to Color.Transparent), blendMode = BlendMode.DstIn)
                },
        ) {
            items(index.sentences.size, key = { it }) { i ->
                val current = i == state.cursor.sentenceIndex
                val at = if (current) state.cursor.tokenIndex else if (i < state.cursor.sentenceIndex) Int.MAX_VALUE else -1
                Text(
                    text = remember(i, at) { sentence(index, i, at) },
                    style = TextStyle(fontSize = style.fontSize.sp, lineHeight = (style.fontSize * 1.32f).sp, fontWeight = FontWeight.Medium, textDirection = TextDirection.Content),
                    onTextLayout = { layouts[i] = it },
                    modifier = Modifier.fillMaxWidth().padding(bottom = (style.fontSize * 0.34f).dp).pointerInput(i) {
                        detectTapGestures { p ->
                            val c = layouts[i]?.getOffsetForPosition(p) ?: return@detectTapGestures
                            move(wordAt(index, i, c))
                        }
                    },
                )
            }
        }
    }
}

private val PAST = Color(0x66F4F1EA)
private val AHEAD = Color(0xB8F4F1EA)

/** @param at next word to be spoken; -1 for sentences ahead, a huge number for finished ones. */
private fun sentence(index: ScriptIndex, i: Int, at: Int): AnnotatedString {
    val s = index.sentences[i]
    val text = index.sentenceText(i)
    return buildAnnotatedString {
        when {
            at < 0 -> withStyle(SpanStyle(color = AHEAD)) { append(text) }
            at >= s.endWord -> withStyle(SpanStyle(color = PAST)) { append(text) }
            else -> {
                val w = index.words[at.coerceAtLeast(s.firstWord)]
                withStyle(SpanStyle(color = PAST)) { append(text.substring(0, w.start - s.start)) }
                withStyle(SpanStyle(color = Palette.amber)) { append(text.substring(w.start - s.start, w.end - s.start)) }
                withStyle(SpanStyle(color = Palette.text)) { append(text.substring(w.end - s.start)) }
            }
        }
    }
}

private fun distanceToReadingLine(list: LazyListState, layouts: Map<Int, TextLayoutResult>, index: ScriptIndex, word: Int): Float? {
    val i = index.sentenceOfWord(word)
    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i } ?: return null
    val layout = layouts[i] ?: return null
    val char = (index.words[word.coerceIn(0, index.words.lastIndex)].start - index.sentences[i].start).coerceIn(0, layout.layoutInput.text.length)
    return item.offset + layout.getLineTop(layout.getLineForOffset(char)) // the content padding puts 0 on the reading line
}

private fun wordAtReadingLine(list: LazyListState, layouts: Map<Int, TextLayoutResult>, index: ScriptIndex): Int? {
    val visible = list.layoutInfo.visibleItemsInfo
    if (index.isEmpty || visible.isEmpty()) return null
    val item = visible.firstOrNull { it.offset <= 0 && it.offset + it.size > 0 } ?: return if (visible.first().offset > 0) 0 else index.words.size
    val layout = layouts[item.index] ?: return null
    val line = layout.getLineForVerticalPosition(-item.offset + layout.getLineBottom(0) * 0.4f)
    return wordAt(index, item.index, layout.getLineStart(line))
}

private fun wordAt(index: ScriptIndex, sentence: Int, char: Int): Int {
    val s = index.sentences[sentence]
    return (s.firstWord until s.endWord).firstOrNull { index.words[it].end - s.start > char } ?: (s.endWord - 1)
}

private const val READING_LINE = 0.3f
private const val GLIDE = 5f
