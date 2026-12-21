package app.torvpn

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.VpnService
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map

private val bg = Color(0xff101011)
private val card = Color(0xff1c1b1d)
private val elevated = Color(0xff252426)
private val border = Color(0xff373437)
private val ink = Color(0xfff4f0ec)
private val muted = Color(0xffb6b1af)
private val coral = Color(0xffea795f)
private val shape = RoundedCornerShape(22.dp)

class MainActivity : ComponentActivity() {
    private var notice by mutableStateOf("")
    private var consentPending by mutableStateOf(false)
    private var appGeneration by mutableIntStateOf(0)
    private val iconCache = object : android.util.LruCache<String, ListedApp>(128) {}
    private val packagesChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { appGeneration++ }
    }
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        consentPending = false
        if (it.resultCode == RESULT_OK && VpnService.prepare(this) == null) {
            AttemptTrace.end("granted")
            begin()
        } else {
            AttemptTrace.end("denied")
            notice = "VPN permission was declined."
        }
    }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(0xff101011.toInt()),
            androidx.activity.SystemBarStyle.dark(0xff101011.toInt()))
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packagesChanged, filter, RECEIVER_EXPORTED)
        else registerReceiver(packagesChanged, filter)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                MaterialTheme(colorScheme = darkColorScheme(
                    primary = coral, onPrimary = bg, background = bg, onBackground = ink,
                    surface = card, onSurface = ink, onSurfaceVariant = muted, outline = muted
                )) { App() }
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(packagesChanged)
        super.onDestroy()
    }

    private fun command(action: String, foreground: Boolean = false) {
        val intent = Intent(this, TorVpnService::class.java).setAction(action)
        try {
            if (foreground && Build.VERSION.SDK_INT >= 26) startForegroundService(intent)
            else startService(intent)
        } catch (_: IllegalStateException) {
            AttemptTrace.record("Android VPN service command: unavailable")
            notice = "Android could not start the VPN. Open the app and try again."
        }
    }

    private fun begin() {
        command(TorVpnService.CONNECT, foreground = true)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("notification_prompt", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notification_prompt", true).apply()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun connect(count: Int) {
        if (count <= 0 || consentPending) return
        notice = ""
        AttemptTrace.begin()
        AttemptTrace.enter(ConnectionStage.Consent)
        val request = VpnService.prepare(this)
        if (request == null) {
            AttemptTrace.end("already granted")
            begin()
        } else {
            consentPending = true
            consent.launch(request)
        }
    }

    @Composable
    private fun App() {
        val session by TorVpnService.state.collectAsState()
        val scope = rememberCoroutineScope()
        val preferences by remember { vpnPrefs.data.map { it } }.collectAsState(initial = null)
        val saved = preferences?.get(selectedKey).orEmpty()
        var draft by remember(saved) { mutableStateOf(saved) }
        var tab by rememberSaveable { mutableIntStateOf(1) }
        var subpage by rememberSaveable { mutableStateOf("") }
        var search by rememberSaveable { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var appError by remember { mutableStateOf("") }
        val apps by produceState<List<ListedApp>?>(null, appGeneration) {
            try {
                value = withContext(Dispatchers.IO) { enumerate() }
                appError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                appError = "Android could not read installed apps."
                value = emptyList()
            }
        }
        val eligible = remember(apps) { apps?.mapTo(hashSetOf()) { it.id }.orEmpty() }
        val selectedCount = saved.count { it in eligible }
        BackHandler(subpage.isNotEmpty() || tab != 1) {
            if (subpage.isNotEmpty()) subpage = "" else tab = 1
        }
        Surface(color = bg, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (tab == 1) OrbitWordmark()
                else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Tor VPN", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Orbit(Modifier.size(18.dp), coral)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val margin = if (maxWidth < 360.dp) 16.dp else 20.dp
                    Crossfade(tab, animationSpec = tween(175), modifier = Modifier.fillMaxSize()) { page ->
                        Column(Modifier.fillMaxSize().padding(horizontal = margin)) {
                            if (page != 1) {
                                val title = if (page == 0) "Select apps" else subpage.ifEmpty { "Settings" }
                                Text(title, Modifier.padding(top = 12.dp).semantics { heading() },
                                    fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                Box(Modifier.width(32.dp).height(4.dp).background(coral, RoundedCornerShape(2.dp)))
                                Spacer(Modifier.height(20.dp))
                            }
                            when (page) {
                                0 -> AppsPage(apps, search, { search = it }, draft, appError,
                                    saving, preferences != null && apps != null, { id ->
                                        draft = if (id in draft) draft - id else draft + id
                                    }, {
                                        saving = true
                                        scope.launch {
                                            try {
                                                val next = draft.intersect(eligible)
                                                vpnPrefs.edit { it[selectedKey] = next }
                                                if (TorVpnService.state.value.phase in listOf(
                                                    Phase.Starting, Phase.Connecting, Phase.Reconnecting,
                                                    Phase.Connected, Phase.Failed
                                                )) command(TorVpnService.APPLY)
                                                notice = ""
                                                tab = 1
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                appError = "Your selection could not be saved. Try again."
                                            } finally { saving = false }
                                        }
                                    })
                                1 -> ConnectionPage(session, selectedCount, notice,
                                    apps != null && preferences != null && !consentPending) {
                                    when (session.phase) {
                                        Phase.Starting, Phase.Connecting, Phase.Reconnecting, Phase.Connected ->
                                            command(TorVpnService.STOP)
                                        Phase.Disconnecting -> Unit
                                        else -> connect(selectedCount)
                                    }
                                }
                                else -> SettingsPage(subpage, { subpage = it }, preferences?.get(retryKey) != false,
                                    preferences != null) { enabled ->
                                    scope.launch {
                                        try { vpnPrefs.edit { it[retryKey] = enabled } }
                                        catch (e: CancellationException) { throw e }
                                        catch (_: Exception) { appError = "The preference could not be saved." }
                                    }
                                }
                            }
                            if (page == 2 && appError.isNotEmpty()) Text(appError, color = coral)
                        }
                    }
                }
                BottomTabs(tab) { next -> tab = next; subpage = "" }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enumerate(): List<ListedApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .distinctBy { it.activityInfo.packageName }
            .mapNotNull { item ->
                val id = item.activityInfo.packageName
                if (id == packageName || packageManager.checkPermission(
                        Manifest.permission.INTERNET, id) != PackageManager.PERMISSION_GRANTED) return@mapNotNull null
                val revision = runCatching { packageManager.getPackageInfo(id, 0).lastUpdateTime }.getOrNull()
                    ?: return@mapNotNull null
                val key = "$id/$revision"
                iconCache.get(key) ?: run {
                    val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    val drawable = runCatching { item.loadIcon(packageManager) }
                        .getOrElse { packageManager.defaultActivityIcon }
                    drawable.mutate().apply {
                        setBounds(0, 0, 96, 96)
                        draw(android.graphics.Canvas(bitmap))
                    }
                    val name = runCatching { item.loadLabel(packageManager).toString() }.getOrDefault(id)
                    ListedApp(id, name, bitmap.asImageBitmap())
                        .also { iconCache.put(key, it) }
                }
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }
}

private data class ListedApp(val id: String, val label: String, val icon: ImageBitmap)

@Composable
private fun BottomTabs(selected: Int, pick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp).selectableGroup()) {
        val cell = maxWidth / 3
        val x by animateDpAsState(cell * selected + (cell - 76.dp) / 2, tween(240), label = "Tab selection")
        Box(Modifier.offset(x = x, y = 6.dp).size(76.dp, 48.dp).background(elevated, RoundedCornerShape(24.dp)))
        Row(Modifier.fillMaxSize()) {
            listOf("Apps", "Connection", "Settings").forEachIndexed { index, label ->
                val tint = if (selected == index) coral else ink
                Column(Modifier.weight(1f).fillMaxHeight().selectable(
                    selected == index, role = Role.Tab, onClick = { pick(index) }
                ).padding(top = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (index) {
                        1 -> Orbit(Modifier.size(21.dp), tint)
                        else -> Icon(painterResource(if (index == 0) R.drawable.apps else R.drawable.settings),
                            null, Modifier.size(21.dp), tint = tint)
                    }
                    Text(label, fontSize = 11.sp, color = tint)
                }
            }
        }
    }
}

@Composable
private fun ActionButton(label: String, enabled: Boolean, busy: Boolean = false,
                         outlined: Boolean = false, action: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(130), label = "Press")
    val buttonShape = RoundedCornerShape(22.dp)
    Box(Modifier.width(152.dp).heightIn(min = 48.dp).clip(buttonShape)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled,
            role = Role.Button, onClick = action)
        .semantics { if (busy) stateDescription = "In progress" },
        contentAlignment = Alignment.Center) {
        val foreground = if (outlined || !enabled) ink else bg
        val background = if (outlined) card else if (enabled) ink else elevated
        Row(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.heightIn(min = 40.dp)
            .fillMaxWidth().background(background, buttonShape)
            .border(1.dp, if (outlined) ink else background, buttonShape)
            .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(busy, enter = fadeIn(tween(180)), exit = fadeOut(tween(180))) {
                Box(Modifier.padding(end = 8.dp).clearAndSetSemantics {}) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = foreground, strokeWidth = 2.dp)
                }
            }
            Text(label, color = foreground, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Orbit(modifier: Modifier, tint: Color) {
    Canvas(modifier) {
        val inset = size.minDimension * .16f
        val extent = size.minDimension - inset * 2
        for (start in listOf(133f, 312f)) {
            drawArc(tint, start, 140f, false, Offset(inset, inset), Size(extent, extent),
                style = Stroke(size.minDimension * .105f, cap = StrokeCap.Round))
        }
        drawCircle(tint, size.minDimension * .09f)
    }
}

@Composable
private fun AppsPage(apps: List<ListedApp>?, query: String, queryChange: (String) -> Unit,
                     draft: Set<String>, error: String, saving: Boolean, ready: Boolean,
                     toggle: (String) -> Unit, apply: () -> Unit) {
    OutlinedTextField(query, queryChange, Modifier.fillMaxWidth().heightIn(min = 48.dp),
        label = { Text("Search apps") }, singleLine = true, shape = shape)
    Spacer(Modifier.height(12.dp))
    val filtered = remember(apps, query) { apps?.filter { it.label.contains(query.trim(), true) || it.id.contains(query.trim(), true) } }
    var skeleton by remember { mutableStateOf(false) }
    LaunchedEffect(apps == null) {
        if (apps == null) { delay(180); skeleton = true } else skeleton = false
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Crossfade(filtered != null, modifier = Modifier.weight(1f).fillMaxWidth(), animationSpec = tween(175)) { loaded ->
            when {
                !loaded && skeleton -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(5) { Box(Modifier.fillMaxWidth().height(56.dp).background(card, shape)) }
                }
                loaded && filtered.isNullOrEmpty() -> Text(
                    if (query.isBlank()) "No eligible apps found." else "No matching apps.", color = muted)
                loaded -> LazyColumn(Modifier.fillMaxWidth().clip(shape).background(card)) {
                    items(filtered.orEmpty(), key = { it.id }) { item ->
                        val checked = item.id in draft
                        val source = remember { MutableInteractionSource() }
                        val pressed by source.collectIsPressedAsState()
                        val squash by animateFloatAsState(if (pressed) .96f else 1f, tween(130), label = "Checkbox press")
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked,
                            interactionSource = source, indication = LocalIndication.current, role = Role.Checkbox,
                            onValueChange = { toggle(item.id) }).padding(horizontal = 13.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Image(item.icon, null, Modifier.size(32.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(item.label, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Checkbox(checked, null, Modifier.graphicsLayer { scaleX = squash; scaleY = squash },
                                colors = CheckboxDefaults.colors(checkedColor = coral, checkmarkColor = bg))
                        }
                        HorizontalDivider(color = border)
                    }
                }
            }
        }
        if (error.isNotEmpty()) Text(error, color = coral)
        Spacer(Modifier.height(12.dp))
        ActionButton(if (saving) "Saving" else "Apply", ready && !saving, busy = saving, action = apply)
    }
}

@Composable
private fun SettingsPage(page: String, open: (String) -> Unit, retry: Boolean, ready: Boolean, change: (Boolean) -> Unit) {
    val diagnostics by TorVpnService.diagnostics.collectAsState()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (page) {
            "" -> {
                Row(Modifier.fillMaxWidth().clip(shape).background(card)
                    .toggleable(retry, enabled = ready, role = Role.Switch, onValueChange = change)
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Automatic reconnection")
                        Text("Retry transient Tor and network failures.", color = muted, fontSize = 13.sp)
                    }
                    Switch(retry, null, enabled = ready)
                }
                listOf("Local diagnostics", "About", "Licenses").forEach { title ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(card)
                        .clickable(role = Role.Button) { open(title) }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f))
                        Icon(painterResource(R.drawable.chevron), null, Modifier.size(12.dp), tint = muted)
                    }
                }
            }
            "Local diagnostics" -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                var copied by remember { mutableStateOf(false) }
                Text("The latest attempt stays on this device until the app process ends.", color = muted)
                if (diagnostics.isEmpty()) {
                    Text("No connection attempt recorded yet.")
                } else {
                    ActionButton("Copy attempt", enabled = true) {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                            ClipData.newPlainText("Tor VPN connection attempt", diagnostics.joinToString("\n"))
                        )
                        copied = true
                    }
                    if (copied) Text("Copied", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = muted)
                    diagnostics.forEach { Text(it, fontSize = 13.sp) }
                }
            }
            "About" -> Text("Tor VPN 1.0.2\n\nRoutes selected Android apps through the public Tor network while the VPN is active. Some apps require UDP and may fail or fall back to TCP. When this VPN stops, Android can resume direct networking.")
            "Licenses" -> {
                val context = androidx.compose.ui.platform.LocalContext.current
                val license by produceState("", context) {
                    value = withContext(Dispatchers.IO) {
                        context.assets.open("NOTICE.txt").bufferedReader().use { it.readText() }
                    }
                }
                Text(license)
            }
        }
    }
}
