package com.daylight.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.daylight.camera.ui.theme.DaylightPalette
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bespoke lightweight vector glyphs for ClickPro — eliminates the multi-megabyte
 * `material-icons-extended` dependency while guaranteeing 1:1 visual parity across
 * Jetpack Compose and Play Store visual layout previews.
 */
enum class FlashOption {
    OFF,
    AUTO,
    ON,
}

@Composable
fun FlashBoltGlyph(
    mode: FlashOption,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val color = when (mode) {
            FlashOption.ON -> DaylightPalette.WarmGold
            FlashOption.AUTO -> DaylightPalette.PureWhite
            FlashOption.OFF -> DaylightPalette.LookUnselectedWhite
        }
        val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        val bolt = Path().apply {
            moveTo(w * 0.56f, h * 0.12f)
            lineTo(w * 0.26f, h * 0.54f)
            lineTo(w * 0.50f, h * 0.54f)
            lineTo(w * 0.42f, h * 0.88f)
            lineTo(w * 0.74f, h * 0.44f)
            lineTo(w * 0.50f, h * 0.44f)
            close()
        }

        if (mode == FlashOption.ON) {
            drawPath(path = bolt, color = color)
        } else {
            drawPath(path = bolt, color = color, style = stroke)
        }

        if (mode == FlashOption.OFF) {
            drawLine(
                color = DaylightPalette.SoftWhite,
                start = Offset(w * 0.18f, h * 0.20f),
                end = Offset(w * 0.82f, h * 0.84f),
                strokeWidth = 1.75.dp.toPx(),
                cap = StrokeCap.Round,
            )
        } else if (mode == FlashOption.AUTO) {
            // Subtle warm-gold indicator dot signifying Auto flash
            drawCircle(
                color = DaylightPalette.WarmGold,
                radius = 2.1.dp.toPx(),
                center = Offset(w * 0.82f, h * 0.78f),
            )
        }
    }
}

@Composable
fun FlipCameraGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val inset = size.minDimension * 0.14f
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = arcSize.width / 2f
        val arrowLen = 3.8.dp.toPx()

        drawArc(
            color = DaylightPalette.PureWhite,
            startAngle = -150f,
            sweepAngle = 125f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke,
        )
        val topTipRad = Math.toRadians(-25.0)
        val topTip = Offset(cx + cos(topTipRad).toFloat() * r, cy + sin(topTipRad).toFloat() * r)
        drawLine(DaylightPalette.PureWhite, topTip, Offset(topTip.x - arrowLen * 1.15f, topTip.y - arrowLen * 0.25f), 2.dp.toPx(), StrokeCap.Round)
        drawLine(DaylightPalette.PureWhite, topTip, Offset(topTip.x + arrowLen * 0.15f, topTip.y - arrowLen * 1.15f), 2.dp.toPx(), StrokeCap.Round)

        drawArc(
            color = DaylightPalette.PureWhite,
            startAngle = 30f,
            sweepAngle = 125f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = stroke,
        )
        val botTipRad = Math.toRadians(155.0)
        val botTip = Offset(cx + cos(botTipRad).toFloat() * r, cy + sin(botTipRad).toFloat() * r)
        drawLine(DaylightPalette.PureWhite, botTip, Offset(botTip.x + arrowLen * 1.15f, botTip.y + arrowLen * 0.25f), 2.dp.toPx(), StrokeCap.Round)
        drawLine(DaylightPalette.PureWhite, botTip, Offset(botTip.x - arrowLen * 0.15f, botTip.y + arrowLen * 1.15f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
fun BackArrowGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 2.dp.toPx()
        val cy = size.height / 2f
        drawLine(tint, Offset(size.width * 0.80f, cy), Offset(size.width * 0.22f, cy), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.22f, cy), Offset(size.width * 0.48f, size.height * 0.24f), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.22f, cy), Offset(size.width * 0.48f, size.height * 0.76f), sw, StrokeCap.Round)
    }
}

