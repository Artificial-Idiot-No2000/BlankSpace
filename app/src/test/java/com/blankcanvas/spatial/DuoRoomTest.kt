package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.battle.*
import java.net.InetAddress
import java.io.*
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assert.*

class DuoRoomTest {
    private val setup=DuoSetup(MatchKind.PRECISION,Partnership.DUEL,30,BattleDifficulty.STANDARD,1,0)

    @Test fun onlyPrivateAddressesAndBoundedScores() {
        assertNotNull(RoomWire.privateAddress("192.168.1.23"))
        assertNotNull(RoomWire.privateAddress("10.42.0.2"))
        assertNotNull(RoomWire.privateAddress("172.24.1.7"))
        for (key in listOf("","example.net","::1","127.0.0.1","192.168.1.255","1.2.3.4","10.1.2.65535","172.32.0.1"))
            assertNull(RoomWire.privateAddress(key))
        fun roundTrip(m: RoomMessage): RoomMessage {
            val out=ByteArrayOutputStream()
            RoomWire.send(DataOutputStream(out),m)
            return RoomWire.receive(DataInputStream(out.toByteArray().inputStream()))
        }
        assertEquals(RoomMessage.Setup(setup),roundTrip(RoomMessage.Setup(setup)))
        val valid=RoomMessage.Score(1,PeerScore(95,9988,100,finished=true))
        assertEquals(valid,roundTrip(valid))
        assertTrue(runCatching {roundTrip(RoomMessage.Score(1,PeerScore(12000)))}.isFailure)
        assertTrue(runCatching {roundTrip(RoomMessage.Score(1,PeerScore(points=-1)))}.isFailure)
        assertTrue(runCatching {roundTrip(RoomMessage.Start(-1))}.isFailure)
    }

