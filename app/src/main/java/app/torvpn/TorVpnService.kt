package app.torvpn

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.*
import android.os.*
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.torproject.jni.TorService
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

class TorVpnService : VpnService() {
    companion object {
        const val CONNECT = "app.torvpn.CONNECT"
        const val STOP = "app.torvpn.STOP"
        const val APPLY = "app.torvpn.APPLY"
        private val mutable = MutableStateFlow(Session())
        val state = mutable.asStateFlow()
        val diagnostics = AttemptTrace.latest
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var tunnel: ParcelFileDescriptor? = null
    private val transport by lazy { AndroidTunnel(cacheDir) }
    private var foreground = false
    private var bound = false
    private var torPaused = false
    private var engineReportedFailure = false
    @Volatile private var controlFailure: String? = null
    private var settings = emptySet<String>()
    @Volatile private var network: Network? = null
    private val tor = MutableStateFlow<TorService?>(null)
    private val manager by lazy { getSystemService(ConnectivityManager::class.java) }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            tor.value = (binder as TorService.LocalBinder).service
        }
        override fun onServiceDisconnected(name: ComponentName) { tor.value = null }
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(value: Network, capabilities: NetworkCapabilities) {
            scope.launch {
                if (capabilities.isUnderlying()) network = value
                else if (network == value) network = null
            }
        }

