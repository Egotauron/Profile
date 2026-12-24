package app.waypoint.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.waypoint.graph
import app.waypoint.music.MusicController

/**
 * The music and WhatsApp call controls of a map screen (navigating, or the map before a route is
 * planned): the two buttons for the column on the right, the panel they open at the bottom (the
 * call in progress always shows), and their dialogs, which this shows itself.
 */
class MapControls(
    /** The music and call buttons. */
    val buttons: @Composable () -> Unit,
    /** The call in progress, the WhatsApp contacts or the player; null when none is open. */
    val panel: (@Composable (Modifier) -> Unit)?,
)

@Composable
fun rememberMapControls(music: MusicController): MapControls {
    val context = LocalContext.current
    // Which buttons to show: Settings, Map.
    val settings by context.graph.settings.settings.collectAsState()
    var musicOpen by remember { mutableStateOf(false) }
    val now by music.nowPlaying.collectAsState()
    val access by music.access.collectAsState()
    var pickPlayer by remember { mutableStateOf(false) }
    var explainAccess by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { music.refreshAccess() }
    val playerPkg = now?.packageName ?: music.currentPlayerPackage()
    val appIcon = remember(playerPkg) { music.appIcon(playerPkg)?.asImageBitmap() }
    val starting by music.starting.collectAsState()
    var browseMusic by remember { mutableStateOf(false) }

    val calls = context.graph.calls
    val liveCall by calls.liveCall.collectAsState()
    var callsOpen by remember { mutableStateOf(false) }
    var contactsAccess by remember { mutableStateOf(calls.hasContactsAccess()) }
    var contacts by remember { mutableStateOf<List<app.waypoint.calls.CallContact>?>(null) }
    val whatsApp = remember { calls.whatsAppInstalled() }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { contactsAccess = it }
    // WhatsApp only starts calls for apps with the Phone permission: asked for on the first call,
    // which then goes ahead.
    val activity = androidx.activity.compose.LocalActivity.current
    var callWaiting by remember { mutableStateOf<app.waypoint.calls.CallContact?>(null) }
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val who = callWaiting
        callWaiting = null
        if (granted) {
            who?.let(calls::call)
        } else if (activity != null && !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, android.Manifest.permission.CALL_PHONE)) {
            // Android won't ask again: the switch is in Waypoint's settings.
            android.widget.Toast.makeText(context, "To call from the map, allow Phone in Waypoint's permissions", android.widget.Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } else {
            android.widget.Toast.makeText(context, "WhatsApp only starts calls for apps allowed to make phone calls", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val callNumber: (app.waypoint.calls.CallContact) -> Unit = { who ->
        if (calls.hasCallAccess()) {
            calls.call(who)
        } else {
            callWaiting = who
            askPhone.launch(android.Manifest.permission.CALL_PHONE)
        }
    }
    // Several WhatsApp numbers: which one, as in Contacts.
    var choosingNumber by remember { mutableStateOf<app.waypoint.calls.CallContact?>(null) }
    val placeCall: (app.waypoint.calls.CallContact) -> Unit = { who ->
        if (who.numbers.size > 1) choosingNumber = who else callNumber(who)
    }
    val whatsAppIcon = remember { (music.appIcon("com.whatsapp") ?: music.appIcon("com.whatsapp.w4b"))?.asImageBitmap() }
    val caller = liveCall?.caller
    val callerPhoto by produceState<android.graphics.Bitmap?>(null, caller, contactsAccess) { value = caller?.let { calls.photoFor(it) } }
    LaunchedEffect(callsOpen, contactsAccess) { if (callsOpen && contactsAccess) contacts = calls.contacts() }
    // Diagnostic build: the report of the last WhatsApp call attempt, shown when one fails.
    val callReport by app.waypoint.calls.CallReports.last.collectAsState()
    var showCallReport by remember { mutableStateOf(false) }
    // Not in the Play version, where there's nobody to pass the report on to.
    LaunchedEffect(callReport) { if (!app.waypoint.BuildConfig.STORE_BUILD && callReport?.failed == true) showCallReport = true }

    // Call audio output: the button steps through the outputs there are (Bluetooth, phone,
    // speaker); WhatsApp's own output button is pressed for it (see OutputSwitch).
    val output by calls.output.collectAsState(initial = null)
    var outputSetup by remember { mutableStateOf(false) }
    var outputFailure by remember { mutableStateOf<app.waypoint.calls.OutputSwitch.Result?>(null) }
    val switched by app.waypoint.calls.OutputSwitch.result.collectAsState()
    LaunchedEffect(switched) {
        val result = switched ?: return@LaunchedEffect
        if (result.reached) {
            android.widget.Toast.makeText(context, "Call audio: ${result.target.label}", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            outputFailure = result
        }
    }
    fun copyReport(text: String) {
        context.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Waypoint report", text))
        android.widget.Toast.makeText(context, "Report copied", android.widget.Toast.LENGTH_SHORT).show()
    }

    val call = liveCall
    val panel: (@Composable (Modifier) -> Unit)? = when {
        call != null -> { m ->
            LiveCallPanel(
                call,
                photo = callerPhoto,
                hasNotificationAccess = access,
                onAnswer = { calls.answer(call) },
                onDecline = { calls.decline(call) },
                onHangUp = { calls.hangUp(call) },
                onOpen = { calls.open(call) },
                onAllowAccess = { explainAccess = true },
                modifier = m,
                output = output,
                // The Play version has no accessibility service to press WhatsApp's output button with.
                onOutput = if (!app.waypoint.BuildConfig.STORE_BUILD && !call.incoming && call.packageName in app.waypoint.calls.CallController.APPS.keys) {
                    {
                        val target = app.waypoint.calls.WhatsAppOutput.cycle(calls.outputs.current(), calls.outputs.available())
                        when {
                            !calls.callScreenReaderOn() -> outputSetup = true
                            app.waypoint.calls.OutputSwitch.request != null -> Unit // already switching
                            target == null -> android.widget.Toast.makeText(context, "No other audio output to switch to", android.widget.Toast.LENGTH_SHORT).show()
                            else -> calls.switchOutput(call, target)
                        }
                    }
                } else null,
            )
        }
        callsOpen -> { m ->
            CallPanel(
                contacts = contacts,
                hasContactsAccess = contactsAccess,
                whatsAppInstalled = whatsApp,
                appIcon = whatsAppIcon,
                photo = calls::photo,
                onAllowContacts = { askContacts.launch(android.Manifest.permission.READ_CONTACTS) },
                onCall = { callsOpen = false; placeCall(it) },
                modifier = m,
                onLastAttempt = if (!app.waypoint.BuildConfig.STORE_BUILD && callReport != null) ({ calls.refreshCallReport(); showCallReport = true }) else null,
            )
        }
        musicOpen -> { m ->
            MediaPanel(
                now = now,
                hasAccess = access,
                playerName = music.playerName(playerPkg),
                onPrevious = music::previous,
                onPlayPause = music::playPause,
                onNext = music::next,
                onOpenPlayer = { music.launchPlayer(playerPkg) },
                onAllowAccess = { explainAccess = true },
                starting = starting,
                onBrowse = { if (playerPkg != null) browseMusic = true else pickPlayer = true },
                modifier = m,
            )
        }
        else -> null
    }

    if (showCallReport) callReport?.let { report ->
        CallReportDialog(
            report,
            onCopy = { copyReport(report.text) },
            onOpenChat = report.chat?.let { chat ->
                {
                    showCallReport = false
                    runCatching { context.startActivity(android.content.Intent(chat).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            },
            onDismiss = { showCallReport = false },
        )
    }
    outputFailure?.let { failure ->
        val text = failure.report ?: failure.why
        CallReportDialog(
            app.waypoint.calls.CallReport(failed = true, text = text, chat = null, title = "Couldn't switch to ${failure.target.label}"),
            onCopy = { copyReport(text) },
            onOpenChat = null,
            onDismiss = { outputFailure = null },
        )
    }
    if (outputSetup) {
        fun openSettings(intent: android.content.Intent) {
            runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        OutputSetupDialog(
            onAccessibility = { outputSetup = false; openSettings(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            onAppInfo = {
                openSettings(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null),
                    ),
                )
            },
            onDismiss = { outputSetup = false },
        )
    }
    choosingNumber?.let { who ->
        NumberPicker(who, onPick = { number -> choosingNumber = null; callNumber(who.copy(dataId = number.dataId)) }, onDismiss = { choosingNumber = null })
    }
    if (pickPlayer) PlayerPicker(music, onDismiss = { pickPlayer = false })
    if (browseMusic && playerPkg != null) {
        PlaylistPicker(
            music.library, playerPkg, music.playerName(playerPkg) ?: "Music",
            onDismiss = { browseMusic = false },
            onPick = { browseMusic = false; music.play(it) },
        )
    }
    if (explainAccess) MusicAccessDialog(onDismiss = { explainAccess = false })

    return MapControls(
        buttons = {
            if (settings.showMusicButton) MusicButton(appIcon, musicOpen, onToggle = { musicOpen = !musicOpen; if (musicOpen) callsOpen = false }, onLongPress = { pickPlayer = true })
            if (settings.showCallButton) CallButton(live = liveCall != null, open = callsOpen) { callsOpen = !callsOpen; if (callsOpen) musicOpen = false }
        },
        panel = panel,
    )
}
