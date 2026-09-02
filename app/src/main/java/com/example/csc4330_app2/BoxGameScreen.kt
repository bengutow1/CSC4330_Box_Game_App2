package com.example.csc4330_app2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.min

/** The game's palette, kept here so the screen looks the same in light or dark mode. */
object GameColors {
    val Screen = Color(0xFF0B1220)
    val Card = Color(0xFF16213A)
    val ArenaFill = Color(0xFF111A2B)
    val ArenaBorder = Color(0xFF3C4B63)
    val CornerZone = Color(0x33FFB020)
    val TextPrimary = Color(0xFFF2F5FA)
    val TextSecondary = Color(0xFF93A2BD)
    val AccentBlue = Color(0xFF4DA3FF)
    val AccentGold = Color(0xFFFFB020)
}

/** How long a bounce highlight takes to fade out, in seconds. */
private const val FLASH_SECONDS = 0.22f

/**
 * The whole game screen: score readouts, the arena, and the controls.
 *
 * The rules live in [GameEngine], which knows nothing about Compose. This
 * composable drives it one frame at a time with [withFrameNanos] and draws
 * whatever [GameSnapshot] comes back.
 */
@Composable
fun BoxGameScreen(modifier: Modifier = Modifier) {
    val engine = remember { GameEngine() }
    var snapshot by remember { mutableStateOf(engine.snapshot()) }
    var running by remember { mutableStateOf(false) }

    // Bounce highlight: set to 1f on a hit, fades back to 0f over FLASH_SECONDS.
    var flashAlpha by remember { mutableStateOf(0f) }
    var flashIsCorner by remember { mutableStateOf(false) }

    // Reading these through derivedStateOf means the score Texts only recompose
    // when a number actually changes, not on all 60 frames per second.
    val wallHits by remember { derivedStateOf { snapshot.wallHits } }
    val cornerHits by remember { derivedStateOf { snapshot.cornerHits } }
    val points by remember { derivedStateOf { snapshot.points } }
    val speedLevel by remember { derivedStateOf { snapshot.speedLevel } }
    val speedMultiplier by remember { derivedStateOf { snapshot.speedMultiplier } }
    val canAfford by remember { derivedStateOf { snapshot.canAffordUpgrade } }

    // The game loop. Cancelled automatically when `running` flips to false or the
    // screen leaves composition, so nothing keeps ticking in the background.
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val delta = (now - last) / 1_000_000_000f
            last = now

            when (engine.update(delta)) {
                Hit.CORNER -> {
                    flashIsCorner = true
                    flashAlpha = 1f
                }

                Hit.WALL -> {
                    flashIsCorner = false
                    flashAlpha = 1f
                }

                Hit.NONE -> if (flashAlpha > 0f) {
                    flashAlpha = (flashAlpha - delta / FLASH_SECONDS).coerceAtLeast(0f)
                }
            }
            snapshot = engine.snapshot()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GameColors.Screen)
            .padding(16.dp)
    ) {
        Text(
            text = "Box Bounce",
            color = GameColors.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            text = "Land the box flush in a corner to score",
            color = GameColors.TextSecondary,
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(Modifier.height(14.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(
                value = wallHits.toString(),
                label = "Wall Hits",
                valueColor = GameColors.AccentBlue,
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = cornerHits.toString(),
                label = "Corner Hits",
                valueColor = GameColors.AccentGold,
                modifier = Modifier.weight(1f)
            )
            StatCard(
                value = points.toString(),
                label = "Points",
                valueColor = GameColors.TextPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        Arena(
            snapshot = snapshot,
            flashAlpha = flashAlpha,
            flashIsCorner = flashIsCorner,
            onArenaMeasured = { size ->
                engine.setArenaSize(size)
                snapshot = engine.snapshot()
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 14.dp)
        )

        Text(
            text = "Speed: ${String.format(Locale.US, "%.2f", speedMultiplier)}×  (level $speedLevel)",
            color = GameColors.TextSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                engine.buySpeedUpgrade()
                snapshot = engine.snapshot()
            },
            enabled = canAfford,
            colors = ButtonDefaults.buttonColors(
                containerColor = GameColors.AccentGold,
                contentColor = Color.Black
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Buy Speed Boost — ${GameEngine.UPGRADE_COST} pts")
        }

        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (running) engine.pause() else engine.start()
                    running = !running
                    snapshot = engine.snapshot()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = GameColors.AccentBlue,
                    contentColor = Color.Black
                ),
                modifier = Modifier.weight(2f)
            ) {
                Text(if (running) "Pause" else "Start")
            }

            OutlinedButton(
                onClick = {
                    running = false
                    engine.reset()
                    flashAlpha = 0f
                    snapshot = engine.snapshot()
                },
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GameColors.TextPrimary
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Reset")
            }
        }
    }
}

/** One of the three score readouts. */
@Composable
private fun StatCard(
    value: String,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(GameColors.Card, RoundedCornerShape(10.dp))
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = value, color = valueColor, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = GameColors.TextSecondary, fontSize = 12.sp)
    }
}

/**
 * Draws the square arena, the four corner scoring zones, and the box.
 *
 * The arena is the largest square that fits in whatever space this composable is
 * given, centred inside it, so it works on any screen shape.
 */
@Composable
private fun Arena(
    snapshot: GameSnapshot,
    flashAlpha: Float,
    flashIsCorner: Boolean,
    onArenaMeasured: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { onArenaMeasured(min(it.width, it.height).toFloat()) }
        ) {
            val arena = snapshot.arenaSize
            if (arena <= 0f) return@Canvas

            val left = (size.width - arena) / 2f
            val top = (size.height - arena) / 2f
            val origin = Offset(left, top)
            val arenaSize = Size(arena, arena)
            val radius = CornerRadius(6.dp.toPx())

            drawRoundRect(
                color = GameColors.ArenaFill,
                topLeft = origin,
                size = arenaSize,
                cornerRadius = radius
            )

            // The four scoring zones, so the player can see where a corner counts.
            val zone = snapshot.cornerTolerance + snapshot.boxSize
            val zoneSize = Size(zone, zone)
            val far = arena - zone
            listOf(
                Offset(left, top),
                Offset(left + far, top),
                Offset(left, top + far),
                Offset(left + far, top + far)
            ).forEach { corner ->
                drawRoundRect(
                    color = GameColors.CornerZone,
                    topLeft = corner,
                    size = zoneSize,
                    cornerRadius = radius
                )
            }

            drawRoundRect(
                color = GameColors.ArenaBorder,
                topLeft = origin,
                size = arenaSize,
                cornerRadius = radius,
                style = Stroke(width = 3.dp.toPx())
            )

            // Bounce highlight around the edge of the arena.
            if (flashAlpha > 0f) {
                drawRoundRect(
                    color = if (flashIsCorner) GameColors.AccentGold else GameColors.AccentBlue,
                    topLeft = origin,
                    size = arenaSize,
                    cornerRadius = radius,
                    alpha = flashAlpha,
                    style = Stroke(width = 5.dp.toPx())
                )
            }

            // The box itself.
            val cornerGlow = flashIsCorner && flashAlpha > 0f
            drawRoundRect(
                color = if (cornerGlow) GameColors.AccentGold else GameColors.AccentBlue,
                topLeft = Offset(left + snapshot.x, top + snapshot.y),
                size = Size(snapshot.boxSize, snapshot.boxSize),
                cornerRadius = CornerRadius(3.dp.toPx())
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun BoxGameScreenPreview() {
    BoxGameScreen()
}