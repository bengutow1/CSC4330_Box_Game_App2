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
 * time. Corner hits are deliberately rare, so several tests simulate hours of play;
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
        speedLevel: Int = 0,
        cornerMultiplierLevel: Int = 0,
        maxMinutes: Int = 4000
    ) {
        var guard = 0
        val limit = framesPerMinute * maxMinutes
        while ((this.speedLevel < speedLevel || this.cornerMultiplierLevel < cornerMultiplierLevel) &&
            guard < limit
        ) {
            update(delta)
            if (this.speedLevel < speedLevel) buySpeedUpgrade()
            if (this.cornerMultiplierLevel < cornerMultiplierLevel) buyCornerMultiplierUpgrade()
            guard++
        }
    }

    /** Plays until at least [target] points are banked, or gives up after [maxMinutes]. */
    private fun GameEngine.playUntilPoints(target: Int, maxMinutes: Int = 200) {
        var guard = 0
        val limit = framesPerMinute * maxMinutes
        while (points < target && guard < limit) {
            update(delta)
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
        assertEquals(0, engine.cornerMultiplierLevel)
        assertEquals(0, engine.prestigeLevel)
        assertEquals(1, engine.boxes.size)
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
    fun cornerChanceNeverChangesSinceTheBoxNeverGrows() {
        val engine = runningEngine()
        val before = engine.cornerChance
        engine.playUpTo(speedLevel = 1, cornerMultiplierLevel = 1)
        assertEquals(
            "the box is a fixed size now, so odds per bounce never move",
            before, engine.cornerChance, 0.000001f
        )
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

    // -------------------------------------------------------------- scoring

    @Test
    fun aWallHitIsWorthOnePoint() {
        assertEquals(1, GameEngine.WALL_HIT_POINTS)
        val engine = runningEngine()
        assertEquals(1, engine.pointsPerWallHit)
    }

    @Test
    fun aCornerIsWorthThirtyPointsToStartWith() {
        assertEquals(30, GameEngine.BASE_CORNER_POINTS)
        val engine = runningEngine()
        assertEquals(30, engine.pointsPerCorner)
    }

    @Test
    fun pointsEqualWallPointsPlusCornerPoints() {
        val engine = runningEngine()
        engine.playMinutes(300)
        assertTrue("expected some corner hits", engine.cornerHits > 0)
        // No upgrades bought, so every hit was worth its base value.
        val plainWalls = engine.wallHits - engine.cornerHits
        val expected = plainWalls * engine.pointsPerWallHit + engine.cornerHits * engine.pointsPerCorner
        assertEquals(expected, engine.points)
    }

    @Test
    fun cornerMultiplierUpgradeStartsAtFiftyAndAddsTenPercentPerCorner() {
        val engine = runningEngine()
        assertEquals(50, GameEngine.CORNER_MULT_UPGRADE_BASE_COST)
        assertEquals(50, engine.cornerMultiplierUpgradeCost)

        engine.playUpTo(cornerMultiplierLevel = 1)
        assertEquals(1, engine.cornerMultiplierLevel)
        assertEquals("a corner should now be worth 30 * 1.10", 33, engine.pointsPerCorner)

        engine.playUpTo(cornerMultiplierLevel = 2)
        assertEquals("and now 30 * 1.10^2", 36, engine.pointsPerCorner)
    }

    @Test
    fun cornersEarnMoreAfterACornerMultiplierUpgrade() {
        val engine = runningEngine()
        engine.playUpTo(cornerMultiplierLevel = 1)
        val cornersBefore = engine.cornerHits
        val wallHitsBefore = engine.wallHits
        val pointsBefore = engine.points
        val valueNow = engine.pointsPerCorner
        // Play on until the next corner lands.
        var guard = 0
        while (engine.cornerHits == cornersBefore && guard < framesPerMinute * 500) {
            engine.update(delta)
            guard++
        }
        assertTrue("expected another corner hit", engine.cornerHits > cornersBefore)
        // Plain wall bounces along the way also earned a point each, on top of the
        // one corner's worth at the upgraded value.
        val plainWallBounces = (engine.wallHits - wallHitsBefore) - (engine.cornerHits - cornersBefore)
        val expected = pointsBefore + plainWallBounces * engine.pointsPerWallHit + valueNow
        assertEquals(expected, engine.points)
    }

    // ---------------------------------------------------------------- upgrades

    @Test
    fun upgradesAreRefusedWithoutEnoughPoints() {
        val engine = runningEngine()
        assertFalse(engine.buySpeedUpgrade())
        assertFalse(engine.buyCornerMultiplierUpgrade())
        assertFalse(engine.buyPrestige())
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.cornerMultiplierLevel)
        assertEquals(0, engine.prestigeLevel)
        assertEquals(0, engine.points)
    }

    @Test
    fun startingPricesAreTenFiftyAndFiveHundred() {
        val engine = runningEngine()
        assertEquals("speed", 10, engine.speedUpgradeCost)
        assertEquals("corner multiplier", 50, engine.cornerMultiplierUpgradeCost)
        assertEquals("prestige", 500, engine.prestigeCost)
    }

    @Test
    fun eachPurchaseMakesTheNextOneFifteenPercentDearer() {
        val engine = runningEngine()
        val expectedSpeed = listOf(10, 12, 13, 15, 17)
        val expectedCornerMult = listOf(50, 58, 66, 76, 87)

        for (level in expectedSpeed.indices) {
            assertEquals("speed price at level $level", expectedSpeed[level], engine.speedUpgradeCost)
            assertEquals(
                "corner-multiplier price at level $level",
                expectedCornerMult[level],
                engine.cornerMultiplierUpgradeCost
            )
            engine.playUpTo(speedLevel = level + 1, cornerMultiplierLevel = level + 1)
        }
    }

    @Test
    fun buyingOneUpgradeDoesNotChangeTheOthersPrice() {
        val engine = runningEngine()
        val cornerMultPriceBefore = engine.cornerMultiplierUpgradeCost
        val prestigePriceBefore = engine.prestigeCost
        engine.playUpTo(speedLevel = 2)
        assertEquals(2, engine.speedLevel)
        assertEquals(
            "corner-multiplier price should be untouched",
            cornerMultPriceBefore, engine.cornerMultiplierUpgradeCost
        )
        assertEquals("prestige price should be untouched", prestigePriceBefore, engine.prestigeCost)
    }

    @Test
    fun speedUpgradeAddsFivePercent() {
        val engine = runningEngine()
        val speedBefore = engine.speed
        engine.playUpTo(speedLevel = 1)
        assertEquals("speed should be exactly 5% higher", speedBefore * 1.05f, engine.speed, 0.01f)
        assertEquals(1.05f, engine.speedMultiplier, 0.0001f)
    }

    // ------------------------------------------------------------------ prestige

    @Test
    fun prestigeIsRefusedWithoutEnoughPoints() {
        val engine = runningEngine()
        assertFalse(engine.buyPrestige())
        assertEquals(0, engine.prestigeLevel)
        assertEquals(1, engine.boxes.size)
    }

    @Test
    fun prestigeResetsSpeedAndCornerMultiplierAndAddsABox() {
        val engine = runningEngine()
        engine.playUpTo(speedLevel = 2, cornerMultiplierLevel = 2)
        assertEquals(2, engine.speedLevel)
        assertEquals(2, engine.cornerMultiplierLevel)

        engine.playUntilPoints(engine.prestigeCost)
        assertTrue("expected enough points to prestige", engine.buyPrestige())

        assertEquals(1, engine.prestigeLevel)
        assertEquals("speed should reset", 0, engine.speedLevel)
        assertEquals("corner multiplier should reset", 0, engine.cornerMultiplierLevel)
        assertEquals("one more box should be bouncing", 2, engine.boxes.size)
    }

    @Test
    fun prestigeCostRisesFifteenPercentAfterAPurchase() {
        val engine = runningEngine()
        val firstCost = engine.prestigeCost
        engine.playUntilPoints(firstCost)
        assertTrue(engine.buyPrestige())
        assertEquals(575, engine.prestigeCost)
        assertNotEqualsInt(firstCost, engine.prestigeCost)
    }

    private fun assertNotEqualsInt(unexpected: Int, actual: Int) {
        assertTrue("expected price to change from $unexpected", unexpected != actual)
    }

    @Test
    fun extraBoxesRaiseBouncesPerMinute() {
        val engine = runningEngine()
        val before = engine.bouncesPerMinute
        engine.playUntilPoints(engine.prestigeCost)
        engine.buyPrestige()
        assertTrue("a second box should roughly double the bounce rate", engine.bouncesPerMinute > before * 1.9f)
    }

    // ---------------------------------------------------------------- misc

    @Test
    fun resetClearsEverything() {
        val engine = runningEngine()
        engine.playUpTo(speedLevel = 2, cornerMultiplierLevel = 1)
        engine.reset()
        assertEquals(0, engine.wallHits)
        assertEquals(0, engine.cornerHits)
        assertEquals(0, engine.points)
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.cornerMultiplierLevel)
        assertEquals(0, engine.prestigeLevel)
        assertEquals(1, engine.boxes.size)
        assertEquals(30, engine.pointsPerCorner)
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
        assertEquals(engine.prestigeCost, snap.prestigeCost)
        assertEquals(engine.boxes, snap.boxes)
        assertEquals(engine.x, snap.boxes.first().x, 0.0001f)
        assertEquals(engine.cornerChance, snap.cornerChance, 0.0001f)
        assertTrue(snap.isRunning)
    }
}
