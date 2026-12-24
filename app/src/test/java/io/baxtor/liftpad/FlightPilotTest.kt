package io.baxtor.liftpad

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.*

class FlightPilotTest {
    private var at=200L
    private var pilot=FlightPilot()
    private fun tick(video:Boolean=true) = pilot.tick(at,video).also { at+=40 }
    private fun ready(config:Tuning=Tuning()) {
        pilot.enable(config)
        pilot.axes(Pad(),at)
        repeat(25) { tick() }
        assertEquals(FlightStage.READY,pilot.status.stage)
    }
    private fun launch() {
        pilot.triangle(true,at)
        repeat(17) { assertEquals(FlightStage.HOLD,tick().stage) }
        repeat(25) { assertEquals(MotorCommand.TAKEOFF,tick().action) }
        pilot.triangle(false,at)
        assertEquals(FlightStage.PILOT,tick().stage)
    }
    @Test fun cameraOnlyNeverEmitsControlOrStartsByStick() {
        pilot.axes(Pad(leftY=-1f),at)
        pilot.triangle(true,at)
        pilot.land()
        pilot.stop()
        repeat(60) {
            val s=tick()
            assertEquals(FlightStage.VIEW,s.stage)
            assertThrows(IllegalStateException::class.java) { s.bytes() }
        }
        pilot.enable(Tuning())
        repeat(30) { assertEquals(FlightStage.CENTER,tick().stage) }
        pilot.triangle(true,at)
        pilot.axes(Pad(),at)
        repeat(120) { assertEquals(MotorCommand.NONE,tick().action) }
        pilot.triangle(false,at)
        repeat(30) { tick() }
        pilot.triangle(true,at)
        repeat(4) { tick() }
        pilot.axes(Pad(r2=.75f),at)
        pilot.axes(Pad(),at)
        repeat(120) { assertArrayEquals(Wire.frame(Channels()),tick().bytes()) }
        pilot.triangle(false,at)
        repeat(25) { tick() }
        pilot.triangle(true,at)
        repeat(5) { tick() }
        tick(false)
        repeat(120) { assertEquals(MotorCommand.NONE,tick().action) }
    }

    @Test fun fourAxesBothProfilesPrecisionAndStaleInput() {
        for (swap in listOf(true,false)) {
            pilot=FlightPilot()
            ready(Tuning(swapVertical=swap))
            launch()
            val pad=Pad(leftX=1f,leftY=-1f,rightX=-1f,rightY=1f,l2=1f)
            pilot.axes(pad,at)
            val output=tick()
            assertEquals(if(swap) Channels(166,166,90,90) else Channels(166,90,166,90),output.axes)
            assertTrue(Wire.valid(output.bytes()))
            assertEquals(0,output.bytes()[10].toInt())
            pilot.fine(true)
            assertEquals(147,tick().axes.a)
            pilot.axes(Pad(r2=1f,l2=.3f),at)
            assertEquals(Channels(),tick().axes)
            pilot.axes(Pad(leftY=1f),at)
            repeat(25) { assertNotEquals(Channels(),tick().axes) }
            assertTrue(tick().expired)
            assertEquals(Channels(),pilot.status.axes)
            pilot.axes(Pad(leftX=Float.NaN),at)
            pilot.axes(Pad(leftX=1f),at)
            assertEquals(Channels(),tick().axes)
            pilot.axes(Pad(),at)
            pilot.axes(Pad(leftX=1f),at)
            assertNotEquals(Channels(),tick().axes)
            repeat(1750) { assertEquals(FlightStage.PILOT,tick().stage) }
        }
    }

    @Test fun crossDuringLaunchAndDuringLandingQueuesOnlyOneExtraBurst() {
        ready()
        pilot.triangle(true,at)
        repeat(18) { tick() }
        assertEquals(MotorCommand.TAKEOFF,pilot.status.action)
        pilot.land()
        repeat(25) {
            assertEquals(MotorCommand.LAND,tick().action)
            pilot.land()
        }
        assertEquals(MotorCommand.NONE,tick().action)
        assertFalse(pilot.confirmStill(pilot.status))
        repeat(25) { assertEquals(MotorCommand.LAND,tick().action) }
        val check=tick()
        assertEquals(2,check.landCount)
        repeat(50) { assertEquals(FlightStage.CHECK,tick().stage) }
        pilot.triangle(false,at)
        pilot.land()
        repeat(25) { assertEquals(MotorCommand.LAND,tick().action) }
        assertFalse(pilot.confirmStill(check))
        assertTrue(pilot.confirmStill(tick()))
        repeat(40) { assertEquals(FlightStage.CENTER,tick().stage) }
        pilot.axes(Pad(),at)
        repeat(25) { tick() }
        launch()
        assertEquals(2,pilot.status.requests)
    }

