package com.ethran.notable.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.editor.EditorViewModel
import com.ethran.notable.editor.ToolbarAction
import com.ethran.notable.recognition.RedrawModel
import com.ethran.notable.recognition.RedrawStyle
import com.ethran.notable.ui.noRippleClickable

/** The label of a redraw style, as shown in the dialog and settings. */
@Composable
fun redrawStyleLabel(style: RedrawStyle): String = stringResource(
    when (style) {
        RedrawStyle.AUTO -> R.string.redraw_style_auto
        RedrawStyle.CLEAN -> R.string.redraw_style_clean
        RedrawStyle.DIAGRAM -> R.string.redraw_style_diagram
        RedrawStyle.ILLUSTRATION -> R.string.redraw_style_illustration
        RedrawStyle.MINIMAL -> R.string.redraw_style_minimal
    }
)

/** One line about a model, under its name. */
@Composable
fun redrawModelHint(model: RedrawModel): String = stringResource(
    when (model) {
        RedrawModel.HAIKU -> R.string.redraw_model_haiku_hint
        RedrawModel.SONNET -> R.string.redraw_model_sonnet_hint
        RedrawModel.OPUS -> R.string.redraw_model_opus_hint
        RedrawModel.FABLE -> R.string.redraw_model_fable_hint
    }
)

/**
 * Manual sketch redraw: pick the model and the style, then redraw the whole page. Shown over the
 * canvas (the pen is off while it is open); starts from the last choice.
 */
@Composable
fun RedrawDialog(viewModel: EditorViewModel) {
    val toolbar by viewModel.toolbarState.collectAsStateWithLifecycle()
    if (!toolbar.isRedrawDialogOpen) return
    val state by viewModel.redrawState.collectAsStateWithLifecycle()
    var model by remember(state.model) { mutableStateOf(state.model) }
    var style by remember(state.style) { mutableStateOf(state.style) }
    var note by remember(state.note) { mutableStateOf(state.note) }
    val onAction = viewModel::onToolbarAction

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.15f))
            .noRippleClickable { onAction(ToolbarAction.CloseRedrawDialog) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(440.dp)
                .background(Color.White)
                .border(2.dp, Color.Black, RectangleShape)
                .noRippleClickable { } // taps inside don't close it
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(stringResource(R.string.redraw_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.redraw_explain), fontSize = 14.sp, color = Color.DarkGray)

            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.redraw_model), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            RedrawModel.entries.forEach { m ->
                Choice(selected = m == model, onClick = { model = m }) {
                    Text(m.label, fontSize = 18.sp)
                    Text(redrawModelHint(m), fontSize = 13.sp, color = Color.DarkGray)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.redraw_style), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            RedrawStyle.entries.forEach { s ->
                Choice(selected = s == style, onClick = { style = s }) {
                    Text(redrawStyleLabel(s), fontSize = 17.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.redraw_note), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(600) },
                placeholder = { Text(stringResource(R.string.redraw_note_hint), fontSize = 15.sp) },
                textStyle = TextStyle(fontSize = 17.sp),
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                DialogButton(stringResource(R.string.redraw_cancel), bold = false) {
                    onAction(ToolbarAction.CloseRedrawDialog)
                }
                DialogButton(stringResource(R.string.redraw_go), bold = true) {
                    onAction(ToolbarAction.RunRedraw(model, style, note))
                }
            }
        }
    }
}

@Composable
private fun Choice(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .border(if (selected) 2.dp else 1.dp, if (selected) Color.Black else Color.LightGray, RectangleShape)
            .noRippleClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (selected) "●" else "○", fontSize = 18.sp)
        Spacer(Modifier.width(12.dp))
        Column { content() }
    }
}

@Composable
private fun DialogButton(label: String, bold: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 17.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = if (bold) Color.White else Color.Black,
        modifier = Modifier
            .background(if (bold) Color.Black else Color.White)
            .border(1.dp, Color.Black, RectangleShape)
            .noRippleClickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    )
}
