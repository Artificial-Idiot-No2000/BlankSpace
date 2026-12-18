package com.blankcanvas.spatial.core.paint

import java.io.OutputStream

/** Stream RGB332 animation. Each frame is self-contained so playback can seek or loop cleanly. */
internal class ProgressGif(private val out:OutputStream,private val width:Int,private val height:Int) {
    private val codes=IntArray(8192)
    private val keys=IntArray(8192)
    private val block=ByteArray(255)
    private var stored=0
    private var bits=0
    private var count=0
    private var next=258
    private var size=9

    private fun byte(b:Int)=out.write(b and 255)
    private fun word(n:Int) { byte(n);byte(n ushr 8) }
    private fun block() {
        if(stored==0) return
        byte(stored);out.write(block,0,stored);stored=0
    }
    private fun push(value:Int) {
        block[stored++]=value.toByte()
        if(stored==255) block()
    }
    private fun code(n:Int) {
        bits=bits or (n shl count)
        count+=size
        while(count>=8) { push(bits);bits=bits ushr 8;count-=8 }
        if(next==(1 shl size) && size<12) size++
    }
    private fun reset() {
        keys.fill(-1);next=258;size=9
    }
    private fun index(px:Int) = ((px ushr 16) and 224) or ((px ushr 11) and 28) or ((px ushr 6) and 3)

    init {
        require(width in 1..4096 && height in 1..4096)
        out.write("GIF89a".toByteArray())
        word(width);word(height);byte(247);word(0)
        for(i in 0..255) {
            byte((i ushr 5)*255/7);byte(((i ushr 2) and 7)*255/7);byte((i and 3)*85)
        }
        byte(33);byte(255);byte(11);out.write("NETSCAPE2.0".toByteArray())
        byte(3);byte(1);word(0);byte(0)
    }

    fun frame(pixels:IntArray,delayCs:Int) {
        require(pixels.size==width*height)
        byte(33);byte(249);byte(4);byte(4);word(delayCs.coerceIn(2,65535));word(0)
        byte(44);word(0);word(0);word(width);word(height);byte(0);byte(8)
        reset();code(256)
        var prev=index(pixels.first())
        for(i in 1 until pixels.size) {
            val n=index(pixels[i])
            val key=prev*256+n
            var at=(key*0x9e3779b9.toInt()) ushr 19
            while(keys[at]!=key && keys[at]!=-1) at=(at+1) and 8191
            if(keys[at]==key) { prev=codes[at];continue }
            code(prev)
            if(next<4096) { keys[at]=key;codes[at]=next++ }
            else { code(256);reset() }
            prev=n
        }
        code(prev);code(257)
        if(count>0) push(bits)
        count=0;bits=0;block();byte(0)
    }
    fun finish() { byte(59);out.flush() }
}
