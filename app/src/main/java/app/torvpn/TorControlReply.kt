package app.torvpn

import java.io.IOException

// GETINFO keys used here have single-line values. Tor terminates successful
// replies with a space after the status code and uses a hyphen to continue.
internal object TorControlReply {
    fun read(next: () -> String?): List<String> {
        val values = mutableListOf<String>()
        repeat(12) {
            val line = next() ?: throw IOException("control_closed")
            if (line.length < 4 || !line.startsWith("250")) throw IOException("control_rejected")
            val value = line.substring(4)
            when (line[3]) {
                '-' -> values.add(value)
                ' ' -> {
                    if (value != "OK") values.add(value)
                    return values
                }
                else -> throw IOException("control_format")
            }
        }
        throw IOException("control_format")
    }

    fun value(reply: List<String>, key: String): String? {
        val prefix = "$key="
        return reply.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
    }

    private val loopback = Regex(""""127\.0\.0\.1:(\d{1,5})"""")
    fun socksPort(reply: List<String>): Int? = value(reply, "net/listeners/socks")
        ?.let { loopback.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in 1..65535 }

    private val progress = Regex("(?:^| )PROGRESS=(\\d{1,3})(?: |$)")

    fun bootstrap(reply: List<String>): Int? = value(reply, "status/bootstrap-phase")
        ?.let { progress.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in 0..100 }
}
