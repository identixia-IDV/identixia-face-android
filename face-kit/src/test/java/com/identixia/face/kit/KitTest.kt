package com.identixia.face.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KitTest {
    @Test
    fun yamlSubset() {
        val values = Yaml.parse(
            """
            # product
            product:
              name: "Identixia Full"   # quoted
              edition: full
              version: 2.0.0
            runtime:
              threads: 4
              debug: false
            liveness:
              turnDegrees: 25.5
            tags:
              - mobile
              - "android"
            """.trimIndent()
        )
        val config = ProductConfiguration(values)
        assertEquals("Identixia Full", config.name)
        assertEquals("2.0.0", config.version)
        assertEquals(4, config.threads)
        assertEquals(25.5, config.number("liveness.turnDegrees")!!, 1e-9)
        assertEquals(listOf("mobile", "android"), values["tags"])
        assertEquals(false, dict(values["runtime"])["debug"])
    }

    @Test
    fun yawConvention() {
        assertEquals(HeadTurn.LEFT, HeadPose(25.0).turn(20.0))
        assertEquals(HeadTurn.RIGHT, HeadPose(-25.0).turn(20.0))
        assertNull(HeadPose(10.0).turn(20.0))
        assertEquals(12.3, HeadPose.of(mapOf("headPose" to mapOf("yaw" to 12.3)))!!.yaw, 1e-9)
    }

    @Test
    fun planMixesMovementAndExpression() {
        repeat(200) {
            val session = ActiveLivenessSession(LivenessPolicy(actions = 3))
            val c = session.challenges
            assertEquals(3, c.size)
            assertTrue(c.any { it.isMovement })
            assertTrue(c.any { !it.isMovement })
            for (i in 1 until c.size) assertTrue(c[i].kind != c[i - 1].kind)
        }
        val posesOnly = ActiveLivenessSession(LivenessPolicy(actions = 4), capabilities = setOf(LivenessSignal.POSE))
        assertTrue(posesOnly.challenges.all { it.isMovement })
        val seen = (1..300).flatMap { ActiveLivenessSession(LivenessPolicy(actions = 3)).challenges.map { it.id } }.toSet()
        assertTrue(seen.containsAll(listOf("turn-left", "turn-right", "look-up", "look-down", "blink", "smile", "mouth")))
    }

    private fun face(fill: Double = 0.8, dx: Double = 0.0, yaw: Double = 0.0, pitch: Double = 0.0, eyes: Double? = null, smile: Double? = null, mouth: Double? = null): LivenessReading {
        val guide = OvalGuide()
        val w = (fill * 2 * guide.radiusX * 1000).toFloat()
        val cx = ((guide.centerX + dx) * 1000).toFloat()
        val cy = (guide.centerY * 1000).toFloat()
        val box = FaceBox(cx - w / 2, cy - w * 0.65f, w, w * 1.3f)
        return LivenessReading(listOf(FaceSignals(box, HeadPose(yaw, pitch), eyes, smile, mouth)), 1000, 1000)
    }

    /** Feeds what a cooperative person does for each challenge. */
    private fun perform(session: ActiveLivenessSession): Int {
        var steps = 0
        while (session.phase != LivenessPhase.Checking && session.phase != LivenessPhase.Finished && steps < 400) {
            steps++
            val p = session.phase
            val reading = if (p !is LivenessPhase.Challenge || !p.armed) face(eyes = 0.95, smile = 0.05, mouth = 0.05) else when (val c = p.challenge) {
                is LivenessChallenge.Turn -> face(yaw = if (c.turn == HeadTurn.LEFT) 30.0 else -30.0, dx = 0.05)
                is LivenessChallenge.Look -> face(pitch = if (c.up) 20.0 else -20.0)
                is LivenessChallenge.Circle -> {
                    val order = listOf(30.0 to 0.0, 0.0 to 20.0, -30.0 to 0.0, 0.0 to -20.0)
                    val i = if (c.clockwise) steps % 4 else (4 - steps % 4) % 4
                    face(yaw = order[i].first, pitch = order[i].second)
                }
                LivenessChallenge.Blink -> if (steps % 2 == 0) face(eyes = 0.05) else face(eyes = 0.95)
                LivenessChallenge.Smile -> face(smile = 0.95)
                LivenessChallenge.OpenMouth -> face(mouth = 0.5)
            }
            session.update(reading)
        }
        return steps
    }

    @Test
    fun cooperativeSessionReachesTheCheck() {
        repeat(100) {
            val session = ActiveLivenessSession(LivenessPolicy(actions = 3, holdReadings = 2))
            perform(session)
            assertEquals("${session.challenges} ${session.failure}", LivenessPhase.Checking, session.phase)
        }
    }

    @Test
    fun faceOutsideTheOvalIsRefused() {
        val session = ActiveLivenessSession(LivenessPolicy())
        repeat(10) { session.update(face(fill = 0.3)) }
        assertEquals(LivenessPrompt.MoveCloser, session.prompt)
        repeat(10) { session.update(face(dx = 0.2)) }
        assertEquals(LivenessPrompt.Center, session.prompt)
        assertEquals(LivenessPhase.Positioning, session.phase)
    }

    @Test
    fun heldExpressionDoesNotPass() {
        val session = ActiveLivenessSession(LivenessPolicy(actions = 1, pool = listOf("smile")))
        repeat(5) { session.update(face()) }
        repeat(20) { session.update(face(smile = 0.95)) }
        assertTrue(session.phase is LivenessPhase.Challenge && !(session.phase as LivenessPhase.Challenge).armed)
        assertEquals(LivenessPrompt.Relax, session.prompt)
    }

    @Test
    fun mouthOpennessFromLandmarks() {
        // mobile.29 points of a closed mouth, measured on a device.
        val xs = DoubleArray(29) { 0.0 }; val ys = DoubleArray(29) { 0.0 }
        xs[22] = 273.35; ys[22] = 200.44; xs[23] = 305.51; ys[23] = 200.54
        xs[25] = 289.49; ys[25] = 197.82; xs[26] = 289.51; ys[26] = 200.47
        val face = mapOf("landmarks" to mapOf("points" to (0 until 29).map { mapOf("x" to xs[it], "y" to ys[it]) }))
        val closed = FaceSignals.mouthOpenness(face)!!
        assertTrue(closed < 0.14)
    }

    @Test
    fun policyFromConfiguration() {
        val config = ProductConfiguration(Yaml.parse("liveness:\n  actions: 3\n  turnDegrees: 25\n  actionTimeoutSeconds: 6"))
        val policy = LivenessPolicy.from(config, threshold = 0.6)
        assertEquals(3, policy.actions)
        assertEquals(25.0, policy.turnDegrees, 1e-9)
        assertEquals(6.0, policy.actionTimeout, 1e-9)
        assertEquals(0.6, policy.threshold, 1e-9)
    }
}