@Composable
fun ShareGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.8.dp.toPx()
        val left = Offset(size.width * 0.25f, size.height * 0.50f)
        val topRight = Offset(size.width * 0.74f, size.height * 0.24f)
        val botRight = Offset(size.width * 0.74f, size.height * 0.76f)
        drawLine(tint, left, topRight, sw, StrokeCap.Round)
        drawLine(tint, left, botRight, sw, StrokeCap.Round)
        val nodeR = 2.4.dp.toPx()
        drawCircle(tint, nodeR, left)
        drawCircle(tint, nodeR, topRight)
        drawCircle(tint, nodeR, botRight)
    }
}

@Composable
fun GalleryFrameGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.75.dp.toPx()
        val insetX = size.width * 0.14f
        val insetY = size.height * 0.18f
        drawRoundRect(
            color = tint,
            topLeft = Offset(insetX, insetY),
            size = Size(size.width - insetX * 2f, size.height - insetY * 2f),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = Stroke(width = sw),
        )
        drawLine(tint, Offset(size.width * 0.24f, size.height * 0.68f), Offset(size.width * 0.45f, size.height * 0.45f), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.45f, size.height * 0.45f), Offset(size.width * 0.58f, size.height * 0.60f), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.54f, size.height * 0.56f), Offset(size.width * 0.74f, size.height * 0.36f), sw, StrokeCap.Round)
    }
}

@Composable
fun TrashCanGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(tint, Offset(w * 0.36f, h * 0.14f), Offset(w * 0.64f, h * 0.14f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.36f, h * 0.14f), Offset(w * 0.34f, h * 0.26f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.64f, h * 0.14f), Offset(w * 0.66f, h * 0.26f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.24f, h * 0.28f), Offset(w * 0.29f, h * 0.86f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.29f, h * 0.86f), Offset(w * 0.71f, h * 0.86f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.76f, h * 0.28f), Offset(w * 0.71f, h * 0.86f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.42f, h * 0.42f), Offset(w * 0.44f, h * 0.74f), sw * 0.85f, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.58f, h * 0.42f), Offset(w * 0.56f, h * 0.74f), sw * 0.85f, StrokeCap.Round)
    }
}

@Composable
fun SlidersTuneGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.6.dp.toPx()
        val r = 2.1.dp.toPx()
        val rows = listOf(0.26f to 0.36f, 0.50f to 0.68f, 0.74f to 0.44f)
        rows.forEach { (yFrac, knobXFrac) ->
            val y = size.height * yFrac
            drawLine(tint, Offset(size.width * 0.14f, y), Offset(size.width * 0.86f, y), sw, StrokeCap.Round)
            drawCircle(tint, r, Offset(size.width * knobXFrac, y))
        }
    }
}

@Composable
fun SparkleGlyph(
    tint: Color = DaylightPalette.WarmGold,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outer = size.minDimension * 0.44f
        val inner = outer * 0.26f
        val star = Path().apply {
            moveTo(cx, cy - outer)
            lineTo(cx + inner, cy - inner)
            lineTo(cx + outer, cy)
            lineTo(cx + inner, cy + inner)
            lineTo(cx, cy + outer)
            lineTo(cx - inner, cy + inner)
            lineTo(cx - outer, cy)
            lineTo(cx - inner, cy - inner)
            close()
        }
        drawPath(star, tint)
    }
}

@Composable
fun WipeChevronsGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.8.dp.toPx()
        val cy = size.height / 2f
        val cx = size.width / 2f
        val dx = size.width * 0.16f
        val dy = size.height * 0.20f
        // Left chevron <
        drawLine(tint, Offset(cx - dx * 0.6f, cy - dy), Offset(cx - dx * 2.1f, cy), sw, StrokeCap.Round)
        drawLine(tint, Offset(cx - dx * 2.1f, cy), Offset(cx - dx * 0.6f, cy + dy), sw, StrokeCap.Round)
        // Right chevron >
        drawLine(tint, Offset(cx + dx * 0.6f, cy - dy), Offset(cx + dx * 2.1f, cy), sw, StrokeCap.Round)
        drawLine(tint, Offset(cx + dx * 2.1f, cy), Offset(cx + dx * 0.6f, cy + dy), sw, StrokeCap.Round)
    }
}

