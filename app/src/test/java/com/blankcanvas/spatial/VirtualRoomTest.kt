package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.MockRoomMeshSource
import com.blankcanvas.spatial.core.mesh.SpatialMeshEvent
import com.blankcanvas.spatial.core.paint.PaintableChunk
import com.blankcanvas.spatial.core.paint.RoomIdentity
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class VirtualRoomTest {
    private fun gallery(): String = File("src/main/assets/rooms/gallery_studio.json").readText()

    @Test fun aRoomLocksOnlyAfterItsOwnLastSurface() = runBlocking {
        val keys = mutableSetOf<String>()
        for (practice in listOf(true, false)) {
            val source = if (practice) MockRoomMeshSource(progressiveScanDelayMs = 0L)
                else MockRoomMeshSource(::gallery, progressiveScanDelayMs = 1L)
            val received = mutableListOf<SpatialMeshEvent>()
            assertFalse(source.isScanning.value)
            val complete = async(start = CoroutineStart.UNDISPATCHED) {
                source.events.onEach { received.add(it) }.first { it == SpatialMeshEvent.RoomReady }
            }
            try {
                assertFalse(complete.isCompleted)
                source.start()
                withTimeout(10000L) { complete.await() }
                assertFalse(source.isScanning.value)
                assertSame(SpatialMeshEvent.Cleared, received.first())
                assertSame(SpatialMeshEvent.RoomReady, received.last())
                val data = received.filterIsInstance<SpatialMeshEvent.ChunkAdded>().map { it.chunk }
                assertEquals(if (practice) 11 else 7, data.size)
                assertTrue(data.all { it.id.startsWith(if (practice) "mock_" else "gallery_") })
                assertEquals(data.size + 2, received.size)
                keys += RoomIdentity.key(data.map { PaintableChunk(it) })
            } finally {
                source.stop()
                complete.cancel()
            }
        }
        assertEquals(2, keys.size)
    }

    @Test fun aSupplementCannotClearACompletedVirtualRoom() = runBlocking {
        val source = MockRoomMeshSource(::gallery, progressiveScanDelayMs = 0L)
        val events = mutableListOf<SpatialMeshEvent>()
        val collector = launch(Dispatchers.Unconfined) { source.events.collect { events.add(it) } }
        try {
            source.start()
            source.lockSpace()
            assertEquals(1, events.count { it == SpatialMeshEvent.RoomReady })
            val locked = events.toList()
            source.resumeScan()
            assertEquals(locked, events)
        } finally {
            collector.cancelAndJoin()
            source.stop()
        }
    }
}
