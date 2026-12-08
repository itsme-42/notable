package com.ethran.notable.editor.ui

import android.content.Context
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.editor.EditorControlTower
import com.ethran.notable.editor.EditorViewModel
import com.ethran.notable.editor.ToolbarAction
import com.ethran.notable.editor.state.Mode
import com.ethran.notable.editor.ui.toolbar.ToolbarButton
import com.ethran.notable.ui.convertDpToPixel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.RefreshCcw
import compose.icons.feathericons.Type
import compose.icons.feathericons.X
import compose.icons.feathericons.Zap
import compose.icons.feathericons.ZoomIn
import compose.icons.feathericons.ZoomOut

private const val QUICK_MENU_BUTTON_DP = 44
private const val QUICK_MENU_EDGE_MARGIN_DP = 14

/** Zoom factor of one zoom-in tap; zoom-out uses its inverse. */
private const val ZOOM_STEP = 1.25f

/** Fraction of the view height one scroll tap moves. Less than 1 so a line stays in view. */
private const val SCROLL_STEP = 0.8f

/** One button of the quick menu. Order here is order on screen. */
private enum class QuickMenuItem {
    ZOOM_IN, ZOOM_OUT, SCROLL_UP, SCROLL_DOWN, UNDO, REDO, PREVIOUS_PAGE, NEXT_PAGE, PEN_ERASER,
    RESET_VIEW, TEXT_VIEW, REDRAW, REDRAW_ASK, CLOSE,
}

/**
 * Where the quick menu sits on a view of [viewWidth] x [viewHeight] pixels: a column on the right
 * edge, centred vertically. Shared by the composable and the pen's exclude area, so the pen never
 * draws under a button.
 */
fun quickMenuBounds(context: Context, viewWidth: Int, viewHeight: Int): Rect {
    val button = convertDpToPixel(QUICK_MENU_BUTTON_DP.dp, context).toInt()
    val margin = convertDpToPixel(QUICK_MENU_EDGE_MARGIN_DP.dp, context).toInt()
    val height = button * QuickMenuItem.entries.size
    val top = ((viewHeight - height) / 2).coerceAtLeast(0)
    val right = viewWidth - margin
    return Rect(right - button, top, right, top + height)
}

/**
 * The floating quick menu: zoom, scroll, undo/redo, page turn, pen/eraser, reset view. Shown while
 * [com.ethran.notable.editor.ToolbarUiState.isQuickMenuOpen]; the buttons call the same editor
 * functions the gestures use.
 */
