package app.bitcall.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bitcall.data.CallEntry
import app.bitcall.data.CallLogRepo
import app.bitcall.data.Contact
import app.bitcall.data.ContactsRepo
import app.bitcall.data.NumberFinder
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import app.bitcall.telecom.CallManager
import app.bitcall.telecom.CallUi
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.bitcall.game.GameStore

class MainActivity : ComponentActivity() {
    /** Number handed to us by a tel: link or ACTION_DIAL. */
    private val incomingDial = MutableStateFlow<String?>(null)
    /** Text pasted, shared or selected in another app, to be searched for phone numbers. */
    val incomingText = MutableStateFlow<String?>(null)

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_NUMBER = "number"
    }

    /** Tab requested by a notification or shortcut ("RECENTS", "CONTACTS"…). */
    val requestedTab = MutableStateFlow<String?>(null)

    private val permissions = buildList {
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.WRITE_CONTACTS)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.WRITE_CALL_LOG)
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    /** Set when Android refuses the dialer role (sideloaded apps hit "restricted settings" on Android 13+). */
    val roleDenied = MutableStateFlow(false)

    private val askRole = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        roleDenied.value = !isDefaultDialer()
        if (permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) askPermissions.launch(permissions)
    }

    fun openAppInfo() = startActivity(
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)),
    )

    fun isDefaultDialer() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)

    fun requestDefaultDialer() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_DIALER) && !rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
            askRole.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
        } else askPermissions.launch(permissions)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(clear, clear) { paletteOf(Settings.now.palette).dark })
        // Only a genuinely new launch acts on its intent or asks for things. After a rotation, an
        // unfold or a restart from Recents the old intent is still attached and must not run again.
        val replay = savedInstanceState != null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (!replay) handle(intent)
        if (savedInstanceState == null) {
            if (!isDefaultDialer()) requestDefaultDialer()
            else if (permissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) askPermissions.launch(permissions)
        }
        setContent { BitTheme { Home(this, incomingDial) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        // This screen is open to every app, so a number handed to it is only ever typed in, never
        // dialled. Our own shortcuts dial through the private CallNumberActivity.
        intent.getStringExtra(EXTRA_NUMBER)?.let { incomingDial.value = it }
        when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> incomingText.value = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
            Intent.ACTION_SEND -> incomingText.value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        }
        intent.getStringExtra(EXTRA_TAB)?.let { requestedTab.value = it }
        intent.data?.let { if (it.scheme == "tel") incomingDial.value = it.schemeSpecificPart }
        setIntent(Intent())
    }
}

enum class Tab(val label: String, val icon: String) {
    KEYPAD("KEYPAD", "keypad"),
    RECENTS("RECENTS", "recents"),
    CONTACTS("PEOPLE", "people"),
    VOICEMAIL("VMAIL", "voicemail"),
}

/** Full-screen pages that open on top of the tabs. */
private const val SETTINGS = "settings"
private const val ROOM = "room"

