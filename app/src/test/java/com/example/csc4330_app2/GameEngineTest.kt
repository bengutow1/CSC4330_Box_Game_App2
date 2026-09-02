package com.example.csc4330_app2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the game rules. These run on the JVM -- no emulator needed.
 * Run with: right-click GameEngineTest -> Run, or ./gradlew test
 */
class GameEngineTest {

    private val delta = 1f / 60f
    private val arena = 1000f

    private fun runningEngine(): GameEngine = GameEngine().apply {
        setArenaSize(arena)
        start()
    }

    private fun GameEngine.play(seconds: Int) {
        repeat((seconds * 60)) { update(delta) }
    }

    @Test
    fun newGameStartsAtZero() {
        val engine = GameEngine()
        engine.setArenaSize(arena)
        assertEquals(0, engine.wallHits)
        assertEquals(0, engine.cornerHits)
        assertEquals(0, engine.points)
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

    @Test
    fun upgradeIsRefusedWithoutEnoughPoints() {
        val engine = runningEngine()
        assertFalse(engine.buySpeedUpgrade())
        assertEquals(0, engine.speedLevel)
        assertEquals(0, engine.points)
    }

    @Test
    fun upgradeSpendsTwentyPointsAndSpeedsTheBoxUp() {
        val engine = runningEngine()
        // Play until the player can afford an upgrade.
        var frames = 0
        while (!engine.canAffordUpgrade && frames < 60 * 600) {
            engine.update(delta)
            frames++
        }
        assertTrue("should be able to afford an upgrade within 10 minutes", engine.canAffordUpgrade)

        val pointsBefore = engine.points
        val speedBefore = engine.speed

        assertTrue(engine.buySpeedUpgrade())

        assertEquals(pointsBefore - GameEngine.UPGRADE_COST, engine.points)
        assertEquals(1, engine.speedLevel)
        assertTrue("speed should increase after an upgrade", engine.speed > speedBefore)
        assertTrue("the speed increase should be noticeable", engine.speed > speedBefore * 1.1f)
    }

    @Test
    fun resetClearsEverything() {
        val engine = runningEngine()
        engine.play(60)
        engine.reset()
        assertEquals(0, engine.wallHits)
        assertEquals(0, engine.cornerHits)
        assertEquals(0, engine.points)
        assertEquals(0, engine.speedLevel)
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
        assertTrue(snap.isRunning)
    }
}