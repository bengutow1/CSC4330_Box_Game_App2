package com.example.csc4330_app2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Unit tests for the game rules. These run on the JVM -- no emulator needed.
 * Run with: right-click GameEngineTest -> Run.
 *
 * The engine takes a [Random] so these tests can seed it and get the same game every
 * time. Corner hits are deliberately rare now, so several tests simulate hours of play;
 * that is only arithmetic, so the whole suite still finishes in a couple of seconds.
 */
class GameEngineTest {

    private val delta = 1f / 60f
    private val arena = 1000f

    /** One simulated minute of frames. */
    private val framesPerMinute = 60 * 60

    private fun runningEngine(seed: Int = 7): GameEngine =
        GameEngine(Random(seed)).apply {
            setArenaSize(arena)
            start()
        }

    private fun GameEngine.playMinutes(minutes: Int) {
        repeat(framesPerMinute * minutes) { update(delta) }
    }

    /** Plays, buying the named upgrades as soon as they are affordable, until reached. */
    private fun GameEngine.playUpTo(
        sizeLevel: Int = 0,
        speedLevel: Int = 0,
        valueLevel: Int = 0,
        maxMinutes: Int = 4000
    ) {
        var guard = 0
        val limit = framesPerMinute * maxMinutes
        while ((this.sizeLevel < sizeLevel || this.speedLevel < speedLevel ||
                    this.valueLevel < valueLevel) && guard < limit
        ) {
            update(delta)
            if (this.sizeLevel < sizeLevel) buySizeUpgrade()
            if (this.speedLevel < speedLevel) buySpeedUpgrade()
            if (this.valueLevel < valueLevel) buyValueUpgrade()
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
        assertEquals(0, engine.valueLevel)
        assertFalse(engine.isRunning)
    }

    @Test
    fun boxNeverLeavesTheArena() {
        val engine = runningEngine()
        repeat(framesPerMinute * 5) {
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
        engine.playMinutes(1)
        assertTrue("expected some bounces in a minute", engine.wallHits > 0)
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

    // ------------------------------------------------- exact corner detection

    /**
     * The headline requirement: a corner hit must be a genuinely flush fit. This
     * asserts that on every corner hit the box was seated against BOTH walls to within
     * the fit tolerance -- no "close enough" hits sneak through.
     */
    @Test
    fun everyCornerHitIsFlushOnBothAxes() {
        val engine = runningEngine()
        var checked = 0
        repeat(framesPerMinute * 400) {
            if (engine.update(delta) == Hit.CORNER) {
                val tol = engine.cornerTolerance
                val flushX = engine.x <= tol || engine.x >= engine.maxX - tol
                val flushY = engine.y <= tol || engine.y >= engine.maxY - tol
                assertTrue("corner hit was not flush horizontally", flushX)
                assertTrue("corner hit was not flush vertically", flushY)
                checked++
            }
        }
        assertTrue("expected some corner hits to check", checked > 0)
    }

    @Test
    fun theFitToleranceIsAFewPixelsAtMost() {
        val engine = runningEngine()
        // On a 1000px arena the box is 90px, so 2% of that is under 2 pixels.
        assertTrue(
            "fit tolerance should be a sub-pixel-ish gap, was ${engine.cornerTolerance}px",
            engine.cornerTolerance < 3f
        )
        assertEquals(
            engine.boxSize * GameEngine.CORNER_FIT_TOLERANCE,
            engine.cornerTolerance,
            0.0001f
        )
    }

    @Test
    fun cornerHitsAreAlsoCountedAsWallHits() {
        val engine = runningEngine()
        engine.playMinutes(200)
        assertTrue(
            "corner hits should be a subset of wall hits",
            engine.cornerHits <= engine.wallHits
        )
    }

    // ------------------------------------------------------------- corner odds

    /**
     * The corner chance shown on screen has to match how often corners actually
     * happen. This is the test that caught an earlier bug where snapping the box into
     * the corner skewed the real rate to about 0.63x of the number being displayed.
     */
    @Test
    fun displayedCornerChanceMatchesTheRateActuallyObserved() {
        var observedSum = 0f
        var shown = 0f
        val seeds = listOf(3, 4, 5)
        for (seed in seeds) {
            val engine = runningEngine(seed)
            engine.playMinutes(600)
            observedSum += engine.cornerHits.toFloat() / engine.wallHits
            shown = engine.cornerChance
        }
        val observed = observedSum / seeds.size
        assertTrue(
            "shown ${shown * 100}% but observed ${observed * 100}%",
            abs(observed - shown) < 0.0015f
        )
    }

    @Test
    fun cornerChanceIsTheSameOnEveryScreenSize() {
        val small = GameEngine().apply { setArenaSize(300f) }
        val large = GameEngine().apply { setArenaSize(2400f) }
        assertEquals(small.cornerChance, large.cornerChance, 0.0001f)
    }

    @Test
    fun speedDoesNotChangeTheCornerChance() {
        val engine = runningEngine()
        val before = engine.cornerChance
        engine.playUpTo(speedLevel = 2)
        assertEquals(2, engine.speedLevel)
        assertEquals(
            "speed buys more bounces, not better odds per bounce",
            before, engine.cornerChance, 0.000001f
        )
    }

    @Test
    fun speedRaisesBouncesPerMinuteAndSoPointsPerMinute() {
        val engine = runningEngine()
        val bouncesBefore = engine.bouncesPerMinute
        val pointsBefore = engine.pointsPerMinute
        engine.playUpTo(speedLevel = 1)
        assertTrue("speed should raise the bounce rate", engine.bouncesPerMinute > bouncesBefore)
        assertTrue("and so the points rate", engine.pointsPerMinute > pointsBefore)
    }

    // ------------------------------------------------------------ corner value

    @Test
    fun aCornerIsWorthOnePointToStartWith() {
        val engine = runningEngine()
        assertEquals(1, GameEngine.BASE_POINTS_PER_CORNER)
        assertEquals(1, engine.pointsPerCorner)
    }

    @Test
    fun pointsAlwaysEqualCornerHitsTimesTheirValue() {
        val engine = runningEngine()
        engine.playMinutes(300)
        assertTrue("expected some corner hits", engine.cornerHits > 0)
        // No upgrades bought, so every corner was worth the base value.
        assertEquals(engine.cornerHits * engine.pointsPerCorner, engine.points)
    }

    @Test
    fun valueUpgradeStartsAtFiftyAndAddsOnePointPerCorner() {
        val engine = runningEngine()
        assertEquals(50, GameEngine.VALUE_UPGRADE_BASE_COST)
        assertEquals(50, engine.valueUpgradeCost)

        engine.playUpTo(valueLevel = 1)
        assertEquals(1, engine.valueLevel)
        assertEquals("a corner should now be worth 2", 2, engine.pointsPerCorner)

        engine.playUpTo(valueLevel = 2)
        assertEquals(3, engine.pointsPerCorner)
    }

    @Test
    fun cornersEarnMoreAfterAValueUpgrade() {
        val engine = runningEngine()
        engine.playUpTo(valueLevel = 1)
        val cornersBefore = engine.cornerHits
        val pointsBefore = engine.points
        // Play on until the next corner lands.
        var guard = 0
        while (engine.cornerHits == cornersBefore && guard < framesPerMinute * 500) {
            engine.update(delta)
            guard++
        }
        assertTrue("expected another corner hit", engine.cornerHits > cornersBefore)
        assertEquals(pointsBefore + 2, engine.points)
    }

    // ---------------------------------------------------------------- upgrades

    @Test
    fun upgradesAreRefusedWithoutEnoughPoints() {
        val engine = runningEngine()
        assertFalse(engine.buySpeedUpgrade())
        assertFalse(engine.buySizeUpgrade())
        assertFalse(engine.buyValueUpgrade())
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.sizeLevel)
        assertEquals(0, engine.valueLevel)
        assertEquals(0, engine.points)
    }

    @Test
    fun startingPricesAreFiveTenAndFifty() {
        val engine = runningEngine()
        assertEquals("size", 5, engine.sizeUpgradeCost)
        assertEquals("speed", 10, engine.speedUpgradeCost)
        assertEquals("value", 50, engine.valueUpgradeCost)
    }

    @Test
    fun eachPurchaseMakesTheNextOneFifteenPercentDearer() {
        val engine = runningEngine()
        val expectedSize = listOf(5, 6, 7, 8, 9)
        val expectedSpeed = listOf(10, 12, 13, 15, 17)
        val expectedValue = listOf(50, 58, 66, 76, 87)

        for (level in expectedSize.indices) {
            assertEquals("size price at level $level", expectedSize[level], engine.sizeUpgradeCost)
            assertEquals("speed price at level $level", expectedSpeed[level], engine.speedUpgradeCost)
            assertEquals("value price at level $level", expectedValue[level], engine.valueUpgradeCost)
            engine.playUpTo(
                sizeLevel = level + 1,
                speedLevel = level + 1,
                valueLevel = level + 1
            )
        }
    }

    @Test
    fun buyingOneUpgradeDoesNotChangeTheOthersPrice() {
        val engine = runningEngine()
        val sizePriceBefore = engine.sizeUpgradeCost
        val valuePriceBefore = engine.valueUpgradeCost
        engine.playUpTo(speedLevel = 2)
        assertEquals(2, engine.speedLevel)
        assertEquals("size price should be untouched", sizePriceBefore, engine.sizeUpgradeCost)
        assertEquals("value price should be untouched", valuePriceBefore, engine.valueUpgradeCost)
    }

    @Test
    fun speedUpgradeAddsFivePercent() {
        val engine = runningEngine()
        val speedBefore = engine.speed
        engine.playUpTo(speedLevel = 1)
        assertEquals("speed should be exactly 5% higher", speedBefore * 1.05f, engine.speed, 0.01f)
        assertEquals(1.05f, engine.speedMultiplier, 0.0001f)
    }

    @Test
    fun sizeUpgradeAddsFivePercent() {
        val engine = runningEngine()
        val sizeBefore = engine.boxSize
        engine.playUpTo(sizeLevel = 1)
        assertEquals("box should be exactly 5% bigger", sizeBefore * 1.05f, engine.boxSize, 0.01f)
    }

    @Test
    fun growingTheBoxRaisesTheCornerChance() {
        val engine = runningEngine()
        val before = engine.cornerChance
        engine.playUpTo(sizeLevel = 1)
        assertTrue("a bigger box should score more often", engine.cornerChance > before)
    }

    @Test
    fun growingTheBoxKeepsItInsideTheArena() {
        val engine = runningEngine()
        engine.playUpTo(sizeLevel = 6)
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
        assertEquals(0, engine.valueLevel)
        assertEquals(1, engine.pointsPerCorner)
        assertFalse(engine.isRunning)
    }

    @Test
    fun resizingKeepsTheBoxInsideTheArena() {
        val engine = runningEngine()
        engine.playMinutes(1)
        engine.setArenaSize(400f)
        assertTrue(engine.x >= 0f && engine.x <= engine.maxX)
        assertTrue(engine.y >= 0f && engine.y <= engine.maxY)
    }

    @Test
    fun snapshotMatchesTheEngine() {
        val engine = runningEngine()
        engine.playMinutes(5)
        val snap = engine.snapshot()
        assertEquals(engine.wallHits, snap.wallHits)
        assertEquals(engine.cornerHits, snap.cornerHits)
        assertEquals(engine.points, snap.points)
        assertEquals(engine.pointsPerCorner, snap.pointsPerCorner)
        assertEquals(engine.valueUpgradeCost, snap.valueUpgradeCost)
        assertEquals(engine.x, snap.x, 0.0001f)
        assertEquals(engine.cornerChance, snap.cornerChance, 0.0001f)
        assertTrue(snap.isRunning)
    }
}