@Composable
fun Home(activity: MainActivity, incomingDial: MutableStateFlow<String?>) {
    val p = LocalPalette.current
    val s = LocalBitSettings.current
    val context = LocalContext.current
    // Where you are survives rotation, unfolding and Android closing the app in the background.
    var tab by rememberSaveable { mutableStateOf(Tab.KEYPAD) }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf<Long?>(null) }
    var settingsSection by rememberSaveable { mutableStateOf<Section?>(null) }
    var digits by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var contacts by remember { mutableStateOf<List<Contact>>(emptyList()) }
    var calls by remember { mutableStateOf<List<CallEntry>>(emptyList()) }
    var isDefault by remember { mutableStateOf(activity.isDefaultDialer()) }

    /** The one way to move: clears whatever was open on top so nothing hides the destination. */
    fun go(to: Tab) { page = null; details = null; settingsSection = null; tab = to; if (s.drivingMode) Settings.update { it.copy(drivingMode = false) } }
    fun openSettings(section: Section? = null) { details = null; settingsSection = section; page = SETTINGS }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { refresh++; isDefault = activity.isDefaultDialer() } }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(refresh) { calls = CallLogRepo.recent(context) }
    val inCall by remember { CallManager.calls.map { it.isNotEmpty() }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    val gameReady by GameStore.ready.collectAsStateWithLifecycle()
    LaunchedEffect(refresh, inCall, gameReady) {
        contacts = ContactsRepo.all(context)
        // The game counts new calls once the phone is quiet; the call log gets its line a moment after hanging up.
        if (!s.gameOn || inCall || !gameReady) return@LaunchedEffect
        delay(800)
        GameStore.sync(context, CallLogRepo.since(context, GameStore.syncSince), contacts)
    }
    // Launcher shortcuts and the home-screen widget only change when your favourites do.
    val starred = remember(contacts) { contacts.filter { it.starred } }
    LaunchedEffect(starred, s.contactColors, s.palette) {
        if (contacts.isNotEmpty()) withContext(Dispatchers.IO) {
            runCatching { FavoriteShortcuts.update(context, starred) }
            runCatching { FavoritesWidget.refresh(context) }
        }
    }
    LaunchedEffect(Unit) {
        incomingDial.collect { n -> if (n != null) { go(Tab.KEYPAD); digits = n; incomingDial.value = null } }
    }
    // Only ever typed in, never dialled: you see the number before you press call.
    var foundNumbers by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    LaunchedEffect(Unit) {
        activity.incomingText.collect { text ->
            text ?: return@collect
            activity.incomingText.value = null
            val found = withContext(Dispatchers.Default) { NumberFinder.find(text) }
            go(Tab.KEYPAD)
            when (found.size) {
                0 -> toast(context, if (text.isBlank()) "Nothing copied yet. Copy a number first." else "No phone number in that text.")
                1 -> digits = found[0]
                else -> foundNumbers = ArrayList(found)
            }
        }
    }
    if (foundNumbers.isNotEmpty()) NumberPicker(foundNumbers, contacts, onDismiss = { foundNumbers = arrayListOf() }) { digits = it; foundNumbers = arrayListOf() }
    LaunchedEffect(Unit) {
        activity.requestedTab.collect { t ->
            Tab.entries.firstOrNull { it.name == t }?.let { go(it) }
            if (t != null) activity.requestedTab.value = null
        }
    }
    // Back from any other tab returns to the keypad; pages and lists handle their own Back first.
    BackHandler(tab != Tab.KEYPAD) { tab = Tab.KEYPAD }

    // Fold inner screen / tablets: keypad stays on the left, the chosen list on the right.
    val wide = LocalConfiguration.current.let { it.screenWidthDp >= 600 && it.screenHeightDp >= 480 }
    val shownTab = if (wide && tab == Tab.KEYPAD) Tab.RECENTS else tab
    val onTop = page != null || details != null

    // Missed calls since Recents was last on screen.
    val seenPrefs = remember { context.getSharedPreferences("seen", android.content.Context.MODE_PRIVATE) }
    var recentsSeen by remember { mutableLongStateOf(seenPrefs.getLong("recents", System.currentTimeMillis())) }
    val newMissed = remember(calls, recentsSeen) { calls.count { it.missed && it.date > recentsSeen } }
    LaunchedEffect(tab, onTop, calls) {
        if (tab == Tab.RECENTS && !onTop) {
            GameStore.event("recents_opened")
            withContext(Dispatchers.IO) { app.bitcall.telecom.MissedCalls.cancel(context) }
            recentsSeen = System.currentTimeMillis()
            seenPrefs.edit().putLong("recents", recentsSeen).apply()
        }
    }

    // White status-bar icons over the painted sky; dark ones on light themes everywhere else.
    val overSky = !onTop && !s.drivingMode && (tab == Tab.KEYPAD || wide)
    LaunchedEffect(overSky, p.dark, page) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !p.dark && !overSky
        bars.isAppearanceLightNavigationBars = !p.dark
    }

    val denied by activity.roleDenied.collectAsStateWithLifecycle()
    // At most one card at a time, most important first.
    val banner: (@Composable () -> Unit)? = when {
        !isDefault && denied -> { { RoleDeniedCard(activity) } }
        !isDefault -> { {
            Card(Modifier.fillMaxWidth().clickable { activity.requestDefaultDialer() }) {
                IconText("▶ TAP TO MAKE BITCALL YOUR PHONE APP", px(10, p.accent))
                Text("Needed to place, answer, screen and record calls.", style = px(8, p.dim), modifier = Modifier.padding(top = 6.dp))
            }
        } }
        s.tourSeen && !s.aiAsked -> { {
            // Post-install opt-in: AI stays off unless the user chooses it.
            Card(Modifier.fillMaxWidth()) {
                IconText("🧠 OPTIONAL: ON-PHONE AI", px(10, p.accent))
                Text("Voicemail summaries and smart search, private on your phone.", style = px(8, p.dim), modifier = Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PixelChip("NOT NOW", false) { Settings.update { it.copy(aiAsked = true) } }
                    PixelChip("SET UP", true) { Settings.update { it.copy(aiAsked = true) }; openSettings(Section.AI) }
                }
            }
        } }
        else -> null
    }

    val liveCalls by CallManager.calls.collectAsStateWithLifecycle()
    val saved = rememberSaveableStateHolder()

    @Composable fun pane(t: Tab) = saved.SaveableStateProvider(t.name) {
        when (t) {
            Tab.KEYPAD -> DialerScreen(
                digits, { digits = it }, contacts, onChanged = { refresh++ }, missedNew = newMissed, onOpenRecents = { go(Tab.RECENTS) },
                onOpenRoom = { page = ROOM }, onPaste = { activity.incomingText.value = clipboardText(context) }, banner = banner,
                topBar = { TopBar(starred, onDrive = { Settings.update { it.copy(drivingMode = true) } }, onSettings = { openSettings() }, onInfo = { details = it.id }) { Phone.call(context, it) } },
            )
            Tab.RECENTS -> RecentsScreen(calls, contacts, onChanged = { refresh++ }, onOpen = { details = it })
            Tab.CONTACTS -> ContactsScreen(contacts, onChanged = { refresh++ }, onOpen = { details = it.id })
            Tab.VOICEMAIL -> VoicemailScreen()
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Sideways, the button bar and the camera hole sit at the ends: nothing may hide under them.
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            // Always on top while a call is live, on every screen: one tap back to it.
            if (liveCalls.isNotEmpty()) ReturnToCall(liveCalls)
            Box(Modifier.weight(1f)) {
                val inset = if (liveCalls.isEmpty()) Modifier.statusBarsPadding() else Modifier
                when {
                    page == SETTINGS -> Box(inset.navigationBarsPadding()) {
                        SettingsScreen(onBack = { page = null; settingsSection = null }, onChanged = { refresh++ }, initial = settingsSection)
                    }
                    page == ROOM && s.gameOn -> Box(inset.navigationBarsPadding()) { RoomScreen(
                        contacts, calls, onBack = { page = null }, onOpenContact = { page = null; details = it },
                        onAction = { where ->
                            when (where) {
                                "recents" -> go(Tab.RECENTS)
                                "voicemail" -> go(Tab.VOICEMAIL)
                                "people" -> go(Tab.CONTACTS)
                                "keypad" -> go(Tab.KEYPAD)
                                "settings:speed" -> openSettings(Section.SPEED)
                                "settings:sounds" -> openSettings(Section.SOUNDS)
                                "settings:ringcheck" -> openSettings(Section.DND)
                                else -> openSettings()
                            }
                        },
                    ) }
                    details != null -> Box(inset.navigationBarsPadding()) {
                        androidx.compose.runtime.key(details) {
                            ContactDetailsScreen(details!!, calls, onBack = { details = null }, onChanged = { refresh++ })
                        }
                        BackHandler { details = null }
                    }
                    s.drivingMode -> Box(inset.navigationBarsPadding()) { DrivingScreen(contacts, calls) }
                    else -> Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            if (wide) Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(0.46f)) { pane(Tab.KEYPAD) }
                                Box(Modifier.width(ART_PX * 2).fillMaxHeight().background(darken(p.bg, 0.6f)))
                                Box(Modifier.weight(0.54f).then(inset)) { pane(shownTab); PixelDissolve(shownTab, p.bg) }
                            } else {
                                Box(if (tab == Tab.KEYPAD) Modifier else inset) { pane(tab) }
                                PixelDissolve(tab, p.bg)
                            }
                        }
                        TabBar(Tab.entries.filter { !wide || it != Tab.KEYPAD }, shownTab, newMissed) { go(it) }
                    }
                }
            }
        }
        // Level-ups, trophies and finished quests; never while a call needs you.
        if (s.gameOn && s.tourSeen && liveCalls.isEmpty() && !s.drivingMode) GameCelebration()
        // First-run how-to tour (replay from Settings → How-to tour).
        if (!s.tourSeen && !onTop && liveCalls.isEmpty()) HowToTour { cloud -> openSettings(if (cloud) Section.CLOUD else Section.AI) }
    }
}

