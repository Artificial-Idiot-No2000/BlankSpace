package com.blankcanvas.spatial.core.battle

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class DuoSetup(
    val kind: MatchKind,
    val style: Partnership,
    val duration: Int,
    val difficulty: BattleDifficulty,
    val count: Int,
    val palette: Int,
) {
    init {
        require(style!=Partnership.SOLO && duration in setOf(30,90,180))
        require(count in 1..2 && palette in 0..15)
    }
}

internal sealed interface RoomMessage {
    data class Setup(val config: DuoSetup): RoomMessage
    data class Ready(val value: Boolean): RoomMessage
    data class Start(val round: Int): RoomMessage
    data class Pause(val round: Int,val paused: Boolean): RoomMessage
    data class Score(val round: Int,val score: PeerScore): RoomMessage
    data class Clock(val round:Int,val elapsedMs:Int,val delayMs:Int): RoomMessage
    data class Prepared(val round:Int,val elapsedMs:Int): RoomMessage
    data class Echo(val at:Long,val reply:Boolean): RoomMessage
    data object Leave: RoomMessage
    data object Ping: RoomMessage
}

/** Fixed-size, typed messages. Room discovery is separate. No objects or files cross this channel. */
internal object RoomWire {
    private const val HEADER = 0x42434C32
    private val random = SecureRandom()
    fun pin() = (100000+random.nextInt(900000)).toString()

    fun privateAddress(text: String): InetAddress? {
        val words=text.trim().split('.')
        if (words.size!=4 || words.any { it.length !in 1..3 || it.any { c -> c !in '0'..'9' } ||
            it.toInt() !in 0..255 }) return null
        return InetAddress.getByAddress(ByteArray(4) {words[it].toInt().toByte()})
            .takeIf { it.isSiteLocalAddress && words.last().toInt()!=255 }
    }

    fun local(): InetAddress? = Collections.list(NetworkInterface.getNetworkInterfaces())
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { when { it.name.startsWith("wlan") -> 0;it.name.startsWith("eth") -> 1;else -> 2 } }
        .flatMap { Collections.list(it.inetAddresses) }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }

    private fun proof(nonce: ByteArray,pin: String) = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(pin.toByteArray(Charsets.US_ASCII),"HmacSHA256")); doFinal(nonce)
    }

    fun authenticate(host: Boolean, pin: String, input: DataInputStream, output: DataOutputStream,
                     accepted:(String)->Unit={}): Boolean {
        val nonce=ByteArray(16)
        fun result(ok:Boolean):Boolean {
            if(ok) accepted(proof(nonce+byteArrayOf(1),pin).joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') })
            return ok
        }
        if(host) {
            random.nextBytes(nonce)
            output.writeInt(HEADER)
            output.write(nonce)
            output.flush()
            val received=ByteArray(32)
            input.readFully(received)
            val ok=MessageDigest.isEqual(received,proof(nonce,pin))
            output.writeBoolean(ok);output.flush()
            return result(ok)
        }
        if (input.readInt()!=HEADER) return false
        input.readFully(nonce)
        output.write(proof(nonce,pin));output.flush()
        return result(input.readBoolean())
    }

    fun send(out: DataOutputStream, msg: RoomMessage) = with(out) {
        when(msg) {
            RoomMessage.Ping -> writeByte(0)
            is RoomMessage.Echo -> {writeByte(6);writeLong(msg.at);writeBoolean(msg.reply)}
            is RoomMessage.Prepared -> {writeByte(7);writeInt(msg.round);writeInt(msg.elapsedMs)}
            is RoomMessage.Clock -> {writeByte(8);writeInt(msg.round);writeInt(msg.elapsedMs);writeShort(msg.delayMs)}
            RoomMessage.Leave -> writeByte(9)
            is RoomMessage.Setup -> with(msg.config) {
                writeByte(1);writeByte(kind.ordinal);writeByte(style.ordinal);writeByte(duration)
                writeByte(difficulty.ordinal);writeByte(count);writeByte(palette)
            }
            is RoomMessage.Ready -> {writeByte(2);writeBoolean(msg.value)}
            is RoomMessage.Start -> {writeByte(3);writeInt(msg.round)}
            is RoomMessage.Pause -> {writeByte(4);writeInt(msg.round);writeBoolean(msg.paused)}
            is RoomMessage.Score -> with(msg.score) {
                writeByte(5);writeInt(msg.round);writeShort(paint);writeShort(rival)
                writeInt(points);writeBoolean(finished)
            }
        }
        flush()
    }

    fun receive(input: DataInputStream): RoomMessage = with(input) {
        fun flag() = readUnsignedByte().also { require(it in 0..1) }==1
        fun round() = readInt().also {require(it in 1..100000)}
        fun coverage() = readUnsignedShort().also {require(it<=10000)}
        when(readUnsignedByte()) {
            0 -> RoomMessage.Ping
            1 -> RoomMessage.Setup(DuoSetup(MatchKind.entries[readUnsignedByte()],
                Partnership.entries[readUnsignedByte()],readUnsignedByte(),
                BattleDifficulty.entries[readUnsignedByte()],readUnsignedByte(),readUnsignedByte()))
            2 -> RoomMessage.Ready(flag())
            3 -> RoomMessage.Start(round())
            4 -> RoomMessage.Pause(round(),flag())
            5 -> RoomMessage.Score(round(),PeerScore(coverage(),coverage(),
                readInt().also {require(it in 0..500000)},flag()))
            6 -> RoomMessage.Echo(readLong(),flag())
            7 -> RoomMessage.Prepared(round(),readInt().also { require(it in 0..180000) })
            8 -> RoomMessage.Clock(round(),readInt().also { require(it in 0..180000) },
                readUnsignedShort().also { require(it<=1800) })
            9 -> RoomMessage.Leave
            else -> throw IOException("Unsupported match message")
        }
    }
}

