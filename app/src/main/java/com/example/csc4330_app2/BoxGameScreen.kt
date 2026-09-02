package com.example.csc4330_app2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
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
    val TextPrimary = Color(0xFFF2F5FA)
    val TextSecondary = Color(0xFF93A2BD)
    val AccentBlue = Color(0xFF4DA3FF)
    val AccentGold = Color(0xFFFFB020)
    val AccentGreen = Color(0xFF4ED08A)
}

/** How long a bounce highlight takes to fade out, in seconds. */
private const val FLASH_SECONDS = 0.22f

/**
 * The whole game screen: score readouts, the arena, the odds, and the shop.
 *
 * The rules live in [GameEngine], which knows nothing about Compose. This composable
 * drives it one frame at a time with [withFrameNanos] and draws whatever
 * [GameSnapshot] comes back.
 */
@Composable
fun BoxGameScreen(modifier: Modifier = Modifier) {
    val engine = remember { GameEngine() }
    var snapshot by remember { mutableStateOf(engine.snapshot()) }
    var running by remember { mutableStateOf(false) }

    // Bounce highlight: set to 1f on a hit, fades back to 0f over FLASH_SECONDS.
    var flashAlpha by remember { mutableStateOf(0f) }
    var flashIsCorner by remember { mutableStateOf(false) }

    // Reading these through derivedStateOf means the readouts only recompose when a
    // number actually changes, not on all 60 frames per second.
    val wallHits by remember { derivedStateOf { snapshot.wallHits } }
    val cornerHits by remember { derivedStateOf { snapshot.cornerHits } }
    val points by remember { derivedStateOf { snapshot.points } }
    val cornerChance by remember { derivedStateOf { snapshot.cornerChance } }
    val cornersPerMinute by remember { derivedStateOf { snapshot.cornersPerMinute } }
    val pointsPerMinute by remember { derivedStateOf { snapshot.pointsPerMinute } }
    val pointsPerCorner by remember { derivedStateOf { snapshot.pointsPerCorner } }
    val speedMultiplier by remember { derivedStateOf { snapshot.speedMultiplier } }
    val sizeMultiplier by remember { derivedStateOf { snapshot.sizeMultiplier } }
    val speedCost by remember { derivedStateOf { snapshot.speedUpgradeCost } }
    val sizeCost by remember { derivedStateOf { snapshot.sizeUpgradeCost } }
    val valueCost by remember { derivedStateOf { snapshot.valueUpgradeCost } }
    val canBuySpeed by remember { derivedStateOf { snapshot.canAffordSpeedUpgrade } }
    val canBuyValue by remember { derivedStateOf { snapshot.canAffordValueUpgrade } }
    val canBuySize by remember {
        derivedStateOf { snapshot.canAffordSizeUpgrade && !snapshot.isBoxAtMaxSize }
    }
    val boxMaxed by remember { derivedStateOf { snapshot.isBoxAtMaxSize } }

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
            .padding(14.dp)
    ) {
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
                .padding(vertical = 12.dp)
        )

        // The odds. Corner chance moves when the box grows; points/min moves for that
        // AND for speed AND for corner value, so every upgrade shifts something.
        Text(
            text = "Corner chance  ${twoDecimalPercent(cornerChance)}  per bounce",
            color = GameColors.AccentGold,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            text = "Speed ${multiple(speedMultiplier)}  ·  Box ${wholePercent(sizeMultiplier)}" +
                    "  ·  $pointsPerCorner ${if (pointsPerCorner == 1) "pt" else "pts"}/corner",
            color = GameColors.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            text = "≈ ${oneDecimal(cornersPerMinute)} corners/min  ·  " +
                    "≈ ${oneDecimal(pointsPerMinute)} pts/min",
            color = GameColors.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            UpgradeButton(
                title = "Speed +",
                subtitle = "$speedCost pts",
                container = GameColors.AccentBlue,
                enabled = canBuySpeed,
                onClick = {
                    engine.buySpeedUpgrade()
                    snapshot = engine.snapshot()
                },
                modifier = Modifier.weight(1f)
            )
            UpgradeButton(
                title = if (boxMaxed) "Size max" else "Size +",
                subtitle = if (boxMaxed) "—" else "$sizeCost pts",
                container = GameColors.AccentGold,
                enabled = canBuySize,
                onClick = {
                    engine.buySizeUpgrade()
                    snapshot = engine.snapshot()
                },
                modifier = Modifier.weight(1f)
            )
            UpgradeButton(
                title = "Value +5",
                subtitle = "$valueCost pts",
                container = GameColors.AccentGreen,
                enabled = canBuyValue,
                onClick = {
                    engine.buyValueUpgrade()
                    snapshot = engine.snapshot()
                },
                modifier = Modifier.weight(1f)
            )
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
                    containerColor = GameColors.Card,
                    contentColor = GameColors.TextPrimary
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
                    contentColor = GameColors.TextSecondary
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text("Reset")
            }
        }
    }
}

// ------------------------------------------------------------------ formatting

private fun twoDecimalPercent(fraction: Float): String =
    String.format(Locale.US, "%.2f%%", fraction * 100f)

private fun wholePercent(fraction: Float): String =
    String.format(Locale.US, "%.0f%%", fraction * 100f)

private fun multiple(value: Float): String = String.format(Locale.US, "%.2f×", value)

private fun oneDecimal(value: Float): String = String.format(Locale.US, "%.1f", value)

// ------------------------------------------------------------------ components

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
            .background(GameColors.Card)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = value, color = valueColor, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = GameColors.TextSecondary, fontSize = 11.sp)
    }
}

/** A two-line shop button: what it does on top, what it costs underneath. */
@Composable
private fun UpgradeButton(
    title: String,
    subtitle: String,
    container: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RectangleShape,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = Color.Black,
            disabledContainerColor = GameColors.Card,
            disabledContentColor = GameColors.TextSecondary
        ),
        modifier = modifier
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(text = subtitle, fontSize = 10.sp, maxLines = 1)
        }
    }
}

/**
 * Draws the square arena and the square box, both with hard 90-degree corners so a
 * corner landing reads as a genuine flush fit.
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

            drawRect(color = GameColors.ArenaFill, topLeft = origin, size = arenaSize)

            drawRect(
                color = GameColors.ArenaBorder,
                topLeft = origin,
                size = arenaSize,
                style = Stroke(width = 3.dp.toPx())
            )

            // Bounce highlight around the edge of the arena.
            if (flashAlpha > 0f) {
                drawRect(
                    color = if (flashIsCorner) GameColors.AccentGold else GameColors.AccentBlue,
                    topLeft = origin,
                    size = arenaSize,
                    alpha = flashAlpha,
                    style = Stroke(width = 5.dp.toPx())
                )
            }

            // The box itself: a plain square, no rounding, so it seats cleanly into a
            // 90-degree corner.
            val cornerGlow = flashIsCorner && flashAlpha > 0f
            drawRect(
                color = if (cornerGlow) GameColors.AccentGold else GameColors.AccentBlue,
                topLeft = Offset(left + snapshot.x, top + snapshot.y),
                size = Size(snapshot.boxSize, snapshot.boxSize)
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun BoxGameScreenPreview() {
    BoxGameScreen()
}