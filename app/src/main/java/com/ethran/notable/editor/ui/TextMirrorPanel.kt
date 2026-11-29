package com.ethran.notable.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.data.datastore.AppSettings
import com.ethran.notable.data.datastore.BUTTON_SIZE
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.editor.EditorViewModel
import com.ethran.notable.editor.ToolbarAction
import com.ethran.notable.recognition.RecognitionEngine
import com.ethran.notable.ui.noRippleClickable
import kotlinx.coroutines.delay

/** Edits are saved once typing has paused this long. */
private const val SAVE_DELAY_MS = 1200L

/**
 * The page's text version, shown over the canvas: its recognized text, editable, with buttons to
 * recognize again (on the device or with NanoClaw), copy, share, and go back to the ink. Each
 * paragraph takes its own direction, so Hebrew lines read right to left and English left to right.
 */
@Composable
fun TextMirrorPanel(viewModel: EditorViewModel) {
    val toolbar by viewModel.toolbarState.collectAsStateWithLifecycle()
    if (!toolbar.isTextViewOpen) return
    val state by viewModel.mirrorState.collectAsStateWithLifecycle()
    val onAction = viewModel::onToolbarAction

    // Local copy for typing; replaced whenever a new text arrives (recognized, or another page).
    var draft by remember(state.pageId, state.mirror?.updatedAt, state.mirror?.engine) {
        mutableStateOf(state.mirror?.text.orEmpty())
    }
    LaunchedEffect(draft) {
        delay(SAVE_DELAY_MS)
        onAction(ToolbarAction.SaveMirrorText(draft))
    }

    // Leave room for the toolbar when it is open, on whichever edge it sits.
    val toolbarSpace = if (toolbar.isToolbarOpen) (BUTTON_SIZE + 3).dp else 0.dp
    val atTop = GlobalAppSettings.current.toolbarPosition == AppSettings.Position.Top

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = if (atTop) toolbarSpace else 0.dp, bottom = if (atTop) 0.dp else toolbarSpace)
            .background(Color.White)
            // Taps here must not fall through to the canvas gestures below.
            .noRippleClickable { }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelButton(stringResource(R.string.mirror_back_to_ink)) { onAction(ToolbarAction.ToggleTextView) }
            PanelButton(stringResource(R.string.mirror_recognize_device), enabled = !state.busy) {
                onAction(ToolbarAction.RecognizePage(RecognitionEngine.MLKIT))
            }
            PanelButton(stringResource(R.string.mirror_recognize_nanoclaw), enabled = !state.busy) {
                onAction(ToolbarAction.RecognizePage(RecognitionEngine.NANOCLAW))
            }
            PanelButton(stringResource(R.string.mirror_copy), enabled = draft.isNotBlank()) {
                onAction(ToolbarAction.SaveMirrorText(draft))
                onAction(ToolbarAction.CopyMirrorText)
            }
            PanelButton(stringResource(R.string.mirror_share), enabled = draft.isNotBlank()) {
                onAction(ToolbarAction.SaveMirrorText(draft))
                onAction(ToolbarAction.ShareMirrorText)
            }
        }

        Text(
            text = statusLine(state),
            fontSize = 14.sp,
            color = Color.Black,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
        Divider(color = Color.Black, thickness = 1.dp)

        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            if (draft.isEmpty()) {
                Text(
                    if (state.busy) stringResource(R.string.mirror_recognizing)
                    else stringResource(R.string.mirror_empty),
                    fontSize = 20.sp, color = Color.Gray,
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                textStyle = TextStyle(
                    fontSize = 22.sp,
                    lineHeight = 32.sp,
                    color = Color.Black,
                    // Per paragraph, from its first strong character: Hebrew right to left.
                    textDirection = TextDirection.Content,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun statusLine(state: EditorViewModel.MirrorUiState): String {
    val parts = mutableListOf<String>()
    when {
        state.busy -> parts += stringResource(R.string.mirror_recognizing)
        state.error != null -> parts += state.error
        state.mirror != null -> {
            parts += when (state.mirror.engine) {
                "mlkit" -> stringResource(R.string.mirror_engine_device)
                "nanoclaw" -> "NanoClaw"
                else -> stringResource(R.string.mirror_engine_manual)
            }
            if (state.mirror.edited) parts += stringResource(R.string.mirror_edited)
            if (state.mirror.isStale) parts += stringResource(R.string.mirror_stale)
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun PanelButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 16.sp,
        color = if (enabled) Color.Black else Color.Gray,
        modifier = Modifier
            .border(1.dp, if (enabled) Color.Black else Color.Gray, RectangleShape)
            .noRippleClickable { if (enabled) onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