internal enum class RoomStatus { CLOSED, OPENING, INVITING, CONNECTED, ERROR }
internal data class RoomState(
    val status: RoomStatus=RoomStatus.CLOSED, val hosting: Boolean=false, val address: String="",
    val pin: String="", val setup: DuoSetup?=null, val ready: Boolean=false, val message: String="",
    val myPause: Boolean=false, val peerPause: Boolean=false, val round: Int=0,
    val latency:Int?=null, val syncing:Boolean=false, val reconnecting:Boolean=false,
) {
    val connected get() = status==RoomStatus.CONNECTED
    val open get() = status!=RoomStatus.CLOSED
}

/** Per-connection resources. Closing a lobby interrupts both accept and read, even during setup. */
private class Link: Closeable {
    @Volatile var listener: ServerSocket?=null
    @Volatile var socket: Socket?=null
    @Volatile var closed=false
    var continuity=""
        private set
    private data class Packet(val message: RoomMessage, val sent: CountDownLatch? = null)
    private val output = ArrayBlockingQueue<Packet>(48)
    @Volatile private var pendingFinal: CountDownLatch? = null

    fun finishAndClose() {
        try {
            // A player can close the result sheet before the writer gets its next turn.
            // Wait only on the IO worker, and only for a queued final score.
            pendingFinal?.await(750, TimeUnit.MILLISECONDS)
            if(!closed && socket?.isConnected==true) {
                val done=CountDownLatch(1)
                if(output.offer(Packet(RoomMessage.Leave,done))) done.await(350,TimeUnit.MILLISECONDS)
            }
        } finally {
            close()
        }
    }

    override fun close() {
        closed=true
        runCatching {listener?.close()}
        runCatching {socket?.close()}
        pendingFinal?.countDown()
        output.clear()
    }

    fun send(message: RoomMessage) {
        if (closed) return
        val sent = if (message is RoomMessage.Score && message.score.finished) {
            CountDownLatch(1).also { pendingFinal = it }
        } else null
        if (!output.offer(Packet(message, sent))) close()
    }

    fun connect(address: InetAddress, port: Int, pin: String, host: Boolean, resume:Boolean=false, ready: (Int)->Unit): Socket {
        if (!host) {
            val peer=Socket()
            socket=peer
            check(!closed)
            peer.connect(InetSocketAddress(address,port),if(resume) 950 else 5000)
            check(handshake(peer,pin,false)) { "PIN" }
            return peer
        }
        val server=ServerSocket()
        listener=server
        check(!closed)
        server.reuseAddress=true
        server.bind(InetSocketAddress(address,port),1)
        server.soTimeout=if(resume) 8500 else 120000
        ready(server.localPort)
        repeat(5) {
            val client=server.accept()
            socket=client
            check(!closed)
            if ((client.inetAddress.isSiteLocalAddress || address.isLoopbackAddress && client.inetAddress.isLoopbackAddress)
                && runCatching {handshake(client,pin,true)}.getOrDefault(false)) {
                server.close()
                return client
            }
            client.close()
        }
        error("PIN")
    }

