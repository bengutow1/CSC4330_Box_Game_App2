package com.example.csc4330_app2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Unit tests for the game rules. These run on the JVM -- no emulator needed.
 * Run with: right-click GameEngineTest -> Run, or ./gradlew test
 *
 * The engine takes a [Random] so these tests can seed it and get the same game
 * every time.
 */
class GameEngineTest {

    private val delta = 1f / 60f
    private val arena = 1000f

    private fun runningEngine(seed: Int = 7): GameEngine =
        GameEngine(Random(seed)).apply {
            setArenaSize(arena)
            start()
        }

    private fun GameEngine.play(seconds: Int) {
        repeat(seconds * 60) { update(delta) }
    }

    /** Plays until the given upgrade levels are bought, then keeps playing. */
    private fun GameEngine.playUpTo(sizeLevel: Int = 0, speedLevel: Int = 0) {
        var guard = 0
        while ((this.sizeLevel < sizeLevel || this.speedLevel < speedLevel) && guard < 60 * 60 * 600) {
            update(delta)
            if (this.sizeLevel < sizeLevel) buySizeUpgrade()
            if (this.speedLevel < speedLevel) buySpeedUpgrade()
            guard++
        }
    }

    // ------------------------------------------------------------------ basics

    @Test
    fun newGameStartsAtZero() {
        val engine = GameEngine()
        engine.setArenaSize(arena)
        assertEquals(0, engine.wallHits)
        assertEquals(0, engine.cornerHits)
        assertEquals(0, engine.points)
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.sizeLevel)
        assertFalse(engine.isRunning)
    }

    @Test
    fun boxNeverLeavesTheArena() {
        val engine = runningEngine()
        repeat(60 * 120) {
            engine.update(delta)
            assertTrue("x went below 0", engine.x >= -0.01f)
            assertTrue("y went below 0", engine.y >= -0.01f)
            assertTrue("x went past the right wall", engine.x <= engine.maxX + 0.01f)
            assertTrue("y went past the bottom wall", engine.y <= engine.maxY + 0.01f)
        }
    }

    @Test
    fun wallHitsIncreaseWhileTheBoxBounces() {
        val engine = runningEngine()
        engine.play(30)
        assertTrue("expected some bounces in 30 seconds", engine.wallHits > 0)
    }

    @Test
    fun everyCornerHitIsWorthFivePoints() {
        val engine = runningEngine()
        engine.play(120)
        assertTrue("expected at least one corner hit in 2 minutes", engine.cornerHits > 0)
        assertEquals(engine.cornerHits * GameEngine.POINTS_PER_CORNER, engine.points)
    }

    @Test
    fun cornerHitsAreAlsoCountedAsWallHits() {
        val engine = runningEngine()
        engine.play(120)
        assertTrue(
            "corner hits should be a subset of wall hits",
            engine.cornerHits <= engine.wallHits
        )
    }

    @Test
    fun pausedGameDoesNotMove() {
        val engine = runningEngine()
        engine.update(delta)
        engine.pause()
        val x = engine.x
        val y = engine.y
        repeat(100) { assertEquals(Hit.NONE, engine.update(delta)) }
        assertEquals(x, engine.x, 0.0001f)
        assertEquals(y, engine.y, 0.0001f)
    }

    // ------------------------------------------------------- the scoring area

    @Test
    fun theCornerScoringAreaIsExactlyOneBoxWide() {
        val engine = runningEngine()
        assertEquals(engine.boxSize, engine.cornerTolerance, 0.0001f)
    }

    @Test
    fun theCornerScoringAreaGrowsWithTheBox() {
        val engine = runningEngine()
        val before = engine.cornerTolerance
        engine.playUpTo(sizeLevel = 1)
        assertEquals(1, engine.sizeLevel)
        assertTrue("the scoring area should grow with the box", engine.cornerTolerance > before)
        assertEquals(engine.boxSize, engine.cornerTolerance, 0.0001f)
    }

    // ------------------------------------------------------------- corner odds

    /**
     * The headline check: the corner chance shown on screen has to match how often
     * corners actually happen. This is the test that caught the original bug, where
     * snapping the box into the corner skewed the real rate to about 0.76 of the
     * number being displayed.
     */
    @Test
    fun displayedCornerChanceMatchesTheRateActuallyObserved() {
        for (seed in listOf(1, 2, 3)) {
            val engine = runningEngine(seed)
            engine.play(60 * 40) // 40 minutes of simulated play
            val observed = engine.cornerHits.toFloat() / engine.wallHits
            val shown = engine.cornerChance
            assertTrue(
                "seed $seed: shown ${shown * 100}% but observed ${observed * 100}%",
                abs(observed - shown) < 0.03f
            )
        }
    }

    @Test
    fun displayedCornerChanceStillMatchesAfterTheBoxGrows() {
        val engine = runningEngine(seed = 11)
        engine.playUpTo(sizeLevel = 8)
        val wallsAtStart = engine.wallHits
        val cornersAtStart = engine.cornerHits
        engine.play(60 * 40)
        val observed =
            (engine.cornerHits - cornersAtStart).toFloat() / (engine.wallHits - wallsAtStart)
        assertTrue(
            "shown ${engine.cornerChance * 100}% but observed ${observed * 100}%",
            abs(observed - engine.cornerChance) < 0.03f
        )
    }

    @Test
    fun growingTheBoxRaisesTheCornerChance() {
        val engine = runningEngine()
        val before = engine.cornerChance
        engine.playUpTo(sizeLevel = 1)
        assertTrue("a bigger box should score more often", engine.cornerChance > before)
    }

    @Test
    fun speedDoesNotChangeTheCornerChance() {
        val engine = runningEngine()
        val before = engine.cornerChance
        engine.playUpTo(speedLevel = 2)
        assertEquals(2, engine.speedLevel)
        assertEquals(
            "speed buys more bounces, not better odds per bounce",
            before, engine.cornerChance, 0.0001f
        )
    }

    @Test
    fun speedRaisesBouncesPerMinuteAndSoCornersPerMinute() {
        val engine = runningEngine()
        val bouncesBefore = engine.bouncesPerMinute
        val cornersBefore = engine.cornersPerMinute
        engine.playUpTo(speedLevel = 1)
        assertTrue("speed should raise the bounce rate", engine.bouncesPerMinute > bouncesBefore)
        assertTrue("and so the corner rate", engine.cornersPerMinute > cornersBefore)
    }

    @Test
    fun cornerChanceIsTheSameOnEveryScreenSize() {
        val small = GameEngine().apply { setArenaSize(300f) }
        val large = GameEngine().apply { setArenaSize(2400f) }
        assertEquals(small.cornerChance, large.cornerChance, 0.0001f)
    }

    // ---------------------------------------------------------------- upgrades

    @Test
    fun upgradesAreRefusedWithoutEnoughPoints() {
        val engine = runningEngine()
        assertFalse(engine.buySpeedUpgrade())
        assertFalse(engine.buySizeUpgrade())
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.sizeLevel)
        assertEquals(0, engine.points)
    }

    @Test
    fun speedUpgradeCostsFiftyAndSpeedsTheBoxUp() {
        val engine = runningEngine()
        while (!engine.canAffordSpeedUpgrade) engine.update(delta)

        val pointsBefore = engine.points
        val speedBefore = engine.speed
        assertTrue(engine.buySpeedUpgrade())

        assertEquals(pointsBefore - GameEngine.SPEED_UPGRADE_COST, engine.points)
        assertEquals(50, GameEngine.SPEED_UPGRADE_COST)
        assertEquals(1, engine.speedLevel)
        assertTrue("the speed increase should be noticeable", engine.speed > speedBefore * 1.1f)
    }

    @Test
    fun sizeUpgradeCostsTwentyFiveAndGrowsTheBoxByFivePercent() {
        val engine = runningEngine()
        while (!engine.canAffordSizeUpgrade) engine.update(delta)

        val pointsBefore = engine.points
        val sizeBefore = engine.boxSize
        assertTrue(engine.buySizeUpgrade())

        assertEquals(pointsBefore - GameEngine.SIZE_UPGRADE_COST, engine.points)
        assertEquals(25, GameEngine.SIZE_UPGRADE_COST)
        assertEquals(1, engine.sizeLevel)
        assertEquals("the box should be exactly 5% bigger", sizeBefore * 1.05f, engine.boxSize, 0.01f)
    }

    @Test
    fun theBoxStopsGrowingAtItsCap() {
        val engine = runningEngine()
        engine.playUpTo(sizeLevel = 40)
        assertTrue("the box should hit its cap", engine.isBoxAtMaxSize)
        val sizeAtCap = engine.boxSize
        // Even with points in hand, no further growth is allowed.
        while (!engine.canAffordSizeUpgrade) engine.update(delta)
        assertFalse("buying past the cap should be refused", engine.buySizeUpgrade())
        assertEquals(sizeAtCap, engine.boxSize, 0.0001f)
    }

    @Test
    fun growingTheBoxKeepsItInsideTheArena() {
        val engine = runningEngine()
        engine.playUpTo(sizeLevel = 20)
        assertTrue(engine.x >= 0f && engine.x <= engine.maxX)
        assertTrue(engine.y >= 0f && engine.y <= engine.maxY)
    }

    // ------------------------------------------------------------------ misc

    @Test
    fun resetClearsEverything() {
        val engine = runningEngine()
        engine.playUpTo(sizeLevel = 2, speedLevel = 1)
        engine.reset()
        assertEquals(0, engine.wallHits)
        assertEquals(0, engine.cornerHits)
        assertEquals(0, engine.points)
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.sizeLevel)
        assertFalse(engine.isRunning)
    }

    @Test
    fun resizingKeepsTheBoxInsideTheArena() {
        val engine = runningEngine()
        engine.play(10)
        engine.setArenaSize(400f)
        assertTrue(engine.x >= 0f && engine.x <= engine.maxX)
        assertTrue(engine.y >= 0f && engine.y <= engine.maxY)
    }

    @Test
    fun snapshotMatchesTheEngine() {
        val engine = runningEngine()
        engine.play(30)
        val snap = engine.snapshot()
        assertEquals(engine.wallHits, snap.wallHits)
        assertEquals(engine.cornerHits, snap.cornerHits)
        assertEquals(engine.points, snap.points)
        assertEquals(engine.x, snap.x, 0.0001f)
        assertEquals(engine.cornerChance, snap.cornerChance, 0.0001f)
        assertTrue(snap.isRunning)
    }
}