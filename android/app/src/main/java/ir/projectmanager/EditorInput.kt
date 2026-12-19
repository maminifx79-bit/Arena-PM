package ir.projectmanager

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Keep full-screen overlays in the Activity window and absorb unhandled pointers
 * so underlying dashboard or editor controls cannot receive stray taps. */
@Composable
internal fun FullscreenOverlay(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        content()
    }
}

/** Skip measuring and placing off-screen background trees under full-screen overlays
 * without disposing SubcomposeLayout slots or IME/focus hosts. */
internal fun Modifier.skipMeasureWhen(hidden: Boolean, collapse: Boolean = false): Modifier =
    if (!hidden) this else layout { _, constraints ->
        layout(if (collapse) 0 else constraints.maxWidth, if (collapse) 0 else constraints.maxHeight) {}
    }

// The state-based editor owns layout, selection and IME composition together.
// Keep only plain text in drafts. Programmatic edits (voice, restore, undo)
// must not be mistaken for typing, and closing immediately must see the edit.
@Composable
internal fun EditorInput(
    value: String, change: (String) -> Unit, modifier: Modifier,
    singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = Int.MAX_VALUE,
    readOnly: Boolean = false, limit: Int = Int.MAX_VALUE, onePhrase: Boolean = false,
    onOverflow: () -> Unit = {}, textStyle: TextStyle, cursorBrush: SolidColor,
    interactions: MutableInteractionSource? = null,
    decorationBox: @Composable (@Composable () -> Unit) -> Unit
) {
    val state = remember { TextFieldState(value) }
    val currentChange by rememberUpdatedState(change)
    val overflow by rememberUpdatedState(onOverflow)
    val lastSynced = remember { object { var text: String = value } }
    val transform = remember(limit, onePhrase) {
        InputTransformation {
            if (length > limit) {
                revertAllChanges()
                overflow()
            } else {
                if (onePhrase) {
                    for (i in length-1 downTo 0) if (asCharSequence()[i] == '\n' || asCharSequence()[i] == '\r') replace(i,i+1," ")
                }
                val next = asCharSequence().toString()
                if (next != originalText.toString()) {
                    lastSynced.text = next
                    currentChange(next)
                }
            }
        }
    }
    SideEffect {
        if (value != lastSynced.text || state.text.length != value.length) {
            lastSynced.text = value
            if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    BasicTextField(state, modifier, readOnly = readOnly, inputTransformation = transform,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minLines,maxLines),
        interactionSource = interactions, textStyle = textStyle, cursorBrush = cursorBrush,
        decorator = { inner -> decorationBox(inner) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorOutline(
    value: String, change: (String) -> Unit, modifier: Modifier,
    singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = Int.MAX_VALUE,
    limit: Int = Int.MAX_VALUE, onePhrase: Boolean = false, isError: Boolean = false,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    shape: Shape = OutlinedTextFieldDefaults.shape
) {
    val interactions = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    EditorInput(value,change,modifier.padding(top = if (label == null) 0.dp else 8.dp)
        .defaultMinSize(minWidth = OutlinedTextFieldDefaults.MinWidth,minHeight = OutlinedTextFieldDefaults.MinHeight),
        singleLine,minLines,maxLines,limit = limit,onePhrase = onePhrase,
        textStyle = LocalTextStyle.current.copy(color = colors.onSurface),
        cursorBrush = SolidColor(if (isError) colors.error else colors.primary), interactions = interactions) { inner ->
        OutlinedTextFieldDefaults.DecorationBox(value,inner,true,singleLine,VisualTransformation.None,interactions,
            isError = isError,label = label,supportingText = supportingText,placeholder = placeholder,leadingIcon = leadingIcon,trailingIcon = trailingIcon,
            container = { OutlinedTextFieldDefaults.Container(true,isError,interactions,shape = shape) })
    }
}
