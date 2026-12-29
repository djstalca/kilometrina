package si.lukabencina.kilometrina.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.YearMonth

/** One block of the mosaic. Give [onClick] to make the whole block a button. */
@Composable
internal fun Tile(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(18.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.extraLarge
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(padding), verticalArrangement = verticalArrangement, content = content)
    }
    if (onClick == null) Surface(modifier = modifier, shape = shape, color = color, content = body)
    else Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, content = body)
}

/** Background for rows and blocks inside a tile. */
@Composable
internal fun tileTint(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)

/** A single line that shrinks instead of being cut off, for amounts and distances. */
@Composable
internal fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, minSize: TextUnit = 14.sp) {
    Text(
        text, modifier, style = style, maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = minSize, maxFontSize = style.fontSize, stepSize = 1.sp),
    )
}

/** Two tiles next to each other, both as high as the higher one. */
@Composable
internal fun TilePair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        first(Modifier.weight(1f).fillMaxHeight())
        second(Modifier.weight(1f).fillMaxHeight())
    }
}

/** The dark tile with the selected month, its total and two short facts next to it. */
@Composable
internal fun MonthHero(
    month: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    amount: String,
    facts: String,
    detail: String? = null,
) {
    Tile(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        padding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp),
    ) {
        MonthPicker(month, onMonthChange)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FitText(amount, MaterialTheme.typography.displayMedium, Modifier.weight(1f))
            Text(facts, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
        }
        detail?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
    }
}

/** Filled text field without the Material underline; the tint works on tiles and on the page. */
@Composable
internal fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String? = null,
    supportingText: String? = null,
    suffix: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle = LocalTextStyle.current,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val tint = MaterialTheme.colorScheme.primary
    TextField(
        value = value, onValueChange = onValueChange, modifier = modifier.fillMaxWidth(), enabled = enabled,
        textStyle = textStyle, label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } },
        supportingText = supportingText?.let { { Text(it) } }, suffix = suffix?.let { { Text(it) } },
        isError = isError, keyboardOptions = keyboardOptions, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = tint.copy(alpha = 0.16f),
            unfocusedContainerColor = tint.copy(alpha = 0.08f),
            disabledContainerColor = tint.copy(alpha = 0.04f),
            errorContainerColor = MaterialTheme.colorScheme.errorContainer,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}
