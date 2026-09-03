package com.example.csc4330_app2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** What a single call to [GameEngine.update] produced, across every box in play. */
enum class Hit {
    /** No box touched a wall this frame. */
    NONE,

    /** At least one box bounced off a wall, but none landed in a corner. */
    WALL,

    /** At least one box landed flush in a corner: worth points. */
    CORNER
}

/** Where one bouncing box is right now. */
data class BoxPosition(val x: Float = 0f, val y: Float = 0f)

/**
 * An immutable picture of the game at one instant.
 *
 * The engine mutates plain vars for speed; the Compose UI reads one of these per
 * frame and recomposes off it. Because it's a data class, Compose can compare
 * instances cheaply.
 */
data class GameSnapshot(
    val boxes: List<BoxPosition> = listOf(BoxPosition()),
    val boxSize: Float = 0f,
    val arenaSize: Float = 0f,
    val wallHits: Int = 0,
    val cornerHits: Int = 0,
    val points: Int = 0,
    val speedLevel: Int = 0,
    val cornerMultiplierLevel: Int = 0,
    val prestigeLevel: Int = 0,
    val speedMultiplier: Float = 1f,
    val cornerMultiplier: Float = 1f,
    val pointsPerWallHit: Int = GameEngine.WALL_HIT_POINTS,
    val pointsPerCorner: Int = GameEngine.BASE_CORNER_POINTS,
    val cornerChance: Float = 0f,
    val cornersPerMinute: Float = 0f,
    val pointsPerMinute: Float = 0f,
    val speedUpgradeCost: Int = GameEngine.SPEED_UPGRADE_BASE_COST,
    val cornerMultiplierUpgradeCost: Int = GameEngine.CORNER_MULT_UPGRADE_BASE_COST,
    val prestigeCost: Int = GameEngine.PRESTIGE_BASE_COST,
    val isRunning: Boolean = false
) {
    val canAffordSpeedUpgrade: Boolean get() = points >= speedUpgradeCost
    val canAffordCornerMultiplierUpgrade: Boolean get() = points >= cornerMultiplierUpgradeCost
    val canAffordPrestige: Boolean get() = points >= prestigeCost
}

/**
 * All of the game rules for the bouncing boxes, with no Android or Compose classes
 * involved.
 *
 * Keeping the rules in a plain Kotlin class means the whole game can be unit tested
 * on the JVM (see GameEngineTest) without an emulator, and the composable only has
 * to worry about drawing.
 *
 * Coordinate system: the arena is a square whose top-left corner is (0, 0) and whose
 * side length is [arenaSize]. Each box's position is the top-left corner of that box,
 * so a box is inside the arena when 0 <= x <= [maxX] (and likewise for y).
 */
class GameEngine(private val random: Random = Random.Default) {