@Composable
fun QuickMenu(
    viewModel: EditorViewModel,
    controlTower: EditorControlTower,
    viewWidth: Int,
    viewHeight: Int,
) {
    val state by viewModel.toolbarState.collectAsStateWithLifecycle()
    // Hidden over the text version: its buttons act on the ink.
    if (!state.isQuickMenuOpen || state.isTextViewOpen) return

    val context = LocalContext.current
    val bounds = quickMenuBounds(context, viewWidth, viewHeight)
    val buttonSize = QUICK_MENU_BUTTON_DP.dp
    // Rect is in pixels; the column is placed in pixels too so it matches the pen's exclude area.
    val widthDp = with(LocalDensity.current) { bounds.width().toDp() }

    Column(
        Modifier
            .offset { IntOffset(bounds.left, bounds.top) }
            .size(widthDp, buttonSize * QuickMenuItem.entries.size)
            .background(Color.White)
            .border(1.dp, Color.Black, RectangleShape)
    ) {
        QuickMenuItem.entries.forEach { item ->
            Box(Modifier.size(buttonSize), contentAlignment = Alignment.Center) {
                QuickMenuButton(item, state.mode, state.isBookActive) {
                    when (item) {
                        QuickMenuItem.ZOOM_IN -> controlTower.zoomStep(ZOOM_STEP)
                        QuickMenuItem.ZOOM_OUT -> controlTower.zoomStep(1f / ZOOM_STEP)
                        QuickMenuItem.SCROLL_UP -> controlTower.scrollStep(-SCROLL_STEP)
                        QuickMenuItem.SCROLL_DOWN -> controlTower.scrollStep(SCROLL_STEP)
                        QuickMenuItem.UNDO -> controlTower.undo()
                        QuickMenuItem.REDO -> controlTower.redo()
                        QuickMenuItem.PREVIOUS_PAGE -> controlTower.goToPreviousPage()
                        QuickMenuItem.NEXT_PAGE -> controlTower.goToNextPage()
                        QuickMenuItem.PEN_ERASER -> controlTower.toggleTool()
                        QuickMenuItem.RESET_VIEW -> viewModel.onToolbarAction(ToolbarAction.ResetView)
                        QuickMenuItem.TEXT_VIEW -> viewModel.onToolbarAction(ToolbarAction.ToggleTextView)
                        QuickMenuItem.REDRAW -> viewModel.onToolbarAction(ToolbarAction.RedrawSketches)
                        QuickMenuItem.REDRAW_ASK -> viewModel.onToolbarAction(ToolbarAction.RedrawSketchesAsk)
                        QuickMenuItem.CLOSE -> viewModel.onToolbarAction(ToolbarAction.ToggleQuickMenu)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickMenuButton(item: QuickMenuItem, mode: Mode, isBookActive: Boolean, onTap: () -> Unit) {
    var vector: ImageVector? = null
    var drawable: Int? = null
    val description: String
    when (item) {
        QuickMenuItem.ZOOM_IN -> { vector = FeatherIcons.ZoomIn; description = stringResource(R.string.quick_menu_zoom_in) }
        QuickMenuItem.ZOOM_OUT -> { vector = FeatherIcons.ZoomOut; description = stringResource(R.string.quick_menu_zoom_out) }
        QuickMenuItem.SCROLL_UP -> { vector = FeatherIcons.ChevronUp; description = stringResource(R.string.quick_menu_scroll_up) }
        QuickMenuItem.SCROLL_DOWN -> { vector = FeatherIcons.ChevronDown; description = stringResource(R.string.quick_menu_scroll_down) }
        QuickMenuItem.UNDO -> { drawable = R.drawable.undo; description = stringResource(R.string.toolbar_element_undo) }
        QuickMenuItem.REDO -> { drawable = R.drawable.redo; description = stringResource(R.string.toolbar_element_redo) }
        QuickMenuItem.PREVIOUS_PAGE -> { vector = FeatherIcons.ChevronLeft; description = stringResource(R.string.gesture_action_previous_page) }
        QuickMenuItem.NEXT_PAGE -> { vector = FeatherIcons.ChevronRight; description = stringResource(R.string.gesture_action_next_page) }
        QuickMenuItem.PEN_ERASER -> { drawable = R.drawable.eraser; description = stringResource(R.string.gesture_action_toggle_pen_eraser) }
        QuickMenuItem.RESET_VIEW -> { vector = FeatherIcons.RefreshCcw; description = stringResource(R.string.toolbar_element_reset_view) }
        QuickMenuItem.TEXT_VIEW -> { vector = FeatherIcons.Type; description = stringResource(R.string.toolbar_element_text_view) }
        QuickMenuItem.REDRAW -> { vector = FeatherIcons.Zap; description = stringResource(R.string.redraw_menu) }
        QuickMenuItem.REDRAW_ASK -> { vector = FeatherIcons.Sliders; description = stringResource(R.string.redraw_menu_ask) }
        QuickMenuItem.CLOSE -> { vector = FeatherIcons.X; description = stringResource(R.string.quick_menu_close) }
    }
    // Page turns only exist inside a notebook; elsewhere the buttons stay (fixed layout, fixed pen
    // exclude area) but do nothing visible.
    val enabled = isBookActive || (item != QuickMenuItem.PREVIOUS_PAGE && item != QuickMenuItem.NEXT_PAGE)
    ToolbarButton(
        isSelected = item == QuickMenuItem.PEN_ERASER && mode == Mode.Erase,
        onSelect = { if (enabled) onTap() },
        iconId = drawable,
        vectorIcon = vector,
        contentDescription = description,
    )
}
