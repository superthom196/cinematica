package io.github.superthom196.cinematica.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Cinematica's logo: a film reel lifted out of its can, drawn as solid shapes, each piece edged in
 * [gap] so they stay apart. On the launcher it is black on a white tile; in the app it is drawn
 * light on the background with no tile. The source drawing, on a 512 grid, is
 * `tv/third_party/cinematica-logo.svg`; the viewport here is cut to the drawing.
 */
fun cinematicaLogo(ink: Color, gap: Color): ImageVector =
    ImageVector.Builder("Cinematica", 32.dp, 32.dp, 312f, 312f)
        .addGroup(translationX = -100f, translationY = -102f)
        // The can's open top, behind the reel.
        .addPath(
            addPathNodes("M106 268a150 56 0 1 0 300 0a150 56 0 1 0 -300 0zM134 268a122 42 0 1 0 244 0a122 42 0 1 0 -244 0z"),
            fill = SolidColor(ink),
            pathFillType = PathFillType.EvenOdd,
        )
        // The reel, edged so it stands off the rim, and its five windows and hub.
        .addPath(
            addPathNodes(circle(256f, 218f, 108f)),
            fill = SolidColor(ink),
            stroke = SolidColor(gap),
            strokeLineWidth = 12f,
        )
        .apply {
            listOf(256f to 160f, 311f to 200f, 290f to 265f, 222f to 265f, 201f to 200f).forEach { (x, y) ->
                addPath(addPathNodes(circle(x, y, 23f)), fill = SolidColor(gap))
            }
            addPath(addPathNodes(circle(256f, 218f, 9f)), fill = SolidColor(gap))
        }
        // The can's front over the reel's foot: an edge of [gap] first, then the drawing.
        .apply {
            val front = "M106 268a150 56 0 0 0 300 0L406 356a150 56 0 0 1 -300 0z"
            addPath(addPathNodes(front), stroke = SolidColor(gap), strokeLineWidth = 12f, strokeLineJoin = StrokeJoin.Round)
            addPath(addPathNodes(front), fill = SolidColor(ink))
        }
        .clearGroup()
        .build()

private fun circle(cx: Float, cy: Float, r: Float): String =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0Z"