    @Test fun clientsWaitForBothScenesAndReconnectWithTheSameRound() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            runBlocking(dispatcher) {
                withTimeout(25000) {
                    val game=CoroutineScope(dispatcher+SupervisorJob())
                    val local=InetAddress.getByName("127.0.0.1")
                    var abandoned=0
                    val sync=mutableListOf<Float>()
                    val received=mutableListOf<PeerScore>()
                    var starts=0
                    val pauses=mutableListOf<Boolean>()
                    fun device(port:Int)=DuoRoom(game,{starts++},{pauses.add(it)},{received.add(it)},
                        {abandoned++},local,port,{sync.add(it)})
                    val a=device(0)
                    a.host(setup)
                    val pin=a.state.first { it.status==RoomStatus.INVITING }.pin
                    val b=device(a.boundPort)
                    try {
                        b.join("127.0.0.1",pin)
                        b.state.first { it.connected && it.setup==setup && it.latency!=null }
                        b.ready()
                        a.state.first { it.ready && it.latency!=null }
                        a.begin()
                        b.state.first { it.round==1 }
                        a.sceneReady()
                        delay(650)
                        assertTrue(a.state.value.syncing)
                        assertTrue(pauses.last())
                        b.sceneReady()
                        a.state.first { !it.syncing }
                        b.state.first { !it.syncing }
                        assertEquals(2,sync.size)
                        a.update(3f,.5f,2f,260,false)
                        b.update(3.2f,.7f,1f,320,false)
                        while(received.size<2) delay(8)
                        b.setPaused(true)
                        a.state.first { it.peerPause }
                        // Close only the transport, simulating a Wi-Fi interruption without sending Leave.
                        val field=DuoRoom::class.java.getDeclaredField("link").apply { isAccessible=true }
                        val link=field.get(b)
                        val socket=link.javaClass.getDeclaredField("socket").apply { isAccessible=true }.get(link)
                        (socket as java.net.Socket).close()
                        a.state.first { it.reconnecting }
                        b.state.first { it.reconnecting }
                        a.state.first { it.connected && !it.syncing }
                        b.state.first { it.connected && !it.syncing }
                        assertEquals(0,abandoned)
                        assertEquals(2,starts)
                        assertEquals(4,sync.size)
                        assertEquals(3.2f,sync.last(),.002f)
                        assertTrue(a.state.value.peerPause && b.state.value.myPause)
                        assertTrue(pauses.last())
                        b.setPaused(false)
                        a.state.first { !it.peerPause }
                        assertFalse(pauses.last())
                        a.update(30f,.5f,1f,350,true)
                        b.update(30f,.8f,2f,365,true)
                        while(received.count { it.finished }<2) delay(8)
                        assertEquals(setOf(350,365),received.filter {it.finished}.map {it.points}.toSet())
                        a.settled()
                        b.settled()
                    } finally {
                        a.close()
                        b.close()
                        delay(50)
                        game.cancel()
                    }
                }
            }
        }
    }

    @Test fun peersNeverGainTimeOnResync() {
        val machine=BattleStateMachine()
        machine.configure(RoundOptions(MatchKind.PRECISION,Partnership.TEAM),30)
        machine.startBattle(3)
        machine.tick(6f,com.blankcanvas.spatial.core.paint.PaintAreaStats())
        machine.align(1f)
        assertEquals(3f,machine.elapsed,.0001f)
        machine.align(5.1f)
        assertEquals(5.1f,machine.elapsed,.0001f)
        assertEquals(25,machine.state.value.secondsLeft)
    }

    @Test fun immediateExitDeliversBothTerritoryScoresAndDoesNotAbandonFinishedGame() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            runBlocking(dispatcher) {
                withTimeout(20000) {
                    val game = CoroutineScope(dispatcher + SupervisorJob())
                    val local = InetAddress.getByName("127.0.0.1")
                    val results = mutableListOf<PeerScore>()
                    var lost = 0
                    fun device(port: Int) = DuoRoom(game, {}, {}, {results.add(it)}, {lost++}, local, port)
                    val a = device(0)
                    val gameOptions = setup.copy(kind=MatchKind.TERRITORY, style=Partnership.TEAM)
                    a.host(gameOptions)
                    val pin = a.state.first {it.status==RoomStatus.INVITING}.pin
                    val b = device(a.boundPort)
                    try {
                        b.join("127.0.0.1", pin)
                        b.state.first {it.setup == gameOptions}
                        b.ready()
                        a.state.first {it.ready}
                        a.begin()
                        b.state.first {it.round == 1}
                        a.update(30f,.40f,.60f,0,true)
                        while (results.isEmpty()) delay(5)
                        b.update(30f,.62f,.32f,0,true)
                        b.settled()
                        b.close()
                        a.state.first { it.status==RoomStatus.ERROR }
                        assertEquals(listOf(PeerScore(40,60,0,true),PeerScore(62,32,0,true)), results)
                        assertEquals(0, lost)
                    } finally {
                        a.close()
                        b.close()
                        game.cancel()
                    }
                }
            }
        }
    }

    @Test fun twoLocalPlayersWrongCodeReadyPauseFinalAndRematch() {
        val dispatcher=Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            runBlocking(dispatcher) {
                withTimeout(30000) {
                    val game=CoroutineScope(dispatcher+SupervisorJob())
                    val local=InetAddress.getByName("127.0.0.1")
                    val started=mutableListOf<DuoSetup>()
                    val paused=mutableListOf<Boolean>()
                    val points=mutableListOf<PeerScore>()
                    var disconnected=0
                    fun device(port: Int) = DuoRoom(game,{started.add(it)},{paused.add(it)},
                        {points.add(it)},{disconnected++},local,port)
                    val one=device(0)
                    one.host(setup)
                    val pin=one.state.first {it.status==RoomStatus.INVITING}.pin
                    val two=device(one.boundPort)
                    try {
                        two.join("127.0.0.1","000000")
                        two.state.first {it.status==RoomStatus.ERROR}
                        assertEquals(RoomStatus.INVITING,one.state.value.status)
                        two.join("127.0.0.1",pin)
                        two.state.first {it.connected && it.setup==setup}
                        one.begin()
                        assertTrue(started.isEmpty())
                        two.ready()
                        one.state.first {it.ready}
                        one.begin()
                        two.state.first {it.round==1}
                        assertEquals(listOf(setup,setup),started)
                        two.setPaused(true)
                        one.state.first {it.peerPause}
                        assertEquals(true,paused.last())
                        one.setPaused(true)
                        two.state.first {it.peerPause}
                        two.setPaused(false)
                        one.state.first {!it.peerPause}
                        assertTrue(paused.last())
                        one.setPaused(false)
                        two.state.first {!it.peerPause}
                        assertFalse(paused.last())
                        one.update(30f,0f,0f,350,true)
                        two.update(30f,0f,0f,400,true)
                        while(points.size<2) delay(10)
                        assertEquals(setOf(350,400),points.map {it.points}.toSet())
                        assertTrue(points.all {it.finished})
                        one.settled()
                        two.settled()
                        two.ready()
                        one.state.first {it.ready}
                        one.begin()
                        two.state.first {it.round==2}
                        assertEquals(4,started.size)
                        two.close()
                        one.state.first {it.status==RoomStatus.ERROR}
                        assertEquals(1,disconnected)
                    } finally {
                        two.close()
                        one.close()
                        delay(40)
                        game.cancel()
                    }
                }
            }
        } finally {dispatcher.close()}
    }
}