    companion object {

        // ==================================================================
        //  TUNING -- everything you are likely to want to change is here.
        //  Change a number, hit Run. Nothing below this block needs touching.
        // ==================================================================

        // ---- How exact a corner hit has to be -----------------------------

        /**
         * How perfectly a box has to seat into a corner for the hit to count,
         * measured as a fraction of the box's own width.
         *
         * 0.02 means the box must arrive within 2% of its own width of the corner.
         * On a phone the box is around 100 px, so that is a gap of about **2 pixels** --
         * visually a perfect fit.
         *
         * A literal 0.0 can never fire. The box advances in discrete steps each frame,
         * so touching both walls at the exact same instant is a probability-zero event.
         * This constant is how close "exact" is allowed to get.
         */
        const val CORNER_FIT_TOLERANCE = 0.02f

        // ---- How fast the boxes move ---------------------------------------

        /**
         * Starting speed of a box, in arena-widths per second. 0.75 means it
         * crosses the arena a little under once and a half per second.
         *
         * Raise this to get more bounces per minute, which means more corner
         * attempts per minute WITHOUT making corner hits any less exact.
         */
        const val BASE_SPEED_FACTOR = 0.75f

        /** Each speed upgrade multiplies every box's speed by this. 1.05 = +5%. */
        const val SPEED_GROWTH_PER_LEVEL = 1.05f

        // ---- How big a box is ------------------------------------------

        /** Every box's side length, as a fraction of the arena side. Fixed -- there is no size upgrade. */
        const val BASE_BOX_FACTOR = 0.09f

        // ---- What hits are worth ----------------------------------------

        /** Points a plain wall bounce is worth. Flat -- there is no upgrade for this. */
        const val WALL_HIT_POINTS = 1

        /** Points a corner hit is worth before any corner-multiplier upgrades. */
        const val BASE_CORNER_POINTS = 30

        /** Each corner-multiplier upgrade multiplies a corner hit's value by this. 1.10 = +10%. */
        const val CORNER_MULT_GROWTH_PER_LEVEL = 1.10f

        // ---- What the upgrades cost --------------------------------------

        /** Price of the first speed upgrade. */
        const val SPEED_UPGRADE_BASE_COST = 10

        /** Price of the first corner-multiplier upgrade. */
        const val CORNER_MULT_UPGRADE_BASE_COST = 50

        /**
         * Price of the first prestige. Kept low here so prestige is reachable while
         * testing -- raise this a lot (thousands+) before shipping, since prestige is
         * meant to be a long-term goal, not a routine purchase.
         */
        const val PRESTIGE_BASE_COST = 500

        /**
         * Every purchase makes the *next* one of that same upgrade this much dearer.
         * 1.15 = +15%. Each upgrade (and prestige) tracks its own price, so buying
         * speed does not make the corner multiplier cost more.
         */
        const val UPGRADE_COST_GROWTH = 1.15

        // ==================================================================
        //  INTERNALS -- you should not need to change anything below here.
        // ==================================================================

        /** Direction the first box sets off in. Unequal components, so it starts off skewed. */
        private const val START_DIR_X = 0.8507f
        private const val START_DIR_Y = 0.5257f

        /**
         * Each bounce nudges a box's direction by up to this many radians (about 7
         * degrees) either way.
         *
         * Without it the game is perfectly deterministic -- every bounce snaps a box
         * to an exact wall coordinate, so its path collapses into a short repeating
         * loop and it traces the same figure forever.
         */
        private const val JITTER_RADIANS = 0.12f

        /**
         * Never let a direction get closer than this to straight-across or
         * straight-up-and-down, or a box would slide along one wall racking up
         * bounces that can never reach a corner.
         */
        private const val MIN_ANGLE_RADIANS = 0.20f

        /**
         * Average distance a box covers between bounces, as a fraction of the side
         * of the square it travels over. Measured from simulated play; used only for
         * the "per minute" estimates on screen, never for scoring.
         */
        private const val MEAN_CHORD_FACTOR = 0.768f

        /**
         * Longest frame the physics will accept, in seconds. Caps the step so a
         * stutter or a backgrounded app can never let a box tunnel through a wall.
         */
        private const val MAX_FRAME_SECONDS = 0.05f
    }

    /**
     * One bouncing box's mutable state. Every box shares the engine's speed, size and
     * corner rules -- only its position and direction are its own.
     */
    private class BoxState(var x: Float, var y: Float, var dirX: Float, var dirY: Float) {
        /**
         * True while this box is still sitting inside the corner-tolerance zone of the
         * corner it last scored. A corner hit is judged by tolerance rather than an
         * exact wall touch, so a single approach to a corner can touch each wall on a
         * separate frame while still within tolerance of the other -- two bounces for
         * one visual corner landing. This flag blocks the second one from scoring
         * again until the box actually leaves the zone.
         */
        var awaitingCornerExit = false
    }

    var arenaSize: Float = 0f
        private set

    private val boxStates = mutableListOf(BoxState(0f, 0f, START_DIR_X, START_DIR_Y))

    /** Where every box is right now. */
    val boxes: List<BoxPosition> get() = boxStates.map { BoxPosition(it.x, it.y) }

    var speedLevel: Int = 0
        private set

    var cornerMultiplierLevel: Int = 0
        private set

    /** How many times the game has been prestiged. Also one less than the box count. */
    var prestigeLevel: Int = 0
        private set

    var wallHits: Int = 0
        private set

    var cornerHits: Int = 0
        private set

    var points: Int = 0
        private set

    var isRunning: Boolean = false
        private set

    // ------------------------------------------------------------ derived size

    /** Box side length in pixels. Fixed -- there is no size upgrade. */
    val boxSize: Float get() = arenaSize * BASE_BOX_FACTOR

    /**
     * How close to a corner a box has to land for the hit to count, in pixels.
     * Scales with the box, so it stays the same fraction of the box's own width.
     */
    val cornerTolerance: Float get() = boxSize * CORNER_FIT_TOLERANCE

