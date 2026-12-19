package dev.lunar.launcher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

private const val CURSOR_PORT = 27184

private fun openCursorSocket(): DatagramSocket? {
    val socket = try {
        DatagramSocket(null).apply {
            reuseAddress = true
            soTimeout = 500
        }
    } catch (_: Exception) {
        return null
    }
    return try {
        socket.bind(InetSocketAddress(CURSOR_PORT))
        socket
    } catch (_: Exception) {
        socket.close()
        null
    }
}

/**
 * Receives the LG-side pointer visibility state from Lunar Link (UDP port 27184).
 * The TV's native LG input stack owns the cursor show/hide logic; we only mirror it.
 */
@Composable
fun rememberLunarLinkPointerHidden(): State<Boolean> {
    val hidden = remember { MutableStateFlow(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            var sock: DatagramSocket? = null
            while (isActive && sock == null) {
                sock = openCursorSocket()
                if (sock == null) delay(250)
            }
            val socket = sock ?: return@withContext
            var backoffMs = 0L
            try {
                val buf = ByteArray(16)
                val packet = DatagramPacket(buf, buf.size)
                while (isActive) {
                    packet.length = buf.size
                    try {
                        socket.receive(packet)
                        backoffMs = 0L
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: IOException) {
                        if (!isActive) break
                        delay(backoffMs)
                        backoffMs = if (backoffMs == 0L) 25L else (backoffMs * 2).coerceAtMost(1000L)
                        continue
                    }
                    if (
                        packet.length >= 3 &&
                        buf[0] == 'L'.code.toByte() &&
                        buf[1] == 'C'.code.toByte()
                    ) {
                        hidden.value = buf[2].toInt() == 0
                    }
                }
            } finally {
                socket.close()
            }
        }
    }
    return hidden.collectAsState()
}
