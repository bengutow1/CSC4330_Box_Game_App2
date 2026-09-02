package com.example.csc4330_app2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** What a single call to [GameEngine.update] produced. */
enum class Hit {
    /** The box did not touch a wall this frame. */
    NONE,

    /** The box bounced off a wall, but not in a corner. */
    WALL,

    /** The box landed flush in a corner: worth points. */
    CORNER
}

/**
 * An immutable picture of the game at one instant.
 *
 * The engine mutates plain vars for speed; the Compose UI reads one of these per
 * frame and recomposes off it. Because it's a data class, Compose can compare
 * instances cheaply.
 */
data class GameSnapshot(
    val x: Float = 0f,
    val y: Float = 0f,
    val boxSize: Float = 0f,
    val arenaSize: Float = 0f,
    val wallHits: Int = 0,
    val cornerHits: Int = 0,
    val points: Int = 0,
    val speedLevel: Int = 0,
    val sizeLevel: Int = 0,
    val valueLevel: Int = 0,
    val speedMultiplier: Float = 1f,
    val sizeMultiplier: Float = 1f,
    val pointsPerCorner: Int = GameEngine.BASE_POINTS_PER_CORNER,
    val cornerChance: Float = 0f,
    val cornersPerMinute: Float = 0f,
    val pointsPerMinute: Float = 0f,
    val speedUpgradeCost: Int = GameEngine.SPEED_UPGRADE_BASE_COST,
    val sizeUpgradeCost: Int = GameEngine.SIZE_UPGRADE_BASE_COST,
    val valueUpgradeCost: Int = GameEngine.VALUE_UPGRADE_BASE_COST,
    val isBoxAtMaxSize: Boolean = false,
    val isRunning: Boolean = false
) {
    val canAffordSpeedUpgrade: Boolean get() = points >= speedUpgradeCost
    val canAffordSizeUpgrade: Boolean get() = points >= sizeUpgradeCost
    val canAffordValueUpgrade: Boolean get() = points >= valueUpgradeCost
}

/**
 * All of the game rules for the bouncing box, with no Android or Compose classes
 * involved.
 *
 * Keeping the rules in a plain Kotlin class means the whole game can be unit tested
 * on the JVM (see GameEngineTest) without an emulator, and the composable only has
 * to worry about drawing.
 *
 * Coordinate system: the arena is a square whose top-left corner is (0, 0) and whose
 * side length is [arenaSize]. The box position ([x], [y]) is the top-left corner of
 * the box, so the box is inside the arena when 0 <= x <= [maxX].
 */
class GameEngine(private val random: Random = Random.Default) {

