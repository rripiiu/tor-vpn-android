package app.torvpn

import android.os.ParcelFileDescriptor
import org.amnezia.awg.hevtunnel.TProxyService
import java.io.File

class AndroidTunnel(private val cacheDir: File) : TunnelTransport<ParcelFileDescriptor> {
    private var forwarding = false
    override val active: Boolean get() = forwarding

    override fun start(port: Int, tunnel: ParcelFileDescriptor) {
        val config = File(cacheDir, "tunnel.yaml").apply {
            writeText("""
                tunnel:
                  mtu: 1500
                  ipv4: 10.111.222.1
                  ipv6: 'fd11:22::1'
                socks5:
                  address: 127.0.0.1
                  port: $port
                  udp: 'udp'
                mapdns:
                  address: 10.111.222.2
                  port: 53
                  network: 240.0.0.0
                  netmask: 240.0.0.0
                  cache-size: 10000
                misc:
                  log-level: error
                  log-file: /dev/null
            """.trimIndent())
        }
        try {
            TProxyService.TProxyStartService(config.absolutePath, tunnel.fd)
            forwarding = true
        } catch (error: LinkageError) {
            throw IllegalStateException("Native tunnel failed to load", error)
        }
    }

    override fun hasPacketExchange(): Boolean {
        if (!forwarding) return false
        val stats = TProxyService.TProxyGetStats() ?: return false
        return stats.size >= 4 && stats[0] > 0 && stats[2] > 0
    }

    override fun stop() {
        if (forwarding) {
            TProxyService.TProxyStopService()
            forwarding = false
        }
    }

}
