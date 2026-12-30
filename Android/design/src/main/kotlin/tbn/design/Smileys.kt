package tbn.design

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import tbn.core.SITE

/** The site's chat smileys: `[e:1]` to `[e:10]` in a message's text, figures drawn by the site. */
val SMILEY_IDS = (1..10).map(Int::toString)

private val SMILEY = Regex("""\[e:(\w+)\s*]""")

/** The white figure; tinted to the text colour where shown (the site uses grey and white variants). */
fun smileyUrl(id: String) = "$SITE/version5/custom/lespompeurs/img/smiley/smiley_${id}_white.png"

/** The site's code for a smiley, as sent. */
fun smileyCode(id: String) = "[e:$id]"

/** A message that is only smileys: shown large, as on the site. */
fun onlySmileys(text: String) = text.isNotBlank() && SMILEY.replace(text, "").isBlank()

/** Where an image cannot be shown (notifications, descriptions): each smiley as one emoji. */
fun String.smileysAsText() = if ("[e:" in this) SMILEY.replace(this, "🙂") else this

/** [text] with its smileys as inline slots, filled by [smileyContent]. */
fun AnnotatedString.Builder.appendWithSmileys(text: String) {
    var at = 0
    for (m in SMILEY.findAll(text)) {
        append(text, at, m.range.first)
        appendInlineContent("e:" + m.groupValues[1], "🙂")
        at = m.range.last + 1
    }
    append(text, at, text.length)
}

/** The slots for every smiley, [size] high (a multiple of the font size, e.g. 1.4.em), in [tint]. */
fun smileyContent(size: TextUnit, tint: Color): Map<String, InlineTextContent> = SMILEY_IDS.associate { id ->
    "e:$id" to InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.TextBottom)) { SmileyImage(id, tint, Modifier.fillMaxSize()) }
}

@Composable
fun SmileyImage(id: String, tint: Color, modifier: Modifier = Modifier) =
    AsyncImage(smileyUrl(id), null, modifier, colorFilter = ColorFilter.tint(tint))

/** Inline smileys at 1.4 times the text size. */
val SmileyInline = 1.4.em

/** A line of text (a preview, a quote) with its smileys drawn in [color]. */
@Composable
fun TextWithSmileys(text: String, modifier: Modifier, style: TextStyle, color: Color, maxLines: Int = Int.MAX_VALUE) {
    if ("[e:" !in text) return Text(text, modifier, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    val body = remember(text) { buildAnnotatedString { appendWithSmileys(text) } }
    Text(body, modifier, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, inlineContent = remember(color) { smileyContent(SmileyInline, color) })
}