@Composable
fun ChevronGlyph(
    pointingUp: Boolean,
    tint: Color = DaylightPalette.MutedWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.7.dp.toPx()
        val cx = size.width / 2f
        val yTip = if (pointingUp) size.height * 0.34f else size.height * 0.66f
        val yWing = if (pointingUp) size.height * 0.64f else size.height * 0.36f
        drawLine(tint, Offset(size.width * 0.24f, yWing), Offset(cx, yTip), sw, StrokeCap.Round)
        drawLine(tint, Offset(cx, yTip), Offset(size.width * 0.76f, yWing), sw, StrokeCap.Round)
    }
}

@Composable
fun ImportPhotoGlyph(
    tint: Color = DaylightPalette.PureWhite,
    accent: Color = DaylightPalette.WarmGold,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.7.dp.toPx()
        val w = size.width
        val h = size.height
        // Clean gallery frame shifted slightly down-left so the warm-gold "+" breathes top-right
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.24f),
            size = Size(w * 0.66f, h * 0.62f),
            cornerRadius = CornerRadius(2.4.dp.toPx(), 2.4.dp.toPx()),
            style = Stroke(width = sw),
        )
        drawLine(tint, Offset(w * 0.21f, h * 0.72f), Offset(w * 0.38f, h * 0.52f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.38f, h * 0.52f), Offset(w * 0.50f, h * 0.65f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.47f, h * 0.61f), Offset(w * 0.65f, h * 0.43f), sw, StrokeCap.Round)
        // Warm-gold plus mark top-right
        val px = w * 0.79f
        val py = h * 0.21f
        val arm = w * 0.12f
        drawLine(accent, Offset(px - arm, py), Offset(px + arm, py), sw, StrokeCap.Round)
        drawLine(accent, Offset(px, py - arm), Offset(px, py + arm), sw, StrokeCap.Round)
    }
}

@Composable
fun CloseGlyph(
    tint: Color = DaylightPalette.SoftWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.9.dp.toPx()
        val inset = size.minDimension * 0.24f
        drawLine(tint, Offset(inset, inset), Offset(size.width - inset, size.height - inset), sw, StrokeCap.Round)
        drawLine(tint, Offset(size.width - inset, inset), Offset(inset, size.height - inset), sw, StrokeCap.Round)
    }
}

@Composable
fun EyeGlyph(
    visible: Boolean,
    tint: Color = DaylightPalette.SoftWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.6.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.12f, h * 0.50f)
            quadraticTo(w * 0.50f, h * 0.14f, w * 0.88f, h * 0.50f)
            quadraticTo(w * 0.50f, h * 0.86f, w * 0.12f, h * 0.50f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color = tint, radius = w * 0.13f, center = Offset(w * 0.50f, h * 0.50f))
        if (!visible) {
            drawLine(tint, Offset(w * 0.18f, h * 0.82f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
        }
    }
}

@Composable
fun ExternalOpenGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        val box = Path().apply {
            moveTo(w * 0.54f, h * 0.22f)
            lineTo(w * 0.24f, h * 0.22f)
            quadraticTo(w * 0.16f, h * 0.22f, w * 0.16f, h * 0.30f)
            lineTo(w * 0.16f, h * 0.76f)
            quadraticTo(w * 0.16f, h * 0.84f, w * 0.24f, h * 0.84f)
            lineTo(w * 0.70f, h * 0.84f)
            quadraticTo(w * 0.78f, h * 0.84f, w * 0.78f, h * 0.76f)
            lineTo(w * 0.78f, h * 0.48f)
        }
        drawPath(box, color = tint, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(tint, Offset(w * 0.46f, h * 0.54f), Offset(w * 0.84f, h * 0.16f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.62f, h * 0.16f), Offset(w * 0.84f, h * 0.16f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.84f, h * 0.38f), sw, StrokeCap.Round)
    }
}

@Composable
fun PlusGlyph(
    tint: Color = DaylightPalette.PureWhite,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sw = 1.9.dp.toPx()
        val w = size.width
        val h = size.height
        val inset = size.minDimension * 0.20f
        drawLine(tint, Offset(inset, h * 0.50f), Offset(w - inset, h * 0.50f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.50f, inset), Offset(w * 0.50f, h - inset), sw, StrokeCap.Round)
    }
}