        override fun onLost(value: Network) {
            scope.launch { if (network == value) network = null }
        }
    }
    private var observing = false
    private val engineErrors = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            engineReportedFailure = true
            AttemptTrace.record("Tor engine: library_reported_error")
        }
    }

    override fun onCreate() {
        super.onCreate()
        LocalBroadcastManager.getInstance(this).registerReceiver(engineErrors, IntentFilter(TorService.ACTION_ERROR))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        when (intent?.action) {
            STOP -> stopSession("Disconnected")
            CONNECT, APPLY -> {
                val apply = intent.action == APPLY
                if (apply && !foreground) {
                    stopSelf(id)
                    return START_NOT_STICKY
                }
                if (session?.isActive == true && !apply) return START_NOT_STICKY
                if (state.value.phase == Phase.Disconnecting) return START_NOT_STICKY
                if (!foreground) {
                    publish(Session(Phase.Starting, ConnectionStage.Consent.message))
                    try {
                        createChannel()
                        startForeground(19, notification(state.value))
                        foreground = true
                    } catch (_: RuntimeException) {
                        AttemptTrace.record("Foreground service: start_failed")
                        publish(Session(Phase.Failed, "Android could not start the VPN service. Check VPN permission and retry."))
                        stopSelf(id)
                        return START_NOT_STICKY
                    }
                }
                val previous = session
                previous?.cancel()
                session = scope.launch {
                    withContext(NonCancellable) { previous?.join() }
                    if (apply) {
                        AttemptTrace.begin()
                        AttemptTrace.record("Selected-app configuration changed")
                    }
                    runSession(apply)
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runSession(reconfigure: Boolean) {
        try {
            val prefs = vpnPrefs.data.first()
            val packages = prefs[selectedKey].orEmpty() - packageName
            if (packages.isEmpty()) {
                stopResources()
                publish(Session(Phase.Disconnected, "Select at least one app in Apps."))
                finishService()
                return
            }
            val initialPhase = if (reconfigure) Phase.Reconnecting else Phase.Starting
            if (!observing) {
                network = defaultUnderlying()
                manager.registerDefaultNetworkCallback(callback)
                observing = true
            }
            AttemptTrace.record("Default network before capture: ${defaultNetworkType()}")
            if (tunnel == null || packages != settings) {
                stage(ConnectionStage.Capture, initialPhase) {
                    withContext(Dispatchers.IO) {
                        transport.stop()
                        val builder = Builder().setSession("Tor VPN").setMtu(1500)
                            .addAddress("10.111.222.1", 32).addRoute("0.0.0.0", 0)
                            .addDnsServer("10.111.222.2")
                            .addAddress("fd11:22::1", 128).addRoute("::", 0)
                        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
                        var count = 0
                        for (pkg in packages) {
                            try {
                                builder.addAllowedApplication(pkg)
                                count++
                            } catch (_: PackageManager.NameNotFoundException) { }
                        }
                        check(count > 0) { "NO_APPS" }
                        val next = builder.establish() ?: error("CONSENT")
                        val old = tunnel
                        tunnel = next
                        settings = packages
                        old?.close()
                        Unit
                    }
                }
            }
            AttemptTrace.record("Default network after capture: ${defaultNetworkType()}")
            var failures = 0
            while (currentCoroutineContext().isActive) {
                val phase = if (reconfigure || failures > 0) Phase.Reconnecting else Phase.Connecting
                AttemptTrace.resetBootstrap()
                var current: Network? = null
                val failure = try {
                    val selectedNetwork = stage(ConnectionStage.Network, phase) {
                        val candidate = poll(ConnectionStage.Network) { network }
                        if (!setUnderlyingNetworks(arrayOf(candidate))) {
                            throw StageFailure(ConnectionStage.Network, "underlying_network_rejected")
                        }
                        AttemptTrace.record("Callback-selected underlying network: ${networkType(candidate)}")
                        candidate
                    }
                    current = selectedNetwork
                    val port = awaitTor(selectedNetwork, phase)
                    stage(ConnectionStage.Tunnel, phase) {
                        withContext(Dispatchers.IO) {
                            if (!transport.active) transport.start(port, checkNotNull(tunnel))
                        }
                        AttemptTrace.record("HEV start call returned")
                    }
                    stage(ConnectionStage.Traffic, phase) {
                        poll(ConnectionStage.Traffic, selectedNetwork) {
                            true.takeIf { withContext(Dispatchers.IO) { transport.hasPacketExchange() } }
                        }
                    }
                    AttemptTrace.record("HEV and TUN: bidirectional packet activity observed")
                    ensureNetwork(selectedNetwork, ConnectionStage.Network)
                    if (!withContext(Dispatchers.IO) { circuitReady() && socksReady(port) }) {
                        throw StageFailure(ConnectionStage.Bootstrap, "circuit_or_proxy_lost")
                    }
                    publish(Session(Phase.Connected, since = SystemClock.elapsedRealtime()))
                    failures = 0
                    while (true) {
                        delay(2000)
                        ensureNetwork(selectedNetwork, ConnectionStage.Network)
                        val ready = withContext(Dispatchers.IO) { circuitReady() && socksReady(port) }
                        if (!ready) break
                    }
                    StageFailure(ConnectionStage.Bootstrap, "circuit_or_proxy_lost")
                } catch (e: StageFailure) {
                    e
                } catch (e: CancellationException) {
                    throw e
                }
                withContext(Dispatchers.IO) { transport.stop() }
                if (current != null && current != network) {
                    torPaused = withContext(Dispatchers.IO) {
                        control("SETCONF DisableNetwork=1") != null
                    }
                }
                if (failure.stage == ConnectionStage.Engine || failure.stage == ConnectionStage.Control) stopEngine()
                AttemptTrace.record("Failure: ${failure.stage.label} / ${failure.category}")
                val message = failure.messageForUser()
                if (failure.stage == ConnectionStage.Traffic ||
                    vpnPrefs.data.first()[retryKey] == false || failures >= RetryPolicy.attempts) {
                    val recovery = if (failure.stage == ConnectionStage.Traffic) {
                        " Retry, then open one of your selected apps. Traffic stays blocked until the tunnel is verified or stopped."
                    } else " Selected traffic stays blocked. Tap Retry, or stop the VPN from its notification."
                    publish(Session(Phase.Failed, message + recovery, AttemptTrace.bootstrap))
                    return
                }
                val wait = RetryPolicy.delayMillis(failures++)
                stage(ConnectionStage.Retry, Phase.Reconnecting, "$message Retrying shortly…") { delay(wait) }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            // If replacement fails, the previous allowlist could differ from the requested one.
            stopResources()
            AttemptTrace.record("Failure: VPN setup / " + when (ex.message) {
                "NO_APPS" -> "no_installed_selection"
                "CONSENT" -> "consent_not_available"
                else -> "setup_failed"
            })
            val message = when (ex.message) {
                "NO_APPS" -> "No selected apps are installed. Update your selection in Apps."
                "CONSENT" -> "Android VPN permission is required."
                else -> "The VPN could not start. Check Android VPN settings and retry."
            }
            publish(Session(Phase.Failed, message))
            finishService()
        }
    }

    private fun NetworkCapabilities.isUnderlying(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)

    private fun defaultUnderlying(): Network? = manager.activeNetwork?.takeIf {
        manager.getNetworkCapabilities(it)?.isUnderlying() == true
    }

    private fun defaultNetworkType(): String = networkType(manager.activeNetwork)

    private fun networkType(network: Network?): String {
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
            ?: return "none"
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            else -> "other"
        }
    }

    private fun ensureNetwork(expected: Network, stage: ConnectionStage) {
        if (network != expected) throw StageFailure(stage, "network_changed")
    }

    private suspend fun <T : Any> poll(
        stage: ConnectionStage,
        expected: Network? = null,
        sample: suspend () -> T?
    ): T {
        while (true) {
            if (expected != null) ensureNetwork(expected, stage)
            val value = sample()
            if (value != null) return value
            delay(400)
        }
    }

    private suspend fun <T : Any> stage(
        stage: ConnectionStage,
        phase: Phase,
        message: String = stage.message,
        operation: suspend () -> T
    ): T {
        AttemptTrace.enter(stage)
        publish(Session(phase, message, AttemptTrace.bootstrap))
        try {
            val result = if (stage.timeoutMillis == 0L) operation()
                else withTimeoutOrNull(stage.timeoutMillis) { operation() }
                    ?: throw StageFailure(stage, "timeout")
            AttemptTrace.end("complete")
            return result
        } catch (e: CancellationException) {
            AttemptTrace.end("cancelled")
            throw e
        } catch (e: StageFailure) {
            AttemptTrace.end(e.category)
            if (stage == ConnectionStage.Control || stage == ConnectionStage.Bootstrap) {
                controlFailure?.let { AttemptTrace.record("Last control error: $it") }
            }
            throw e
        } catch (e: Exception) {
            AttemptTrace.end("operation_failed")
            if (stage == ConnectionStage.Capture) throw e
            throw StageFailure(stage, "operation_failed")
        }
    }

    private fun StageFailure.messageForUser(): String {
        if (category == "network_changed") return "The underlying network changed."
        if (category == "circuit_or_proxy_lost") return "Tor lost its circuit or local proxy."
        return when (stage) {
            ConnectionStage.Network -> "No usable underlying network was available."
            ConnectionStage.Engine -> "The Tor engine did not start."
            ConnectionStage.Control -> "Tor’s private control interface did not respond."
            ConnectionStage.Bootstrap -> "Tor could not establish a circuit in time."
            ConnectionStage.Socks -> "Tor’s local proxy did not respond."
            ConnectionStage.Tunnel -> "The native tunnel could not start."
            ConnectionStage.Traffic -> "No two-way traffic was observed through the tunnel."
            else -> "The connection attempt failed."
        }
    }

    private suspend fun awaitTor(expected: Network, phase: Phase): Int {
        stage(ConnectionStage.Engine, phase) {
            if (!bound) {
                engineReportedFailure = false
                controlFailure = null
                try {
                    withContext(Dispatchers.IO) {
                        val config = TorService.getTorrc(this@TorVpnService)
                        config.parentFile?.mkdirs()
                        config.writeText("SocksPort auto\nHTTPTunnelPort 0\nSafeLogging 1\nLog err syslog\n")
                    }
                    bound = bindService(Intent(this, TorService::class.java), connection, BIND_AUTO_CREATE)
                } catch (e: LinkageError) {
                    throw StageFailure(ConnectionStage.Engine, "native_load_failed")
                }
                if (!bound) throw StageFailure(ConnectionStage.Engine, "bind_rejected")
            }
            poll(ConnectionStage.Engine, expected) {
                if (engineReportedFailure) throw StageFailure(ConnectionStage.Engine, "native_start_failed")
                tor.value
            }
        }

        stage(ConnectionStage.Control, phase) {
            // The pinned client exposes its control object before authenticating it
            // and has no per-query deadline. Use a separate bounded private socket.
            poll(ConnectionStage.Control, expected) {
                if (engineReportedFailure) throw StageFailure(ConnectionStage.Control, "native_start_failed")
                withContext(Dispatchers.IO) { control("GETINFO status/bootstrap-phase") }
            }
            AttemptTrace.record("Private control: available")
            if (torPaused) {
                val resumed = withContext(Dispatchers.IO) { control("SETCONF DisableNetwork=0") != null }
                if (!resumed) throw StageFailure(ConnectionStage.Control, "network_resume_rejected")
                torPaused = false
            }
        }

        stage(ConnectionStage.Bootstrap, phase) {
            poll(ConnectionStage.Bootstrap, expected) {
                if (engineReportedFailure) throw StageFailure(ConnectionStage.Bootstrap, "native_engine_failed")
                val reply = withContext(Dispatchers.IO) {
                    control("GETINFO status/bootstrap-phase status/circuit-established")
                }
                if (reply != null) {
                    val progress = TorControlReply.bootstrap(reply)
                    if (progress != null && progress != AttemptTrace.bootstrap) {
                        AttemptTrace.bootstrap(progress)
                        publish(Session(phase, ConnectionStage.Bootstrap.message, progress))
                    }
                    true.takeIf { TorControlReply.value(reply, "status/circuit-established") == "1" }
                } else null
            }
            AttemptTrace.record("Tor circuit: established")
        }

        return stage(ConnectionStage.Socks, phase) {
            val port = poll(ConnectionStage.Socks, expected) {
                withContext(Dispatchers.IO) {
                    val candidate = control("GETINFO net/listeners/socks")?.let(TorControlReply::socksPort)
                    candidate?.takeIf { socksReady(it) }
                }
            }
            AttemptTrace.record("Loopback SOCKS: available")
            port
        }
    }

    private fun circuitReady(): Boolean = control("GETINFO status/circuit-established")
        ?.let { TorControlReply.value(it, "status/circuit-established") == "1" } == true

    private fun socksReady(port: Int): Boolean = try {
        Socket(java.net.Proxy.NO_PROXY).use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 600)
            socket.soTimeout = 600
            socket.getOutputStream().write(byteArrayOf(5, 1, 0))
            val input = socket.getInputStream()
            input.read() == 5 && input.read() == 0
        }
    } catch (_: IOException) { false }

    private fun control(command: String): List<String>? = try {
        val socketFile = File(TorService.getTorrc(this).parentFile, "data/ControlSocket")
        LocalSocket().use { socket ->
            // LocalSocket creates its file descriptor as part of connect().
            socket.connect(LocalSocketAddress(socketFile.path, LocalSocketAddress.Namespace.FILESYSTEM))
            socket.soTimeout = 650
            val output = socket.outputStream
            val input = socket.inputStream.bufferedReader(Charsets.US_ASCII)
            output.write("AUTHENTICATE\r\n".toByteArray(Charsets.US_ASCII))
            TorControlReply.read(input::readLine)
            output.write("$command\r\n".toByteArray(Charsets.US_ASCII))
            TorControlReply.read(input::readLine).also { controlFailure = null }
        }
    } catch (error: IOException) {
        controlFailure = when {
            error is java.net.SocketTimeoutException -> "control_read_timeout"
            error.message in setOf("control_closed", "control_rejected", "control_format") -> error.message
            else -> "control_socket_unavailable"
        }
        null
    }

    private suspend fun stopResources() {
        AttemptTrace.enter(ConnectionStage.Teardown)
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { runCatching { transport.stop() } }
            stopEngine()
            withContext(Dispatchers.IO) {
                runCatching { tunnel?.close() }
                tunnel = null
            }
            settings = emptySet()
            if (observing) {
                manager.unregisterNetworkCallback(callback)
                observing = false
            }
            network = null
        }
        AttemptTrace.end("VPN interface released")
    }

    private suspend fun stopEngine() {
        if (bound) {
            val halted = withContext(Dispatchers.IO) { control("SIGNAL HALT") != null }
            AttemptTrace.record(if (halted) "Tor halt: accepted" else "Tor halt: control unavailable")
            unbindService(connection)
            bound = false
        }
        tor.value = null
        torPaused = false
    }

    private fun stopSession(reason: String) {
        if (state.value.phase == Phase.Disconnecting) return
        AttemptTrace.record(if (reason == "Disconnected") "Stop requested" else "VPN consent revoked by Android")
        val previous = session
        previous?.cancel()
        publish(Session(Phase.Disconnecting, ConnectionStage.Teardown.message))
        session = scope.launch {
            previous?.join()
            stopResources()
            publish(Session(Phase.Disconnected, if (reason == "Disconnected") "" else reason))
            finishService()
        }
    }

    override fun onRevoke() {
        scope.launch { stopSession("Android revoked VPN permission.") }
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(engineErrors)
        super.onDestroy()
        val previous = session
        previous?.cancel()
        if (tunnel != null || bound || observing) {
            scope.launch {
                previous?.join()
                stopResources()
                publish(Session(Phase.Disconnected, "Android stopped the VPN service."))
                scope.cancel()
            }
        } else scope.cancel()
    }

    private fun finishService() {
        foreground = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publish(value: Session) {
        val old = mutable.value
        mutable.value = value
        if (foreground && old.phase != value.phase) {
            getSystemService(NotificationManager::class.java).notify(19, notification(value))
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("vpn", "VPN status", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun notification(value: Session): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, TorVpnService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "vpn")
                      else Notification.Builder(this)
        return builder.setSmallIcon(R.drawable.orbit_mono).setContentTitle("Tor VPN")
            .setContentText(value.phase.title).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }
}