    companion object {

        // ==================================================================
        //  TUNING -- everything you are likely to want to change is here.
        //  Change a number, hit Run. Nothing below this block needs touching.
        // ==================================================================

        // ---- How exact a corner hit has to be -----------------------------

        /**
         * How perfectly the box has to seat into a corner for the hit to count,
         * measured as a fraction of the box's own width.
         *
         * 0.02 means the box must arrive within 2% of its own width of the corner.
         * On a phone the box is around 100 px, so that is a gap of about **2 pixels** --
         * visually a perfect fit.
         *
         * A literal 0.0 can never fire. The box advances in discrete steps each frame,
         * so touching both walls at the exact same instant is a probability-zero event.
         * This constant is how close "exact" is allowed to get.
         *
         * THIS IS THE BIGGEST LEVER ON SCORING SPEED. Roughly, at the starting box
         * size and speed:
         *
         *     0.01  -> ~1 pixel   -> a corner about every 14 minutes
         *     0.02  -> ~2 pixels  -> a corner about every 7 minutes   <-- current
         *     0.05  -> ~5 pixels  -> a corner about every 3 minutes
         *     0.15  -> ~15 pixels -> a corner about every 60 seconds
         *     0.50  -> half a box -> a corner about every 17 seconds
         *
         * Raise it when you want to demo the upgrades without waiting.
         */
        const val CORNER_FIT_TOLERANCE = 0.30f

        // ---- How fast the box moves --------------------------------------

        /**
         * Starting speed of the box, in arena-widths per second. 0.42 means it
         * crosses the arena in a bit under two and a half seconds.
         *
         * Raise this to get more bounces per minute, which means more corner
         * attempts per minute WITHOUT making corner hits any less exact. It is the
         * honest way to speed up scoring.
         */
        const val BASE_SPEED_FACTOR = 0.75f

        /** Each speed upgrade multiplies the box's speed by this. 1.05 = +5%. */
        const val SPEED_GROWTH_PER_LEVEL = 1.05f

        // ---- How big the box is ------------------------------------------

        /** Starting box side length, as a fraction of the arena side. */
        const val BASE_BOX_FACTOR = 0.09f

        /** Each size upgrade multiplies the box's side by this. 1.05 = +5%. */
        const val SIZE_GROWTH_PER_LEVEL = 1.5f

        /**
         * The box may not grow past this fraction of the arena. Stops the box from
         * eventually filling the whole arena.
         */
        const val MAX_BOX_FACTOR = 0.25f

        // ---- What a corner hit is worth ----------------------------------

        /** Points a corner hit is worth before any value upgrades. */
        const val BASE_POINTS_PER_CORNER = 5

        /** Each value upgrade adds this many points to every corner hit. */
        const val POINTS_PER_VALUE_LEVEL = 5

        // ---- What the upgrades cost --------------------------------------

        /** Price of the first speed upgrade. */
        const val SPEED_UPGRADE_BASE_COST = 5

        /** Price of the first box-size upgrade. */
        const val SIZE_UPGRADE_BASE_COST = 10

        /** Price of the first corner-value upgrade. */
        const val VALUE_UPGRADE_BASE_COST = 50

        /**
         * Every purchase makes the *next* one of that same upgrade this much dearer.
         * 1.15 = +15%. Each upgrade tracks its own price, so buying speed does not
         * make size cost more.
         */
        const val UPGRADE_COST_GROWTH = 1.15

        // ==================================================================
        //  INTERNALS -- you should not need to change anything below here.
        // ==================================================================

        /** Direction the box sets off in. Unequal components, so it starts off skewed. */
        private const val START_DIR_X = 0.8507f
        private const val START_DIR_Y = 0.5257f

        /**
         * Each bounce nudges the direction by up to this many radians (about 7
         * degrees) either way.
         *
         * Without it the game is perfectly deterministic -- every bounce snaps the box
         * to an exact wall coordinate, so the path collapses into a short repeating
         * loop and the box traces the same figure forever. Measuring that showed
         * corner hits locking onto exact fractions like 1/8 of bounces no matter how
         * big the box was, which would make [cornerChance] fiction.
         */
        private const val JITTER_RADIANS = 0.12f

        /**
         * Never let the direction get closer than this to straight-across or
         * straight-up-and-down, or the box would slide along one wall racking up
         * bounces that can never reach a corner.
         */
        private const val MIN_ANGLE_RADIANS = 0.20f

        /**
         * Average distance the box covers between bounces, as a fraction of the side
         * of the square it travels over. Measured from simulated play; used only for
         * the "per minute" estimates on screen, never for scoring.
         */
        private const val MEAN_CHORD_FACTOR = 0.768f

        /**
         * Longest frame the physics will accept, in seconds. Caps the step so a
         * stutter or a backgrounded app can never let the box tunnel through a wall.
         */
        private const val MAX_FRAME_SECONDS = 0.05f
    }

    var arenaSize: Float = 0f
        private set

    var x: Float = 0f
        private set

    var y: Float = 0f
        private set

    private var dirX = START_DIR_X
    private var dirY = START_DIR_Y

    var speedLevel: Int = 0
        private set

    var sizeLevel: Int = 0
        private set

    var valueLevel: Int = 0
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

    /** Box side length as a fraction of the arena, after size upgrades. */
    val boxFactor: Float
        get() = (BASE_BOX_FACTOR * SIZE_GROWTH_PER_LEVEL.pow(sizeLevel))
            .coerceAtMost(MAX_BOX_FACTOR)

    /** Box side length in pixels. */
    val boxSize: Float get() = arenaSize * boxFactor

    /**
     * How close to a corner the box has to land for the hit to count, in pixels.
     * Scales with the box, so it stays the same fraction of the box's own width.
     */
    val cornerTolerance: Float get() = boxSize * CORNER_FIT_TOLERANCE

    /** Largest legal x for the box's top-left corner. */
    val maxX: Float get() = arenaSize - boxSize

    /** Largest legal y for the box's top-left corner. */
    val maxY: Float get() = arenaSize - boxSize

    /** Box size as a multiple of its starting size, for display. */
    val sizeMultiplier: Float get() = boxFactor / BASE_BOX_FACTOR

    /** True once the box has grown as far as it is allowed to. */
    val isBoxAtMaxSize: Boolean get() = boxFactor >= MAX_BOX_FACTOR

    // ----------------------------------------------------------- derived speed

    /** Speed as a multiple of the starting speed (1.00x, 1.05x, 1.10x, ...). */
    val speedMultiplier: Float get() = SPEED_GROWTH_PER_LEVEL.pow(speedLevel)

    /** Current speed in pixels per second. */
    val speed: Float get() = arenaSize * BASE_SPEED_FACTOR * speedMultiplier

    // ----------------------------------------------------------- derived value

