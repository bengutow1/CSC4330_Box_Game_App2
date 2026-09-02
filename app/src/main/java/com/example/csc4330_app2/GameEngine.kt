package com.example.csc4330_app2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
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
 * The engine mutates plain vars for speed; the Compose UI reads one of these
 * per frame and recomposes off it. Because it's a data class, Compose can
 * compare instances cheaply.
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
    val speedMultiplier: Float = 1f,
    val sizeMultiplier: Float = 1f,
    val cornerChance: Float = 0f,
    val cornersPerMinute: Float = 0f,
    val isBoxAtMaxSize: Boolean = false,
    val isRunning: Boolean = false
) {
    val canAffordSpeedUpgrade: Boolean get() = points >= GameEngine.SPEED_UPGRADE_COST
    val canAffordSizeUpgrade: Boolean get() = points >= GameEngine.SIZE_UPGRADE_COST
}

/**
 * All of the game rules for the bouncing box, with no Android or Compose classes
 * involved.
 *
 * Keeping the rules in a plain Kotlin class means the whole game can be unit
 * tested on the JVM (see GameEngineTest) without an emulator, and the composable
 * only has to worry about drawing.
 *
 * Coordinate system: the arena is a square whose top-left corner is (0, 0) and
 * whose side length is [arenaSize]. The box position ([x], [y]) is the top-left
 * corner of the box, so the box is inside the arena when 0 <= x <= [maxX].
 */
class GameEngine(private val random: Random = Random.Default) {

