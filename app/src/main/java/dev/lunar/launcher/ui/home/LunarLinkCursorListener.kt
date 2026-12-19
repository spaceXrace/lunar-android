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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException

private const val CURSOR_PORT = 27184

/**
 * Receives the LG-side pointer visibility state from Lunar Link (UDP port 27184).
 * The TV's native LG input stack owns the cursor show/hide logic; we only mirror it.
 */
@Composable
fun rememberLunarLinkPointerHidden(): State<Boolean> {
    val hidden = remember { MutableStateFlow(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            while (isActive && socket == null) {
                socket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        soTimeout = 500
                        bind(InetSocketAddress(CURSOR_PORT))
                    }
                } catch (_: Exception) {
                    delay(250)
                    null
                }
            }
            val sock = socket ?: return@withContext
            try {
                val buf = ByteArray(16)
                while (isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: SocketException) {
                        break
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
                sock.close()
            }
        }
    }
    return hidden.collectAsState()
}