    /** What one corner hit is worth right now. */
    val pointsPerCorner: Int
        get() = BASE_POINTS_PER_CORNER + POINTS_PER_VALUE_LEVEL * valueLevel

    // ------------------------------------------------------------ corner odds

    /**
     * The chance that any one bounce lands in a corner, as a fraction from 0 to 1.
     *
     * The box travels over a square of side (arena - box), and a bounce scores if the
     * *other* axis is within [cornerTolerance] of either end of that side. So the
     * scoring part of each wall is 2 x tolerance out of a wall of (arena - box):
     *
     *     chance = 2 * tolerance / (arena - box)
     *
     * The arena cancels out, leaving a number that depends only on the box's size
     * relative to the arena -- which is why it reads the same on every screen and only
     * moves when you buy a size upgrade.
     */
    val cornerChance: Float
        get() {
            val travel = 1f - boxFactor
            if (travel <= 0f) return 1f
            return (2f * boxFactor * CORNER_FIT_TOLERANCE / travel).coerceIn(0f, 1f)
        }

    /**
     * Roughly how many bounces a minute of play produces. This is what the speed
     * upgrade buys: it does not change [cornerChance] -- a faster box follows the same
     * shaped path, it just gets around it sooner -- so what you buy is more rolls of
     * the same dice.
     */
    val bouncesPerMinute: Float
        get() {
            val travel = 1f - boxFactor
            if (travel <= 0f) return 0f
            return 60f * BASE_SPEED_FACTOR * speedMultiplier / (MEAN_CHORD_FACTOR * travel)
        }

    /** Estimated corner hits per minute. */
    val cornersPerMinute: Float get() = bouncesPerMinute * cornerChance

    /** Estimated points per minute: the one number all three upgrades move. */
    val pointsPerMinute: Float get() = cornersPerMinute * pointsPerCorner

    // ---------------------------------------------------------------- prices

    /** What the next speed upgrade costs right now. Rises 15% per purchase. */
    val speedUpgradeCost: Int get() = priceAtLevel(SPEED_UPGRADE_BASE_COST, speedLevel)

    /** What the next size upgrade costs right now. Rises 15% per purchase. */
    val sizeUpgradeCost: Int get() = priceAtLevel(SIZE_UPGRADE_BASE_COST, sizeLevel)

    /** What the next corner-value upgrade costs right now. Rises 15% per purchase. */
    val valueUpgradeCost: Int get() = priceAtLevel(VALUE_UPGRADE_BASE_COST, valueLevel)

    /**
     * The tiny epsilon keeps prices matching hand-arithmetic. 50 * 1.15 lands on
     * 57.49999999999999 in floating point, which would round down to 57 when anyone
     * working it out on paper expects 58.
     */
    private fun priceAtLevel(baseCost: Int, level: Int): Int =
        (baseCost * UPGRADE_COST_GROWTH.pow(level) + 1e-9).roundToInt()

    val canAffordSpeedUpgrade: Boolean get() = points >= speedUpgradeCost
    val canAffordSizeUpgrade: Boolean get() = points >= sizeUpgradeCost
    val canAffordValueUpgrade: Boolean get() = points >= valueUpgradeCost

    // ---------------------------------------------------------------- setup

    /**
     * Tells the engine how big the arena is. Called whenever the Canvas is measured or
     * the device rotates. The box keeps its relative position, so a rotation does not
     * teleport it.
     */
    fun setArenaSize(size: Float) {
        if (size <= 0f || size == arenaSize) return

        if (arenaSize > 0f) {
            val relX = x / arenaSize
            val relY = y / arenaSize
            arenaSize = size
            x = (relX * size).coerceIn(0f, maxX)
            y = (relY * size).coerceIn(0f, maxY)
        } else {
            arenaSize = size
            centerBox()
        }
    }

    private fun centerBox() {
        x = maxX / 2f
        y = maxY / 2f
    }

    // ---------------------------------------------------------------- loop