    companion object {
        /** Points awarded for landing the box flush in a corner. */
        const val POINTS_PER_CORNER = 5

        /** Cost of one speed upgrade. */
        const val SPEED_UPGRADE_COST = 50

        /** Cost of one box-size upgrade. */
        const val SIZE_UPGRADE_COST = 25

        /** Each size upgrade makes the box this much bigger (5%). */
        const val SIZE_GROWTH_PER_LEVEL = 1.05f

        /** Starting box side length, as a fraction of the arena side. */
        private const val BASE_BOX_FACTOR = 0.09f

        /**
         * The box may not grow past this fraction of the arena.
         *
         * Size upgrades compound -- a bigger box scores more, which buys more size --
         * so without a cap the box runs away and corner chance pins at 100% within
         * about ten minutes, at which point every bounce scores and the counter stops
         * meaning anything. This cap works out to a ceiling of about 67% corner
         * chance, reached after roughly 21 upgrades. Raise it if you want a longer
         * or more forgiving climb.
         */
        private const val MAX_BOX_FACTOR = 0.25f

        /** Starting speed, in arena-widths per second. Scales with screen size. */
        private const val BASE_SPEED_FACTOR = 0.42f

        /** Speed added by each upgrade, in arena-widths per second. */
        private const val SPEED_STEP_FACTOR = 0.09f

        /** Ignore frames longer than this so the box never tunnels through a wall. */
        private const val MAX_FRAME_SECONDS = 0.05f

        /** Direction the box sets off in. Unequal components, so it starts off skewed. */
        private const val START_DIR_X = 0.8507f
        private const val START_DIR_Y = 0.5257f

        /**
         * Each bounce nudges the direction by up to this many radians (about 7
         * degrees) either way.
         *
         * Without this the game is perfectly deterministic: every bounce snaps the
         * box to an exact wall coordinate, so the path collapses into a short
         * repeating loop and the box traces the same figure forever. Measuring it
         * showed corner hits locking onto exact fractions like 1/8 or 1/12 of
         * bounces no matter how big the box was -- so the corner odds shown on
         * screen would have been fiction. The nudge breaks the loop, which makes
         * bounce positions spread evenly along the walls and makes [cornerChance]
         * an honest number.
         */
        private const val JITTER_RADIANS = 0.12f

        /**
         * Never let the direction get closer than this to straight-across or
         * straight-up-and-down, or the box would slide along one wall racking up
         * bounces that can never reach a corner.
         */
        private const val MIN_ANGLE_RADIANS = 0.20f

        /**
         * Average distance the box covers between bounces, as a fraction of the
         * side of the square it travels over. Measured from 8 hours of simulated
         * play; used only for the "corners per minute" estimate on screen.
         */
        private const val MEAN_CHORD_FACTOR = 0.768f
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
        get() {
            var factor = BASE_BOX_FACTOR
            repeat(sizeLevel) { factor *= SIZE_GROWTH_PER_LEVEL }
            return factor.coerceAtMost(MAX_BOX_FACTOR)
        }

    /** Box side length in pixels. */
    val boxSize: Float get() = arenaSize * boxFactor

    /**
     * How close to a corner the box has to be for a bounce to count.
     *
     * This is exactly one box width, so the scoring area in each corner is the
     * same size as the box -- it grows automatically when the box does.
     */
    val cornerTolerance: Float get() = boxSize

    /** Largest legal x for the box's top-left corner. */
    val maxX: Float get() = arenaSize - boxSize

    /** Largest legal y for the box's top-left corner. */
    val maxY: Float get() = arenaSize - boxSize

    /** Box size as a multiple of its starting size, for display. */
    val sizeMultiplier: Float get() = boxFactor / BASE_BOX_FACTOR

    /** True once the box has grown as far as it is allowed to. */
    val isBoxAtMaxSize: Boolean get() = boxFactor >= MAX_BOX_FACTOR

    // ----------------------------------------------------------- derived speed

    /** Current speed in pixels per second. */
    val speed: Float
        get() = arenaSize * (BASE_SPEED_FACTOR + SPEED_STEP_FACTOR * speedLevel)

    /** Speed as a multiple of the starting speed, for display (1.00x, 1.21x, ...). */
    val speedMultiplier: Float
        get() = (BASE_SPEED_FACTOR + SPEED_STEP_FACTOR * speedLevel) / BASE_SPEED_FACTOR

    // ------------------------------------------------------------ corner odds

    /**
     * The chance that any one bounce lands in a corner, as a fraction from 0 to 1.
     *
     * The box travels over a square of side (arena - box), and a bounce scores if
     * the *other* axis is within one box width of either end of that side. So the
     * scoring part of each wall is 2 x box, out of a wall of length (arena - box):
     *
     *     chance = 2 * box / (arena - box)
     *
     * The arena cancels out, leaving a number that depends only on how big the box
     * is relative to the arena -- which is why it is the same on every screen and
     * only moves when you buy a size upgrade.
     */
    val cornerChance: Float
        get() {
            val travel = 1f - boxFactor
            if (travel <= 0f) return 1f
            return (2f * boxFactor / travel).coerceIn(0f, 1f)
        }

    /**
     * Roughly how many bounces a minute of play produces.
     *
     * This is what the speed upgrade buys. It does not change [cornerChance] --
     * a faster box follows the same shaped path, it just gets around it sooner --
     * so what you are really buying is more rolls of the same dice.
     */
    val bouncesPerMinute: Float
        get() {
            val travel = 1f - boxFactor
            if (travel <= 0f) return 0f
            val speedFactor = BASE_SPEED_FACTOR + SPEED_STEP_FACTOR * speedLevel
            return 60f * speedFactor / (MEAN_CHORD_FACTOR * travel)
        }

    /** Estimated corner hits per minute: the one number both upgrades move. */
    val cornersPerMinute: Float get() = bouncesPerMinute * cornerChance

    val canAffordSpeedUpgrade: Boolean get() = points >= SPEED_UPGRADE_COST
    val canAffordSizeUpgrade: Boolean get() = points >= SIZE_UPGRADE_COST

    // ---------------------------------------------------------------- setup

    /**
     * Tells the engine how big the arena is. Called whenever the Canvas is
     * measured or the device rotates. The box keeps its relative position, so a
     * rotation does not teleport it.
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
            dirX = kotlin.math.abs(dirX)
            touchedVertical = true
        } else if (x >= maxX) {
            x = maxX
            dirX = -kotlin.math.abs(dirX)
            touchedVertical = true
        }

        if (y <= 0f) {
            y = 0f
            dirY = kotlin.math.abs(dirY)
            touchedHorizontal = true
        } else if (y >= maxY) {
            y = maxY
            dirY = -kotlin.math.abs(dirY)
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

        // The box is already sitting flush against the wall it hit (it was clamped
        // above). We deliberately do NOT also snap it into the exact corner: doing
        // that teleports the box up to a full box-width sideways, which looks like
        // a glitch and, more importantly, drains bounces away from the ends of each
        // wall -- measuring it showed the real corner rate falling to about 0.76 of
        // what the geometry says, which would make [cornerChance] a lie.
        if ((nearLeft || nearRight) && (nearTop || nearBottom)) {
            cornerHits++
            points += POINTS_PER_CORNER
            jitterDirection()
            return Hit.CORNER
        }

        jitterDirection()
        return Hit.WALL
    }

    /**
     * Nudges the direction of travel a little, keeping it pointing the way the
     * bounce just sent it. See [JITTER_RADIANS] for why this is here.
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
        dirX = START_DIR_X
        dirY = START_DIR_Y
        if (arenaSize > 0f) centerBox()
    }

    /**
     * Spends [SPEED_UPGRADE_COST] points to make the box permanently faster.
     *
     * Note this does not change [cornerChance]: a faster box follows the same path,
     * it just gets there sooner. What it buys is more bounces per minute, so more
     * rolls of the same dice.
     *
     * @return true if the purchase went through, false if there were not enough points.
     */
    fun buySpeedUpgrade(): Boolean {
        if (points < SPEED_UPGRADE_COST) return false
        points -= SPEED_UPGRADE_COST
        speedLevel++
        return true
    }

    /**
     * Spends [SIZE_UPGRADE_COST] points to make the box 5% bigger, which widens the
     * corner scoring area with it and so raises [cornerChance].
     *
     * @return true if the purchase went through, false if there were not enough
     *   points or the box is already at its maximum size.
     */
    fun buySizeUpgrade(): Boolean {
        if (points < SIZE_UPGRADE_COST || isBoxAtMaxSize) return false
        points -= SIZE_UPGRADE_COST
        sizeLevel++
        // The box just grew, so the room it has to move in shrank. Keep it legal.
        x = x.coerceIn(0f, maxX)
        y = y.coerceIn(0f, maxY)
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
        speedMultiplier = speedMultiplier,
        sizeMultiplier = sizeMultiplier,
        cornerChance = cornerChance,
        cornersPerMinute = cornersPerMinute,
        isBoxAtMaxSize = isBoxAtMaxSize,
        isRunning = isRunning
    )
}