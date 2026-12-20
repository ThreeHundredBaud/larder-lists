package ca.phantomnomad.larderlists.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The widest a screen's content gets. On a tablet the green bar still spans the screen, but lists,
 * forms and buttons stay this wide and centred, so a row's checkbox and price aren't far apart.
 */
val ReadableWidth = 720.dp

/** Fills the width up to [ReadableWidth], centred. Put it on a screen's content, under its top bar. */
fun Modifier.readableWidth(max: Dp = ReadableWidth): Modifier = this
    .fillMaxWidth()
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = max)
    .fillMaxWidth()

/** An emoji in a soft round badge. Blank shows a small dot instead. */
@Composable
fun EmojiBadge(emoji: String, size: Dp = 32.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (emoji.isBlank()) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline)
            )
        } else {
            Text(emoji, fontSize = (size.value * 0.52f).sp)
        }
    }
}

/**
 * Where a row sits within a card. An expanded item is a TOP piece, its sub-items MIDDLE pieces and
 * its add-field the BOTTOM piece, so together they look like one card.
 */
enum class CardPiece { SINGLE, TOP, MIDDLE, BOTTOM }

/** Draws a row as its part of a rounded card, with a gap below the card's last piece. */
fun Modifier.cardPiece(piece: CardPiece, color: Color): Modifier {
    val radius = 14.dp
    val shape = when (piece) {
        CardPiece.SINGLE -> RoundedCornerShape(radius)
        CardPiece.TOP -> RoundedCornerShape(topStart = radius, topEnd = radius)
        CardPiece.MIDDLE -> RectangleShape
        CardPiece.BOTTOM -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    }
    val gapBelow = if (piece == CardPiece.SINGLE || piece == CardPiece.BOTTOM) 6.dp else 0.dp
    return this
        .padding(start = 12.dp, end = 12.dp, bottom = gapBelow)
        .clip(shape)
        .background(color)
}

/** A thin rounded progress bar. */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

/** Opens Android's share sheet with [text], to send to another app (an AI chat, email, notes). */
fun sendText(context: android.content.Context, subject: String, text: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_SUBJECT, subject)
        .putExtra(android.content.Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(android.content.Intent.createChooser(send, "Send $subject")) }
}
