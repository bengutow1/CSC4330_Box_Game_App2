package com.example.csc4330_app2

/** What a single call to [GameEngine.update] produced. */
enum class Hit {
    /** The box did not touch a wall this frame. */
    NONE,

    /** The box bounced off a wall, but not near a corner. */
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
    val cornerTolerance: Float = 0f,
    val wallHits: Int = 0,
    val cornerHits: Int = 0,
    val points: Int = 0,
    val speedLevel: Int = 0,
    val speedMultiplier: Float = 1f,
    val isRunning: Boolean = false
) {
    val canAffordUpgrade: Boolean get() = points >= GameEngine.UPGRADE_COST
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
class GameEngine {

    companion object {
        /** Points awarded for landing the box flush in a corner. */
        const val POINTS_PER_CORNER = 5

        /** Cost of one speed upgrade. */
        const val UPGRADE_COST = 20

        /** Box side length, as a fraction of the arena side. */
        private const val BOX_FACTOR = 0.09f

        /** Starting speed, in arena-widths per second. Scales with screen size. */
        private const val BASE_SPEED_FACTOR = 0.42f

        /** Speed added by each upgrade, in arena-widths per second. */
        private const val SPEED_STEP_FACTOR = 0.09f

        /**
         * How close to a corner the box has to be for a bounce to count as a
         * corner hit, as a fraction of the arena side. Raise this to score more
         * often, lower it to make corners rarer.
         */
        private const val CORNER_TOLERANCE_FACTOR = 0.15f

        /** Ignore frames longer than this so the box never tunnels through a wall. */
        private const val MAX_FRAME_SECONDS = 0.05f

        /**
         * Direction of travel. The two components are deliberately unequal
         * (roughly the golden ratio) so the box does not retrace the same diamond
         * forever -- that is what makes corner hits happen every so often instead
         * of never.
         */
        private const val START_DIR_X = 0.8507f
        private const val START_DIR_Y = 0.5257f
    }

    var arenaSize: Float = 0f
        private set

    var boxSize: Float = 0f
        private set

    var x: Float = 0f
        private set

    var y: Float = 0f
        private set

    private var dirX = START_DIR_X
    private var dirY = START_DIR_Y

    var speedLevel: Int = 0
        private set

    var wallHits: Int = 0
        private set

    var cornerHits: Int = 0
        private set

    var points: Int = 0
        private set

    var isRunning: Boolean = false
        private set

    /** Largest legal x for the box's top-left corner. */
    val maxX: Float get() = arenaSize - boxSize

    /** Largest legal y for the box's top-left corner. */
    val maxY: Float get() = arenaSize - boxSize

    /** Current speed in pixels per second. */
    val speed: Float
        get() = arenaSize * (BASE_SPEED_FACTOR + SPEED_STEP_FACTOR * speedLevel)

    /** Speed as a multiple of the starting speed, for display (1.00x, 1.21x, ...). */
    val speedMultiplier: Float
        get() = (BASE_SPEED_FACTOR + SPEED_STEP_FACTOR * speedLevel) / BASE_SPEED_FACTOR

    /** Size of the scoring zone in each corner, in pixels. */
    val cornerTolerance: Float get() = arenaSize * CORNER_TOLERANCE_FACTOR

    val canAffordUpgrade: Boolean get() = points >= UPGRADE_COST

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
            boxSize = size * BOX_FACTOR
            x = (relX * size).coerceIn(0f, maxX)
            y = (relY * size).coerceIn(0f, maxY)
        } else {
            arenaSize = size
            boxSize = size * BOX_FACTOR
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

        if ((nearLeft || nearRight) && (nearTop || nearBottom)) {
            // Snap the box so it sits perfectly flush in the corner, then send it
            // back inward on both axes.
            if (nearLeft) {
                x = 0f
                dirX = kotlin.math.abs(dirX)
            } else {
                x = maxX
                dirX = -kotlin.math.abs(dirX)
            }
            if (nearTop) {
                y = 0f
                dirY = kotlin.math.abs(dirY)
            } else {
                y = maxY
                dirY = -kotlin.math.abs(dirY)
            }
            cornerHits++
            points += POINTS_PER_CORNER
            return Hit.CORNER
        }

        return Hit.WALL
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
        dirX = START_DIR_X
        dirY = START_DIR_Y
        if (arenaSize > 0f) centerBox()
    }

    /**
     * Spends [UPGRADE_COST] points to make the box permanently faster.
     *
     * @return true if the purchase went through, false if there were not enough points.
     */
    fun buySpeedUpgrade(): Boolean {
        if (points < UPGRADE_COST) return false
        points -= UPGRADE_COST
        speedLevel++
        return true
    }

    // ---------------------------------------------------------------- snapshot

    /** Takes an immutable copy of the current state for the UI to draw. */
    fun snapshot(): GameSnapshot = GameSnapshot(
        x = x,
        y = y,
        boxSize = boxSize,
        arenaSize = arenaSize,
        cornerTolerance = cornerTolerance,
        wallHits = wallHits,
        cornerHits = cornerHits,
        points = points,
        speedLevel = speedLevel,
        speedMultiplier = speedMultiplier,
        isRunning = isRunning
    )
}