package tbn.design

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString

/** A '#' that starts a word (any script; bidi text keeps it on the word's reading side) and the word's letters, marks and digits. */
private val hashtag = Regex("(?<![\\p{L}\\p{M}\\p{N}_])#[\\p{L}\\p{M}\\p{N}_]+")

/** [text] with its hashtags as links: accent colour, no underline; [onTag] gets the word without '#'. */
@Composable
fun HashtagText(text: String, onTag: (String) -> Unit, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified) {
    val accent = LocalPalette.current.accent
    val tag by rememberUpdatedState(onTag)
    val annotated = remember(text, accent) {
        buildAnnotatedString {
            append(text)
            hashtag.findAll(text).forEach { m ->
                addLink(LinkAnnotation.Clickable(m.value, TextLinkStyles(SpanStyle(color = accent))) { tag(m.value.drop(1)) }, m.range.first, m.range.last + 1)
            }
        }
    }
    Text(annotated, modifier, color = color, style = style)
}