    @Test fun circlePreemptsEveryFlightStageAndStickMovementNeverRestartsTheMotors() {
        for (t in listOf(0,7,20,43,245)) {
            pilot=FlightPilot()
            ready()
            pilot.triangle(true,at)
            repeat(t) { tick() }
            if (t>200) { pilot.land(); tick(); pilot.land() }
            pilot.stop()
            pilot.land()
            repeat(24) {
                assertArrayEquals(byteArrayOf(-52,90,1,-125,9,102,-128,-128,-128,-128,4,4,-103,116),tick().bytes())
            }
            pilot.triangle(false,at)
            repeat(100) {
                pilot.axes(Pad(rightX=1f,rightY=if (it%2==0) 1f else -1f),at)
                pilot.triangle(true,at)
                assertArrayEquals(Wire.frame(Channels()),tick().bytes())
            }
            pilot.triangle(false,at)
            pilot.axes(Pad(),at)
            assertTrue(pilot.confirmStill(tick()))
            repeat(40) { assertEquals(FlightStage.CENTER,tick().stage) }
            pilot.axes(Pad(),at)
            repeat(26) { assertEquals(MotorCommand.NONE,tick().action) }
            launch()
        }
    }

    @Test fun lostVideoCentersThenLandsAndRecoveryRequiresAnotherLaunch() {
        ready()
        launch()
        pilot.axes(Pad(r2=1f),at)
        assertNotEquals(Channels(),tick().axes)
        repeat(75) {
            val s=tick(false)
            assertEquals(Channels(),s.axes)
            assertEquals(MotorCommand.NONE,s.action)
        }
        assertEquals(MotorCommand.LAND,tick(false).action)
        repeat(24) { assertEquals(MotorCommand.LAND,tick().action) }
        repeat(500) { assertEquals(FlightStage.CHECK,tick().stage) }
        assertEquals(MotorCommand.LAND,pilot.closingCommand())
        pilot.stop()
        assertEquals(MotorCommand.STOP,pilot.closingCommand())
    }

    @Test fun holdingCrossBlocksTriangleUntilBothReleased() {
        ready()
        pilot.cross(true)
        repeat(40) { tick() }
        pilot.triangle(true,at)
        repeat(30) { assertEquals(MotorCommand.NONE,tick().action) }
        pilot.cross(false)
        repeat(40) { assertEquals(FlightStage.CENTER,tick().stage) }
        pilot.triangle(false,at)
        repeat(25) { tick() }
        launch()
    }

    @Test fun launchAbortsIfVideoExpiresAndDoesNotResumeAfterwards() {
        ready()
        pilot.triangle(true,at)
        repeat(18) { tick() }
        assertFalse(pilot.status.stage.allowLens)
        assertEquals(MotorCommand.TAKEOFF,pilot.status.action)
        assertEquals(MotorCommand.LAND,tick(false).action)
        repeat(24) { assertEquals(MotorCommand.LAND,tick().action) }
        repeat(50) { assertEquals(FlightStage.CHECK,tick().stage) }
    }

    @Test fun videoRecoveryDoesNotRestoreAStaleMovement() {
        ready()
        launch()
        pilot.axes(Pad(r2=.9f),at)
        assertNotEquals(Channels(),tick().axes)
        repeat(3) { assertEquals(Channels(),tick(false).axes) }
        pilot.axes(Pad(r2=.7f),at)
        assertEquals(Channels(),tick().axes)
        pilot.axes(Pad(),at)
        pilot.axes(Pad(r2=.7f),at)
        assertNotEquals(Channels(),tick().axes)
    }

    @Test fun senderDelayCancelsHoldOrRequestsLanding() {
        ready()
        pilot.triangle(true,at)
        at+=1000
        assertEquals(FlightStage.CENTER,tick().stage)
        pilot.triangle(false,at)
        repeat(25) { tick() }
        launch()
        at+=600
        assertEquals(MotorCommand.LAND,tick().action)
    }

    @Test fun noMovementOrMixedActionsOutsidePilot() {
        for(stage in FlightStage.entries) {
            if(stage!=FlightStage.PILOT) assertThrows(IllegalStateException::class.java) {
                FlightStatus(stage,Channels(c=129)).bytes()
            }
            if(stage!=FlightStage.LAUNCH) assertThrows(IllegalStateException::class.java) {
                FlightStatus(stage,action=MotorCommand.TAKEOFF).bytes()
            }
        }
    }