    /** Largest legal x for a box's top-left corner. */
    val maxX: Float get() = arenaSize - boxSize

    /** Largest legal y for a box's top-left corner. */
    val maxY: Float get() = arenaSize - boxSize

    // ----------------------------------------------------------- derived speed

    /** Speed as a multiple of the starting speed (1.00x, 1.05x, 1.10x, ...). */
    val speedMultiplier: Float get() = SPEED_GROWTH_PER_LEVEL.pow(speedLevel)

    /** Current speed in pixels per second, shared by every box. */
    val speed: Float get() = arenaSize * BASE_SPEED_FACTOR * speedMultiplier

    // ----------------------------------------------------------- derived value

    /** Corner value as a multiple of the base value (1.00x, 1.10x, 1.21x, ...). */
    val cornerMultiplier: Float get() = CORNER_MULT_GROWTH_PER_LEVEL.pow(cornerMultiplierLevel)

    /** What one plain wall bounce is worth right now. Flat -- there is no upgrade for this. */
    val pointsPerWallHit: Int get() = WALL_HIT_POINTS

    /** What one corner hit is worth right now. */
    val pointsPerCorner: Int get() = (BASE_CORNER_POINTS * cornerMultiplier).roundToInt()

    // ------------------------------------------------------------ corner odds

    /**
     * The chance that any one bounce lands in a corner, as a fraction from 0 to 1.
     *
     * A box travels over a square of side (arena - box), and a bounce scores if the
     * *other* axis is within [cornerTolerance] of either end of that side. So the
     * scoring part of each wall is 2 x tolerance out of a wall of (arena - box):
     *
     *     chance = 2 * tolerance / (arena - box)
     *
     * The arena cancels out, leaving a number that depends only on the box's size
     * relative to the arena. The box never changes size, so this never changes either.
     */
    val cornerChance: Float
        get() {
            val travel = 1f - BASE_BOX_FACTOR
            if (travel <= 0f) return 1f
            return (2f * BASE_BOX_FACTOR * CORNER_FIT_TOLERANCE / travel).coerceIn(0f, 1f)
        }

    /**
     * Roughly how many bounces a minute of play produces, across every box in play.
     * This is what the speed upgrade buys: it does not change [cornerChance] -- a
     * faster box follows the same shaped path, it just gets around it sooner -- so
     * what you buy is more rolls of the same dice. Prestige buys more dice.
     */
    val bouncesPerMinute: Float
        get() {
            val travel = 1f - BASE_BOX_FACTOR
            if (travel <= 0f) return 0f
            val perBox = 60f * BASE_SPEED_FACTOR * speedMultiplier / (MEAN_CHORD_FACTOR * travel)
            return perBox * boxStates.size
        }

    /** Estimated corner hits per minute. */
    val cornersPerMinute: Float get() = bouncesPerMinute * cornerChance

    /** Estimated points per minute: wall bounces and corner bounces each pay their own rate. */
    val pointsPerMinute: Float
        get() {
            val corners = cornersPerMinute
            val plainWalls = bouncesPerMinute - corners
            return corners * pointsPerCorner + plainWalls * pointsPerWallHit
        }

    // ---------------------------------------------------------------- prices

    /** What the next speed upgrade costs right now. Rises 15% per purchase. */
    val speedUpgradeCost: Int get() = priceAtLevel(SPEED_UPGRADE_BASE_COST, speedLevel)

    /** What the next corner-multiplier upgrade costs right now. Rises 15% per purchase. */
    val cornerMultiplierUpgradeCost: Int get() = priceAtLevel(CORNER_MULT_UPGRADE_BASE_COST, cornerMultiplierLevel)

    /** What the next prestige costs right now. Rises 15% per prestige. */
    val prestigeCost: Int get() = priceAtLevel(PRESTIGE_BASE_COST, prestigeLevel)

    /**
     * The tiny epsilon keeps prices matching hand-arithmetic. 50 * 1.15 lands on
     * 57.49999999999999 in floating point, which would round down to 57 when anyone
     * working it out on paper expects 58.
     */
    private fun priceAtLevel(baseCost: Int, level: Int): Int =
        (baseCost * UPGRADE_COST_GROWTH.pow(level) + 1e-9).roundToInt()

