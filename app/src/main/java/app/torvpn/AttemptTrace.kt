package app.torvpn

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal enum class ConnectionStage(val label: String, val message: String, val timeoutMillis: Long = 0) {
    Consent("VPN consent", "Checking Android VPN permission…"),
    Network("Underlying network", "Waiting for an internet connection…", 25_000),
    Capture("VPN capture", "Preparing selected-app routing…"),
    Engine("Tor engine", "Starting Tor engine…", 15_000),
    Control("Tor control", "Waiting for Tor control…", 20_000),
    Bootstrap("Tor bootstrap", "Connecting to the Tor network…", 90_000),
    Socks("Tor SOCKS", "Checking Tor’s local proxy…", 8_000),
    Tunnel("HEV startup", "Starting tunnel…", 8_000),
    Traffic("TUN traffic", "Tor is ready. Open a selected app now to verify traffic.", 30_000),
    Retry("Retry delay", "Waiting to retry…"),
    Teardown("Teardown", "Stopping the tunnel…")
}

internal class StageFailure(val stage: ConnectionStage, val category: String) : Exception(category)

internal object AttemptTrace {
    private val lines = MutableStateFlow<List<String>>(emptyList())
    val latest = lines.asStateFlow()
    private var started = 0L
    private var current: ConnectionStage? = null
    var bootstrap: Int? = null
        private set

    fun begin() {
        current = null
        bootstrap = null
        lines.value = emptyList()
        record("Tor VPN 1.0.2 connection attempt")
    }

    fun enter(stage: ConnectionStage) {
        current = stage
        started = SystemClock.elapsedRealtime()
        record("${stage.label}: started")
    }

    fun end(result: String) {
        val stage = current ?: return
        current = null
        record("${stage.label}: $result (${SystemClock.elapsedRealtime() - started} ms)")
    }

    fun bootstrap(value: Int?) {
        if (value != null && value != bootstrap) {
            bootstrap = value
            record("Tor bootstrap: $value%")
        }
    }

    fun resetBootstrap() {
        bootstrap = null
    }

    fun record(message: String) {
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val prior = lines.value
        lines.value = (prior + "${utc.format(Date())}  $message").let {
            if (it.size <= 120) it else it.take(5) + it.takeLast(115)
        }
    }
}