    private fun handshake(peer: Socket,pin: String,host: Boolean): Boolean {
        peer.tcpNoDelay=true
        peer.soTimeout=5000
        return RoomWire.authenticate(host,pin,DataInputStream(peer.getInputStream()),DataOutputStream(peer.getOutputStream())) { continuity=it }
    }

    fun pump(peer: Socket, dispatch: (RoomMessage)->Unit) {
        peer.soTimeout=4900
        val input=DataInputStream(BufferedInputStream(peer.getInputStream()))
        val out=DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
        val writer=thread(name="BlankCanvas-score",isDaemon=true) {
            try {
                var echo=0L
                while (!closed) {
                    val now=System.nanoTime()
                    if(echo==0L || now-echo>=1_200_000_000L) {
                        RoomWire.send(out,RoomMessage.Echo(now,false))
                        echo=now
                    }
                    val packet = output.poll(600,TimeUnit.MILLISECONDS)
                    RoomWire.send(out, packet?.message ?: RoomMessage.Ping)
                    packet?.sent?.countDown()
                }
            } catch (_:Exception) {
                close()
            }
        }
        try {
            var started=System.nanoTime()
            var packets=0
            while(!closed) {
                val msg=RoomWire.receive(input)
                val now=System.nanoTime()
                if (now-started>1_000_000_000L) { started=now;packets=0 }
                check(++packets<=40)
                if(msg is RoomMessage.Echo && !msg.reply) send(msg.copy(reply=true))
                else if (msg!=RoomMessage.Ping) dispatch(msg)
            }
        } finally {
            close()
            writer.interrupt()
        }
    }
}

