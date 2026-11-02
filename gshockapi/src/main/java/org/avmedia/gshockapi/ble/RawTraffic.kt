package org.avmedia.gshockapi.ble

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID

/**
 * OpenGBD: a tap on every frame written to or received from the watch.
 *
 * The upstream API only exposes decoded values. The GBD-200 has settings the decoder does not
 * know about, so the app reads and writes those packets itself and uses this flow to see the replies.
 */
object RawTraffic {
    enum class Direction { TX, RX }

    class Frame(
        val direction: Direction,
        val characteristic: UUID,
        val bytes: ByteArray,
        val timeMillis: Long = System.currentTimeMillis(),
    ) {
        val hex: String get() = bytes.joinToString(" ") { "%02X".format(it) }
    }

    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 256)
    val frames: SharedFlow<Frame> = _frames.asSharedFlow()

    fun emit(direction: Direction, characteristic: UUID, bytes: ByteArray) {
        _frames.tryEmit(Frame(direction, characteristic, bytes.copyOf()))
    }
}