    /**
     * Advances the game by [deltaSeconds] and reports what happened. Counters and
     * points are updated here, so the caller only has to read them.
     */
    fun update(deltaSeconds: Float): Hit {
        if (!isRunning || arenaSize <= 0f || deltaSeconds <= 0f) return Hit.NONE

        val dt = deltaSeconds.coerceAtMost(MAX_FRAME_SECONDS)
        x += dirX * speed * dt
        y += dirY * speed * dt

        val maxX = maxX
        val maxY = maxY
        var touchedVertical = false   // left or right wall
        var touchedHorizontal = false // top or bottom wall

        if (x <= 0f) {
            x = 0f
            dirX = abs(dirX)
            touchedVertical = true
        } else if (x >= maxX) {
            x = maxX
            dirX = -abs(dirX)
            touchedVertical = true
        }

        if (y <= 0f) {
            y = 0f
            dirY = abs(dirY)
            touchedHorizontal = true
        } else if (y >= maxY) {
            y = maxY
            dirY = -abs(dirY)
            touchedHorizontal = true
        }

        if (!touchedVertical && !touchedHorizontal) return Hit.NONE

        // One bounce event = one wall hit, even if two walls were touched at once.
        wallHits++

        val tolerance = cornerTolerance
        val nearLeft = x <= tolerance
        val nearRight = x >= maxX - tolerance
        val nearTop = y <= tolerance
        val nearBottom = y >= maxY - tolerance

        // The box is already flush against the wall it hit -- it was clamped above --
        // and [CORNER_FIT_TOLERANCE] guarantees it is within a whisker of flush on the
        // other axis too. We deliberately do NOT nudge it the rest of the way into the
        // corner: measuring showed that snap drains bounces from the ends of each wall
        // and drops the real corner rate to about 0.63x of what the geometry says,
        // which would make the percentage on screen a lie.
        if ((nearLeft || nearRight) && (nearTop || nearBottom)) {
            cornerHits++
            points += pointsPerCorner
            jitterDirection()
            return Hit.CORNER
        }

        jitterDirection()
        return Hit.WALL
    }

    /**
     * Nudges the direction of travel a little, keeping it pointing the way the bounce
     * just sent it. See [JITTER_RADIANS] for why this is here.
     */
    private fun jitterDirection() {
        val signX = if (dirX >= 0f) 1f else -1f
        val signY = if (dirY >= 0f) 1f else -1f
        val quarterTurn = (PI / 2.0).toFloat()

        var angle = atan2(abs(dirY), abs(dirX))
        angle += (random.nextFloat() - 0.5f) * 2f * JITTER_RADIANS
        angle = angle.coerceIn(MIN_ANGLE_RADIANS, quarterTurn - MIN_ANGLE_RADIANS)

        dirX = signX * cos(angle)
        dirY = signY * sin(angle)
    }

    // ---------------------------------------------------------------- actions

    fun start() {
        isRunning = true
    }

    fun pause() {
        isRunning = false
    }

    /** Clears the score and puts the box back in the middle, stopped. */
    fun reset() {
        isRunning = false
        wallHits = 0
        cornerHits = 0
        points = 0
        speedLevel = 0
        sizeLevel = 0
        valueLevel = 0
        dirX = START_DIR_X
        dirY = START_DIR_Y
        if (arenaSize > 0f) centerBox()
    }

    /**
     * Spends [speedUpgradeCost] points to make the box 5% faster, and pushes the price
     * of the next speed upgrade up by 15%.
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
     * Spends [sizeUpgradeCost] points to make the box 5% bigger, which widens the
     * corner fit tolerance with it and so raises [cornerChance]. Pushes the price of
     * the next size upgrade up by 15%.
     *
     * @return true if the purchase went through, false if there were not enough points
     *   or the box is already at its maximum size.
     */
    fun buySizeUpgrade(): Boolean {
        val price = sizeUpgradeCost
        if (points < price || isBoxAtMaxSize) return false
        points -= price
        sizeLevel++
        // The box just grew, so the room it has to move in shrank. Keep it legal.
        x = x.coerceIn(0f, maxX)
        y = y.coerceIn(0f, maxY)
        return true
    }

    /**
     * Spends [valueUpgradeCost] points to make every future corner hit worth one more
     * point, and pushes the price of the next value upgrade up by 15%.
     *
     * @return true if the purchase went through.
     */
    fun buyValueUpgrade(): Boolean {
        val price = valueUpgradeCost
        if (points < price) return false
        points -= price
        valueLevel++
        return true
    }

    // ---------------------------------------------------------------- snapshot

    /** Takes an immutable copy of the current state for the UI to draw. */
    fun snapshot(): GameSnapshot = GameSnapshot(
        x = x,
        y = y,
        boxSize = boxSize,
        arenaSize = arenaSize,
        wallHits = wallHits,
        cornerHits = cornerHits,
        points = points,
        speedLevel = speedLevel,
        sizeLevel = sizeLevel,
        valueLevel = valueLevel,
        speedMultiplier = speedMultiplier,
        sizeMultiplier = sizeMultiplier,
        pointsPerCorner = pointsPerCorner,
        cornerChance = cornerChance,
        cornersPerMinute = cornersPerMinute,
        pointsPerMinute = pointsPerMinute,
        speedUpgradeCost = speedUpgradeCost,
        sizeUpgradeCost = sizeUpgradeCost,
        valueUpgradeCost = valueUpgradeCost,
        isBoxAtMaxSize = isBoxAtMaxSize,
        isRunning = isRunning
    )
}