/** Green bar across the top while a call is live. Tapping it brings the call screen back. */
@Composable
private fun ReturnToCall(calls: List<CallUi>) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val c = calls.firstOrNull { it.call == CallManager.primary?.call } ?: calls.first()
    val step = rememberStep(3)
    Row(
        Modifier.fillMaxWidth().drawBehind {
            drawRect(p.good)
            val a = ap().toFloat()
            // Marching pixels along the bottom edge: it's live.
            var x = -8 * a + (step.intValue % 8) * a
            while (x < size.width) { drawRect(rampOf(p.good).light, Offset(x, size.height - 2 * a), Size(4 * a, 2 * a)); x += 8 * a }
        }.clickable(role = Role.Button) { context.startActivity(Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PixelIcon("phone", ramp = "bone")
        Column(Modifier.weight(1f)) {
            Text("RETURN TO CALL", style = px(11, onColor(p.good)))
            Text(c.name ?: Phone.pretty(c.number), style = px(8, onColor(p.good)), maxLines = 1)
        }
        PixelIcon("chevron")
    }
}

/** The tab bar: the chosen tab is a raised tile with a gold cap, and its icon hops once. */
@Composable
private fun TabBar(tabs: List<Tab>, selected: Tab, missed: Int, onSelect: (Tab) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().drawBehind {
            drawRect(p.surface)
            drawRect(lighten(p.surface2, 0.25f), Offset.Zero, Size(size.width, ap().toFloat()))
        }.navigationBarsPadding(),
    ) {
        tabs.forEach { t ->
            val sel = t == selected
            Column(
                Modifier.weight(1f).drawBehind {
                    if (!sel) return@drawBehind
                    val a = ap().toFloat()
                    drawRect(p.surface2, Offset(4 * a, -2 * a), Size(size.width - 8 * a, size.height + 2 * a))
                    drawRect(Color(0xFFFFD147), Offset(4 * a, -2 * a), Size(size.width - 8 * a, 2 * a))
                }.clickable(role = Role.Tab) { onSelect(t) }.padding(top = 8.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                var hop by remember { mutableIntStateOf(0) }
                LaunchedEffect(sel) { if (sel) { for (y in listOf(2, 3, 2, 0)) { hop = y; delay(50) } } }
                Box(Modifier.offset { IntOffset(0, -hop * ART_PX.roundToPx()) }) {
                    PixelIcon(t.icon)
                    if (t == Tab.RECENTS) WobbleBadge(missed, Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-6).dp))
                }
                Text(t.label, style = px(8, if (sel) p.text else p.dim), modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun RoleDeniedCard(activity: MainActivity) {
    val p = LocalPalette.current
    Card(Modifier.fillMaxWidth()) {
        IconText("⚠ ANDROID BLOCKED IT. 30-SECOND FIX:", px(10, p.bad))
        Text(
            "1. Tap OPEN APP INFO\n2. Tap the three dots, top right\n3. Tap \"Allow restricted settings\" and confirm\n4. Come back and tap TRY AGAIN\n\nAndroid does this for apps that don't come from an app store.",
            style = px(8, p.text), modifier = Modifier.padding(vertical = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelChip("OPEN APP INFO", true) { activity.openAppInfo() }
            PixelChip("TRY AGAIN", false) { activity.requestDefaultDialer() }
        }
    }
}

/** Floats over the sky: driving mode, favourites (synced with Google Contacts) and settings. */
@Composable
private fun TopBar(favorites: List<Contact>, onDrive: () -> Unit, onSettings: () -> Unit, onInfo: (Contact) -> Unit, onCall: (String) -> Unit) {
    val p = LocalPalette.current
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        PixelButton(p.surface2, onClick = onDrive) { PixelIcon("car", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), label = "Driving mode") }
        Spacer(Modifier.weight(1f))
        PixelButton(p.surface2, onClick = { open = true }) { IconText("★ FAVES", px(10, p.text), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), iconSize = 32.dp) }
        Spacer(Modifier.width(8.dp))
        PixelButton(p.surface2, onClick = onSettings) { PixelIcon("gear", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), label = "Settings") }
    }
    if (open) FavoritesSheet(
        favorites, onDismiss = { open = false },
        onInfo = { open = false; onInfo(it) }, onCall = { open = false; onCall(it) },
    )
}
