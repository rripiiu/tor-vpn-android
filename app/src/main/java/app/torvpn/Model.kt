package app.torvpn

import kotlin.random.Random

enum class Phase(val title: String) {
    Disconnected("Disconnected"), Starting("Starting"), Connecting("Connecting to Tor"),
    Connected("Connected to Tor"), Reconnecting("Reconnecting"), Disconnecting("Disconnecting"),
    Failed("Connection failed")
}

data class Session(
    val phase: Phase = Phase.Disconnected,
    val detail: String = "",
    val bootstrap: Int? = null,
    val since: Long = 0L
)

object RetryPolicy {
    const val attempts = 4
    fun delayMillis(failureIndex: Int): Long =
        (1000L shl failureIndex.coerceIn(0, 4)) + Random.nextLong(0, 750)
}

interface TunnelTransport<Handle> {
    val active: Boolean
    fun hasPacketExchange(): Boolean
    fun start(port: Int, tunnel: Handle)
    fun stop()
}
