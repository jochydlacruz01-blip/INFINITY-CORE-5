package com.infinity.core

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Animated cold-start identity reveal. It only wraps the existing app content;
 * no preferences, workspace state, or user data are changed.
 */
@Composable
internal fun InfinityLaunchPresentation(content: @Composable () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    var showPresentation by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        repeat(56) { frame ->
            progress = (frame + 1) / 56f
            delay(24L)
        }
        delay(650L)
        showPresentation = false
    }

    if (!showPresentation) {
        content()
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF061226), Color(0xFF101B43), Color(0xFF190F38))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Canvas(Modifier.size(190.dp)) {
                val left = Path().apply {
                    moveTo(54f, 54f)
                    cubicTo(42f, 36f, 32f, 28f, 22f, 34f)
                    cubicTo(10f, 41f, 12f, 58f, 22f, 68f)
                    cubicTo(33f, 78f, 43f, 68f, 54f, 54f)
                }
                val right = Path().apply {
                    moveTo(54f, 54f)
                    cubicTo(65f, 40f, 75f, 30f, 86f, 36f)
                    cubicTo(98f, 43f, 96f, 60f, 86f, 68f)
                    cubicTo(75f, 78f, 65f, 68f, 54f, 54f)
                }
                val leftMeasure = PathMeasure().apply { setPath(left, false) }
                val rightMeasure = PathMeasure().apply { setPath(right, false) }
                val leftSegment = Path()
                val rightSegment = Path()
                leftMeasure.getSegment(0f, leftMeasure.length * progress, leftSegment, true)
                rightMeasure.getSegment(0f, rightMeasure.length * progress, rightSegment, true)

                val factor = size.minDimension / 108f
                val offsetX = (size.width - 108f * factor) / 2f
                val offsetY = (size.height - 108f * factor) / 2f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x5540DFFF), Color(0x229D5CFF), Color.Transparent),
                        center = center,
                        radius = size.minDimension * 0.49f
                    ),
                    radius = size.minDimension * 0.49f,
                    center = center
                )
                scale(factor, pivot = Offset.Zero) {
                    val dx = offsetX / factor
                    val dy = offsetY / factor
                    drawContext.transform.translate(dx, dy)
                    drawPath(
                        leftSegment,
                        color = Color(0xFF24D9FF),
                        style = Stroke(width = 7.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                    )
                    drawPath(
                        rightSegment,
                        color = Color(0xFFA45CFF),
                        style = Stroke(width = 7.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                    )
                    drawContext.transform.translate(-dx, -dy)
                }
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = "PROJECT INFINITY",
                color = Color.White,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp
            )
            Spacer(Modifier.height(7.dp))
            Text(
                text = "BEYOND LIMITS",
                color = Color(0xFF7FE8FF),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 4.sp
            )
            Spacer(Modifier.height(17.dp))
            Text(
                text = "Conecta. Trabaja. Disfruta. Todo en un solo lugar.",
                color = Color(0xFFCAD8F2),
                fontSize = 11.sp
            )
        }
    }
}