    val canAffordSpeedUpgrade: Boolean get() = points >= speedUpgradeCost
    val canAffordCornerMultiplierUpgrade: Boolean get() = points >= cornerMultiplierUpgradeCost
    val canAffordPrestige: Boolean get() = points >= prestigeCost

    // ---------------------------------------------------------------- setup

    /**
     * Tells the engine how big the arena is. Called whenever the Canvas is measured or
     * the device rotates. Every box keeps its relative position, so a rotation does
     * not teleport any of them.
     */
    fun setArenaSize(size: Float) {
        if (size <= 0f || size == arenaSize) return

        if (arenaSize > 0f) {
            val scale = size / arenaSize
            arenaSize = size
            for (box in boxStates) {
                box.x = (box.x * scale).coerceIn(0f, maxX)
                box.y = (box.y * scale).coerceIn(0f, maxY)
            }
        } else {
            arenaSize = size
            centerAllBoxes()
        }
    }

    private fun centerAllBoxes() {
        for (box in boxStates) {
            box.x = maxX / 2f
            box.y = maxY / 2f
        }
    }

    /** A fresh, in-bounds direction for a box that has just joined the game. */
    private fun randomStartDirection(): Pair<Float, Float> {
        val quarterTurn = (PI / 2.0).toFloat()
        val angle = MIN_ANGLE_RADIANS + random.nextFloat() * (quarterTurn - 2f * MIN_ANGLE_RADIANS)
        val signX = if (random.nextBoolean()) 1f else -1f
        val signY = if (random.nextBoolean()) 1f else -1f
        return (signX * cos(angle)) to (signY * sin(angle))
    }

    // ---------------------------------------------------------------- loop

    /**
     * Advances the game by [deltaSeconds] and reports the most interesting thing that
     * happened. Counters and points are updated here, so the caller only has to read
     * them.
     */
    fun update(deltaSeconds: Float): Hit {
        if (!isRunning || arenaSize <= 0f || deltaSeconds <= 0f) return Hit.NONE

        val dt = deltaSeconds.coerceAtMost(MAX_FRAME_SECONDS)
        val speedNow = speed
        val maxX = maxX
        val maxY = maxY
        var best = Hit.NONE

        for (box in boxStates) {
            box.x += box.dirX * speedNow * dt
            box.y += box.dirY * speedNow * dt

            var touchedVertical = false
            var touchedHorizontal = false

            if (box.x <= 0f) {
                box.x = 0f
                box.dirX = abs(box.dirX)
                touchedVertical = true
            } else if (box.x >= maxX) {
                box.x = maxX
                box.dirX = -abs(box.dirX)
                touchedVertical = true
            }

            if (box.y <= 0f) {
                box.y = 0f
                box.dirY = abs(box.dirY)
                touchedHorizontal = true
            } else if (box.y >= maxY) {
                box.y = maxY
                box.dirY = -abs(box.dirY)
                touchedHorizontal = true
            }

            if (!touchedVertical && !touchedHorizontal) {
                if (box.awaitingCornerExit && !isInCornerZone(box)) box.awaitingCornerExit = false
                continue
            }

            // One bounce event = one wall hit, even if two walls were touched at once.
            wallHits++

            // The box is already flush against the wall it hit -- it was clamped above
            // -- and [CORNER_FIT_TOLERANCE] guarantees it is within a whisker of flush
            // on the other axis too. We deliberately do NOT nudge it the rest of the
            // way into the corner: measuring showed that snap drains bounces from the
            // ends of each wall and skews the real corner rate away from the geometry.
            if (isInCornerZone(box) && !box.awaitingCornerExit) {
                cornerHits++
                points += pointsPerCorner
                box.awaitingCornerExit = true
                jitterDirection(box)
                best = Hit.CORNER
                continue
            }

            points += pointsPerWallHit
            if (!isInCornerZone(box)) box.awaitingCornerExit = false
            jitterDirection(box)
            if (best == Hit.NONE) best = Hit.WALL
        }

        return best
    }

    /** True when a box is within [cornerTolerance] of a corner on both axes. */
    private fun isInCornerZone(box: BoxState): Boolean {
        val tolerance = cornerTolerance
        val nearLeft = box.x <= tolerance
        val nearRight = box.x >= maxX - tolerance
        val nearTop = box.y <= tolerance
        val nearBottom = box.y >= maxY - tolerance
        return (nearLeft || nearRight) && (nearTop || nearBottom)
    }

