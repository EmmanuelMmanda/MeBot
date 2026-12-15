package mebot.nguli.com.ui.feed

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import mebot.nguli.com.MeBotApplication
import mebot.nguli.com.core.FeedItem
import mebot.nguli.com.ui.MeBotPalette

/** Test/preview injection supplies labelled fixtures; production always uses the bounded media cache. */
internal val LocalPublisherImageLoader = staticCompositionLocalOf<(suspend (String) -> Bitmap?)?> { null }

@Composable
internal fun PublisherImage(item: FeedItem, modifier: Modifier = Modifier, large: Boolean = false) {
    val context = LocalContext.current
    val loader = LocalPublisherImageLoader.current
    val url = item.media?.url
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = url, key2 = loader) {
        value = null
        if (!url.isNullOrBlank()) value = loader?.invoke(url)
            ?: if (loader == null) (context.applicationContext as? MeBotApplication)?.feedMedia?.load(url) else null
    }
    Crossfade(targetState = bitmap, modifier = modifier.clipToBounds(), animationSpec = tween(180), label = "publisher-image") { loaded ->
        if (loaded != null) Image(loaded.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else EditorialFallback(item.kind, large)
    }
}

@Composable
private fun EditorialFallback(kind: String, large: Boolean) {
    if (kind in setOf("opportunities", "scholarships", "business", "learning")) {
        HillsArtwork(Modifier.fillMaxSize())
        return
    }
    val colors = MeBotPalette.current
    val (background, ink) = when (kind) {
        "opportunities", "scholarships", "business", "github" -> colors.mintSurface to colors.onMint
        "entertainment", "music", "horoscope", "learning" -> colors.violetSurface to colors.onViolet
        "science", "technology", "security", "weather", "travel" -> colors.blueSurface to colors.onBlue
        else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
    }
    // This is visibly category artwork, never an invented photograph of an event.
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(background, ink.copy(alpha = if (large) .55f else .18f)))),
        contentAlignment = if (large) Alignment.CenterEnd else Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width * .8f, size.height * .3f)
            for (ring in 1..4) drawCircle(ink.copy(alpha = .12f), size.minDimension * ring * .24f, center, style = Stroke(1.2.dp.toPx()))
            drawCircle(ink.copy(alpha = .08f), size.minDimension * .48f, Offset(size.width * .12f, size.height * .98f))
        }
        Icon(moduleIcon(kind), contentDescription = null, modifier = Modifier.padding(if (large) 28.dp else 0.dp).size(if (large) 76.dp else 36.dp),
            tint = ink.copy(alpha = .72f))
    }
}

/** Decorative contours, never presented as reporting or as a place in the story. */
@Composable
private fun HillsArtwork(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.linearGradient(listOf(Color(0xFF478D82), Color(0xFFAAD9B7)),
            start = Offset.Zero, end = Offset(w, .25f * h)))
        drawCircle(Color(0xFFFFE5A0), h * .23f, Offset(.72f * w, .38f * h))
        fun ridge(color: Long, vararg points: Pair<Float, Float>) {
            val land = Path().apply {
                moveTo(0f, h)
                points.forEach { (x, y) -> lineTo(x * w, y * h) }
                lineTo(w, h)
                close()
            }
            drawPath(land, Color(color))
        }
        ridge(0xFF317E6A, 0f to .72f, .38f to .29f, .68f to .78f, 1f to .27f)
        ridge(0xFF156255, 0f to .70f, .25f to .78f, .61f to .35f, .84f to .54f, 1f to .40f)
        ridge(0xFF0F4945, 0f to .71f, .1f to .57f, .27f to .66f, .45f to .83f, 1f to .5f)
        repeat(10) { i ->
            val furrow = Path().apply {
                moveTo((.4f + i * .053f) * w, h)
                quadraticTo((.56f + i * .04f) * w, h * .75f, .97f * w, .52f * h)
            }
            drawPath(furrow, Color(0x85C3DBA2), style = Stroke(w / 440f))
        }
        repeat(3) { i ->
            val x = w * (.49f + .036f * i)
            val y = h * (.23f - .035f * i)
            val bird = Path().apply {
                moveTo(x, y)
                quadraticTo(x + .02f * h, y - .01f * h, x + .04f * h, y + .012f * h)
                quadraticTo(x + .06f * h, y - .028f * h, x + .09f * h, y - .02f * h)
            }
            drawPath(bird, Color(0xDD193B38), style = Stroke(h * .012f))
        }
    }
}