/** Lobby transitions and game callbacks are serialized on the caller's main dispatcher. */
internal class DuoRoom(
    private val main: CoroutineScope,
    private val start: (DuoSetup)->Unit,
    private val pause: (Boolean)->Unit,
    private val score: (PeerScore)->Unit,
    private val lost: ()->Unit,
    private val localTest: InetAddress?=null,
    private val port: Int=43731,
    private val align:(Float)->Unit={},
) {
    private val ui=MutableStateFlow(RoomState())
    val state=ui.asStateFlow()
    @Volatile private var link: Link?=null
    var boundPort=port
        private set
    private var running=false
    private var finalSent=false
    private var lastSent=-1f
    private var other: PeerScore?=null
    private var peerDeadline=0L
    private var activeAddress:InetAddress?=null
    private var continuity=""
    private var clockJob:Job?=null
    private var timeout:Job?=null
    private var myTime=0
    private var peerTime:Int?=null
    private var scene=false
    private var latest:PeerScore?=null
    private var recoveringSince=0L

    fun host(setup: DuoSetup) = connect(true,setup,"",RoomWire.pin())
    fun join(ip: String,pin: String) {
        if ((RoomWire.privateAddress(ip)==null && localTest==null) ||
            pin.length!=6 || pin.any {it !in '0'..'9'}) {
            ui.value=RoomState(RoomStatus.ERROR,message="请检查局域网地址和六位房间码")
            return
        }
        connect(false,null,ip.trim(),pin)
    }

    private fun connect(host: Boolean, setup: DuoSetup?, ip: String, pin: String) {
        close()
        val c=Link()
        link=c
        ui.value=RoomState(RoomStatus.OPENING,host,ip,pin,setup)
        main.launch(Dispatchers.IO) {
            var connected=false
            try {
                val address=localTest ?: (if(host) RoomWire.local() else RoomWire.privateAddress(ip))
                    ?: error("IP")
                val peer=c.connect(address,port,pin,host) { actual ->
                    main.launch {
                        if (link===c) {
                            boundPort=actual
                            ui.value=ui.value.copy(status=RoomStatus.INVITING,address=address.hostAddress.orEmpty())
                        }
                    }
                }
                connected=true
                main.launch {
                    if(link===c) {
                        activeAddress=address
                        continuity=c.continuity
                        ui.value=ui.value.copy(status=RoomStatus.CONNECTED,pin="")
                        if (setup!=null) c.send(RoomMessage.Setup(setup))
                    }
                }
                c.pump(peer) { msg -> main.launch {if(link===c) receive(c,msg)} }
            } catch (e:Exception) {
                val message=when {
                    connected -> "另一位玩家已断开"
                    e.message=="IP" -> "请连接同一 Wi-Fi，再创建房间"
                    e.message=="PIN" -> "房间码不正确或已失效"
                    e is SocketTimeoutException -> "连接超时，请重新创建或加入"
                    else -> "连接失败，请确认地址、网络与房间状态"
                }
                main.launch {if(link===c) disconnected(c,message)}
            } finally {
                c.close()
                main.launch {if(link===c) disconnected(c,"对方已离开房间")}
            }
        }
    }

    fun ready() {
        val s=ui.value
        if (!s.connected || s.hosting || s.setup==null || running) return
        ui.value=s.copy(ready=!s.ready)
        link?.send(RoomMessage.Ready(!s.ready))
    }

    fun begin() {
        val s=ui.value
        if (!s.connected || !s.hosting || !s.ready || s.setup==null || running) return
        link?.send(RoomMessage.Start(s.round+1))
        play(s)
    }

    private fun play(s: RoomState) {
        running=true
        lastSent=-1f
        finalSent=false
        peerDeadline=0L
        recoveringSince=0L
        myTime=0
        peerTime=null
        latest=null
        scene=false
        other=null
        ui.value=s.copy(round=s.round+1,ready=false,myPause=false,peerPause=false)
        start(checkNotNull(s.setup))
    }

    /** Called after the scene and the local countdown exist. Slow graph preparation on one
     * device cannot consume the other player's first seconds. */
    fun sceneReady() {
        val s=ui.value
        if(!running || !s.connected || scene) return
        scene=true
        ui.value=s.copy(syncing=true)
        pause(true)
        armDeadline(s.round,18_000L)
        link?.send(RoomMessage.Prepared(s.round,myTime))
        agree()
    }

    private fun armDeadline(round:Int,delayMs:Long) {
        timeout?.cancel()
        timeout=main.launch {
            delay(delayMs)
            val s=ui.value
            if(running && s.round==round && (s.syncing || s.reconnecting))
                failed("同步超时，本局未计入战绩")
        }
    }

    private fun agree() {
        val s=ui.value
        val otherTime=peerTime ?: return
        if(!running || !s.hosting || !scene || !s.syncing || s.reconnecting || clockJob?.isActive==true) return
        val at=maxOf(myTime,otherTime).coerceAtMost((s.setup?.duration ?: 180)*1000)
        val latency=(s.latency ?: 0).coerceIn(0,720)
        link?.send(RoomMessage.Clock(s.round,at,550-latency/2))
        releaseAfter(550,at)
    }

    private fun releaseAfter(delayMs:Int,at:Int) {
        val c=link
        clockJob?.cancel()
        clockJob=main.launch {
            delay(delayMs.toLong())
            val s=ui.value
            if(link!==c || !running || !s.syncing || s.reconnecting) return@launch
            timeout?.cancel()
            if(!finalSent) align(at*.001f)
            peerDeadline=System.nanoTime()+12_000_000_000L
            val resumed=s.copy(syncing=false,message="")
            ui.value=resumed
            recoveringSince=0L
            pause(resumed.myPause || resumed.peerPause)
        }
    }

    private fun disconnected(old:Link,message:String) {
        if(link!==old) return
        val s=ui.value
        val address=activeAddress
        if(!running || !scene || !s.connected || address==null || continuity.isEmpty() ||
            (finalSent && other?.finished==true)) { failed(message);return }
        if(recoveringSince==0L) recoveringSince=System.nanoTime()
        val deadline=recoveringSince+10_000_000_000L
        val remaining=(deadline-System.nanoTime())/1_000_000L
        if(remaining<300L) { failed("重连超时，本局未计入战绩");return }
        clockJob?.cancel()
        peerTime=null
        ui.value=s.copy(syncing=true,reconnecting=true,message="连接中断，正在重新连接…")
        pause(true)
        armDeadline(s.round,remaining)
        val key=continuity
        val atPort=boundPort
        val candidate=Link()
        link=candidate
        main.launch(Dispatchers.IO) {
            var c=candidate
            while(link===c && System.nanoTime()<deadline) {
                var joined=false
                try {
                    delay(if(s.hosting) 40L else 260L)
                    if(link!==c) return@launch
                    val peer=c.connect(address,atPort,key,s.hosting,true) {}
                    joined=true
                    withContext(main.coroutineContext.minusKey(Job)) {
                        if(link===c) {
                            val state=ui.value
                            ui.value=state.copy(reconnecting=false,message="正在校准双方进度")
                            c.send(RoomMessage.Pause(s.round,state.myPause))
                            latest?.let { c.send(RoomMessage.Score(s.round,it)) }
                            c.send(RoomMessage.Prepared(s.round,myTime))
                            agree()
                        }
                    }
                    val restored=c
                    c.pump(peer) { msg -> main.launch { if(link===restored) receive(restored,msg) } }
                } catch(cancel:CancellationException) {
                    throw cancel
                } catch(_:Exception) {
                    // A client may reconnect before the host has received the network change.
                } finally {
                    c.close()
                }
                if(link!==c) return@launch
                if(joined) {
                    val dropped=c
                    main.launch { if(link===dropped) disconnected(dropped,"连接再次中断") }
                    return@launch
                }
                val retry=Link()
                withContext(main.coroutineContext.minusKey(Job)) { if(link===c) link=retry }
                c=retry
            }
        }
    }

    private fun receive(c: Link, msg: RoomMessage) {
        val s=ui.value
        if (!s.connected) return
        when(msg) {
            is RoomMessage.Setup -> if (!s.hosting && s.setup==null) ui.value=s.copy(setup=msg.config) else c.close()
            is RoomMessage.Ready -> if(s.hosting && (!running || other?.finished==true)) ui.value=s.copy(ready=msg.value)
            is RoomMessage.Start -> {
                if (!s.hosting && !running && s.ready && msg.round==s.round+1) play(s) else c.close()
            }
            is RoomMessage.Pause -> if (msg.round==s.round && running && !finalSent) {
                ui.value=s.copy(peerPause=msg.paused)
                pause(s.syncing || s.myPause || msg.paused)
            }
            is RoomMessage.Score -> if (msg.round==s.round && running && other?.finished!=true) {
                other=msg.score
                score(msg.score)
            }
            RoomMessage.Leave -> failed("另一位玩家已离开")
            is RoomMessage.Echo -> {
                val rtt=(System.nanoTime()-msg.at)/1_000_000L
                if(msg.reply && rtt in 0L..15000L) ui.value=s.copy(latency=rtt.toInt())
            }
            is RoomMessage.Prepared -> if(running && msg.round==s.round) {
                peerTime=msg.elapsedMs
                agree()
            }
            is RoomMessage.Clock -> if(running && !s.hosting && s.syncing && msg.round==s.round && scene)
                releaseAfter(msg.delayMs,msg.elapsedMs)
            RoomMessage.Ping -> Unit
        }
    }

    fun setPaused(value: Boolean) {
        val s=ui.value
        if (!running || !s.connected || s.reconnecting || finalSent || s.myPause==value) return
        ui.value=s.copy(myPause=value)
        link?.send(RoomMessage.Pause(s.round,value))
        pause(s.syncing || s.peerPause || value)
    }

    fun update(time: Float, local: Float, rival: Float, points: Int, final: Boolean) {
        if (!running || !ui.value.connected || ui.value.syncing || ui.value.reconnecting) return
        myTime=(time*1000).toInt().coerceIn(0,180000)
        if (finalSent) {
            if(other?.finished!=true && System.nanoTime()>peerDeadline) failed("结算超时，本局未计入战绩")
            return
        }
        if (!final && time-lastSent<.25f) return
        val current=PeerScore(areaUnits(local),areaUnits(rival),points,final)
        latest=current
        link?.send(RoomMessage.Score(ui.value.round,current))
        lastSent=time
        if(final) {
            finalSent=true
            peerDeadline=System.nanoTime()+12_000_000_000L
        }
    }

    fun settled() {
        running=false
        timeout?.cancel();clockJob?.cancel()
        ui.value=ui.value.copy(myPause=false,peerPause=false,syncing=false,reconnecting=false)
    }

    private fun failed(message: String) {
        val incomplete = running && (!finalSent || other?.finished != true)
        close()
        ui.value = RoomState(status=RoomStatus.ERROR,message=message)
        if (incomplete) lost()
    }

    fun close() {
        timeout?.cancel();clockJob?.cancel()
        activeAddress=null
        continuity=""
        scene=false
        val previous=link
        link=null
        running=false
        finalSent=false
        other=null
        ui.value=RoomState()
        if(previous!=null) main.launch(Dispatchers.IO) { previous.finishAndClose() }
    }
}