    /**
     * Nudges a box's direction of travel a little, keeping it pointing the way the
     * bounce just sent it. See [JITTER_RADIANS] for why this is here.
     */
    private fun jitterDirection(box: BoxState) {
        val signX = if (box.dirX >= 0f) 1f else -1f
        val signY = if (box.dirY >= 0f) 1f else -1f
        val quarterTurn = (PI / 2.0).toFloat()

        var angle = atan2(abs(box.dirY), abs(box.dirX))
        angle += (random.nextFloat() - 0.5f) * 2f * JITTER_RADIANS
        angle = angle.coerceIn(MIN_ANGLE_RADIANS, quarterTurn - MIN_ANGLE_RADIANS)

        box.dirX = signX * cos(angle)
        box.dirY = signY * sin(angle)
    }

    // ---------------------------------------------------------------- actions

    fun start() {
        isRunning = true
    }

    fun pause() {
        isRunning = false
    }

    /** Clears the score, drops back to one box, and puts it back in the middle, stopped. */
    fun reset() {
        isRunning = false
        wallHits = 0
        cornerHits = 0
        points = 0
        speedLevel = 0
        cornerMultiplierLevel = 0
        prestigeLevel = 0
        boxStates.clear()
        boxStates.add(BoxState(0f, 0f, START_DIR_X, START_DIR_Y))
        if (arenaSize > 0f) centerAllBoxes()
    }

    /**
     * Spends [speedUpgradeCost] points to make every box 5% faster, and pushes the
     * price of the next speed upgrade up by 15%.
     *
     * @return true if the purchase went through.
     */
    fun buySpeedUpgrade(): Boolean {
        val price = speedUpgradeCost
        if (points < price) return false
        points -= price
        speedLevel++
        return true
    }

    /**
     * Spends [cornerMultiplierUpgradeCost] points to make every future corner hit
     * worth 10% more, and pushes the price of the next corner-multiplier upgrade up
     * by 15%.
     *
     * @return true if the purchase went through.
     */
    fun buyCornerMultiplierUpgrade(): Boolean {
        val price = cornerMultiplierUpgradeCost
        if (points < price) return false
        points -= price
        cornerMultiplierLevel++
        return true
    }

    /**
     * Spends [prestigeCost] points to reset the speed and corner-multiplier upgrades
     * back to their base level in exchange for one more permanently bouncing box, and
     * pushes the price of the next prestige up by 15%. Wall hits, corner hits and
     * points already earned are untouched -- only the two resettable upgrades and the
     * cost are spent.
     *
     * @return true if the purchase went through.
     */
    fun buyPrestige(): Boolean {
        val price = prestigeCost
        if (points < price) return false
        points -= price
        prestigeLevel++
        speedLevel = 0
        cornerMultiplierLevel = 0
        val (dirX, dirY) = randomStartDirection()
        val newBox = BoxState(x = maxX / 2f, y = maxY / 2f, dirX = dirX, dirY = dirY)
        boxStates.add(newBox)
        return true
    }

    // ---------------------------------------------------------------- snapshot

    /** Takes an immutable copy of the current state for the UI to draw. */
    fun snapshot(): GameSnapshot = GameSnapshot(
        boxes = boxes,
        boxSize = boxSize,
        arenaSize = arenaSize,
        wallHits = wallHits,
        cornerHits = cornerHits,
        points = points,
        speedLevel = speedLevel,
        cornerMultiplierLevel = cornerMultiplierLevel,
        prestigeLevel = prestigeLevel,
        speedMultiplier = speedMultiplier,
        cornerMultiplier = cornerMultiplier,
        pointsPerWallHit = pointsPerWallHit,
        pointsPerCorner = pointsPerCorner,
        cornerChance = cornerChance,
        cornersPerMinute = cornersPerMinute,
        pointsPerMinute = pointsPerMinute,
        speedUpgradeCost = speedUpgradeCost,
        cornerMultiplierUpgradeCost = cornerMultiplierUpgradeCost,
        prestigeCost = prestigeCost,
        isRunning = isRunning
    )

    // ---------------------------------------------------------- test/UI helpers

    /** The first box's position. Convenient when there is only one, which is most of the game. */
    val x: Float get() = boxStates.first().x
    val y: Float get() = boxStates.first().y
}