    @Test fun loopbackVideoLensControlsAndLossUseDistinctFramesAndPorts() {
        val target=InetAddress.getLoopbackAddress()
        DatagramSocket(Wire.DEST,target).use { peer ->
            peer.soTimeout=500
            DatagramSocket(Wire.HELLO_PORT,target).use { vc ->
                DatagramSocket(Wire.DATA_PORT,target).use { rc ->
                    val radio=FlightRadio(pilot,vc,rc,InetSocketAddress(target,Wire.DEST)) { at }
                    fun receive(source:Int,expected:ByteArray) {
                        val packet=DatagramPacket(ByteArray(128),128)
                        peer.receive(packet)
                        assertEquals(source,packet.port)
                        assertArrayEquals(expected,packet.data.copyOf(packet.length))
                    }
                    radio.startVideo()
                    receive(Wire.HELLO_PORT,Wire.hello())
                    radio.tick(true){false}
                    radio.lens()
                    receive(Wire.HELLO_PORT,Wire.switchCamera())
                    assertEquals(MotorCommand.NONE,radio.finish { fail() })
                    ready()
                    launch()
                    pilot.axes(Pad(leftY=-1f,rightX=.8f,r2=.77f),at)
                    radio.tick(true){false}
                    receive(Wire.DATA_PORT,Wire.frame(Mixer.map(Pad(leftY=-1f,rightX=.8f,r2=.77f),Tuning()).encode(false)))
                    radio.tick(true){true}
                    var attempts=0
                    assertEquals(MotorCommand.STOP,radio.finish {
                        at+=it
                        if (++attempts==3) pilot.stop()
                    })
                    repeat(3) { receive(Wire.DATA_PORT,TriggerOutput(Phase.LAND,MotorCommand.LAND).packet()) }
                    repeat(24) { receive(Wire.DATA_PORT,TriggerOutput(Phase.STOP,MotorCommand.STOP).packet()) }
                    val out=ByteArrayOutputStream()
                    radio.trace.writeCsv(out)
                    val rows=out.toString("UTF-8").trim().lines()
                    assertEquals(31,rows.size)
                    assertTrue(",lens," in rows[2])
                    assertTrue(rows.all { it.split(',').size==9 })
                }
            }
        }
    }

    @Test fun heldCrossSendsOnlyTwoGroupsWithACenteredGap() {
        ready()
        launch()
        pilot.cross(true)
        val result=List(110) { tick().action }
        assertEquals(50,result.count { it==MotorCommand.LAND })
        assertEquals(MotorCommand.NONE,result[25])
        assertTrue(result.drop(51).all { it==MotorCommand.NONE })
        pilot.cross(false)
        pilot.cross(true)
        pilot.cross(false)
        assertEquals(25,List(80) { tick().action }.count { it==MotorCommand.LAND })
    }

    @Test fun labCanOnlySendOneCenteredFlagAfterSquare() {
        for (flag in BenchFlag.entries) {
            pilot=FlightPilot()
            pilot.enable(Tuning(),flag)
            pilot.axes(Pad(),at)
            repeat(30) { tick() }
            pilot.triangle(true,at)
            repeat(40) { assertArrayEquals(Wire.frame(Channels()),tick().bytes()) }
            pilot.square(true,at)
            repeat(17) { assertEquals(FlightStage.HOLD,tick().stage) }
            val code=flag.bit.toByte()
            repeat(25) {
                val b=tick().bytes()
                assertTrue(Wire.valid(b))
                assertArrayEquals(byteArrayOf(-52,90,1,-125,9,102,-128,-128,-128,-128,code,code,-103,116),b)
            }
            assertEquals(FlightStage.REVIEW,tick().stage)
            pilot.square(false,at)
            pilot.square(true,at)
            pilot.axes(Pad(r2=1f),at)
            repeat(150) { assertArrayEquals(Wire.frame(Channels()),tick().bytes()) }
            pilot.stop()
            repeat(24) { assertEquals(4,tick().bytes()[10].toInt()) }
        }
    }

    @Test fun labSignalMatchesBothObservedPacketsInReferenceCapture() {
        val controls=dualCameraControls().map { it.second }
        for (flag in BenchFlag.entries) {
            val data=FlightStatus(FlightStage.PROBE,experiment=flag).bytes()
            assertTrue(controls.any { data.contentEquals(it) })
        }
    }
}
