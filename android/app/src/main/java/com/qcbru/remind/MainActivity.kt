package com.qcbru.remind

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Vibrator
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CustomCredential
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.qcbru.remind.data.Reminder
import com.qcbru.remind.data.Schedule
import com.qcbru.remind.data.PushSync
import com.qcbru.remind.data.RemindRepository
import com.qcbru.remind.data.calendarSnoozeOptions
import com.qcbru.remind.data.dateLabel
import com.qcbru.remind.data.groupUpcomingReminders
import com.qcbru.remind.data.reminderActions
import com.qcbru.remind.data.recurrenceScheduleLabel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime

class MainActivity : ComponentActivity() {
    private val model: RemindViewModel by viewModels()
    private lateinit var voice: VoiceRecorder
    private var recording by mutableStateOf(false)
    private var recordingReady by mutableStateOf(false)
    private var recordingLimit: Job? = null
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            lifecycleScope.launch { model.onNetworkAvailable() }
        }
    }
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val localChange = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { model.refreshLocal() }
    }
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else model.notice("Microphone permission is needed for voice requests")
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.permissionReturned()
    }
    private val accessSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.permissionReturned()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        voice = VoiceRecorder(this)
        tts = TextToSpeech(this) { status -> ttsReady = status == TextToSpeech.SUCCESS }
        setContent {
            val state by model.state.collectAsState()
            val dark = when (state.theme) {
                "dark" -> true
                "light" -> false
                else -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            RemindTheme(dark = dark) {
                LaunchedEffect(state.speak) {
                    state.speak?.let { if (ttsReady) tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "remind-reply") }
                    model.clearSpeak()
                }
                LaunchedEffect(model) {
                    model.completionHaptics.collect {
                        window.decorView.performHapticFeedback(HapticFeedbackConstantsCompat.CONFIRM)
                    }
                }
                RemindScreen(state, model, onSignIn = ::signIn,
                    onMic = {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED) startRecording()
                        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onConfirm = model::confirm,
                    onNotifications = model::testPush,
                    onNotificationSettings = ::openNotificationSettings,
                    onHaptic = { window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) })
                if (recording || recordingReady) VoiceSheet(recordingReady, voice::amplitude,
                    onSend = ::stopRecording, onCancel = ::cancelRecording)
                state.permissionFlow?.takeUnless { it.launched }?.let { flow ->
                    AlertPermissionDialog(flow, ::requestAlertAccess, model::cancelPermission)
                }
            }
        }
        if (savedInstanceState == null) handleReminderIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReminderIntent(intent)
    }

    private fun handleReminderIntent(intent: Intent) {
        val link = intent.data
        if (link?.scheme == "https" && link.host == "reminder-app-a2150.web.app" && link.pathSegments.firstOrNull() == "invite") {
            link.pathSegments.getOrNull(1)?.let(model::receiveInvite)
            return
        }
        if (link?.scheme == "remind" && link.host == "compose") {
            model.requestWidgetCompose()
            return
        }
        val uid = intent.getStringExtra("uid")
        if (uid != null && uid != RemindRepository(this).cachedUid()) return
        if (intent.action == AlertAccess.REPAIR_ACTION && uid != null) {
            lifecycleScope.launch {
                model.state.first { it.uid != null }
                if (model.state.value.uid == uid) model.repairAccess()
            }
            return
        }
        val reminderId = intent.getStringExtra("reminderId") ?: return
        if (link?.scheme == "remind" && link.host == "retry-schedule" && uid != null) {
            lifecycleScope.launch {
                model.state.first { it.uid != null }
                if (model.state.value.uid == uid) {
                    model.viewReminder(reminderId)
                    model.retrySchedule(reminderId)
                }
            }
            return
        }
        if (intent.data?.scheme == "remind" && intent.data?.host == "later") {
            val occurrenceId = intent.getStringExtra("occurrenceId") ?: return
            val ownerUid = uid ?: return
            model.requestSnoozeChooser(ownerUid, reminderId, occurrenceId)
        } else model.viewReminder(reminderId)
    }

    private fun signIn() {
        lifecycleScope.launch {
            try {
                val option = GetSignInWithGoogleOption.Builder(
                    serverClientId = getString(R.string.default_web_client_id)
                ).build()
                val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
                val credential = CredentialManager.create(this@MainActivity).getCredential(this@MainActivity, request).credential
                require(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
                FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
            } catch (error: Exception) { model.notice(error.message ?: "Google sign-in failed") }
        }
    }

    private fun startRecording() {
        if (recording || recordingReady || model.state.value.busy) return
        runCatching {
            voice.start {
                cancelRecording()
                model.notice("Could not record audio. Try speaking again.")
            }
            recording = true
            recordingLimit = lifecycleScope.launch {
                delay(60_000)
                if (recording) {
                    recording = false
                    runCatching { voice.finish() }.onSuccess { recordingReady = true }
                        .onFailure { model.notice(it.message ?: "Recording failed") }
                }
            }
        }
            .onFailure { model.notice(it.message ?: "Could not start microphone") }
    }
    private fun stopRecording() {
        if (!recording && !recordingReady) return
        recordingLimit?.cancel()
        recording = false
        recordingReady = false
        runCatching { voice.stop() }.onSuccess(model::transcribe)
            .onFailure { model.notice(it.message ?: "Recording failed") }
    }
    private fun cancelRecording() {
        recordingLimit?.cancel()
        recording = false
        recordingReady = false
        voice.cancel()
    }

    private fun openNotificationSettings() {
        launchAccessSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun launchAccessSettings(intent: Intent) {
        try { accessSettings.launch(intent) }
        catch (_: android.content.ActivityNotFoundException) {
            try { accessSettings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            catch (_: android.content.ActivityNotFoundException) { model.permissionReturned(); model.notice("Open Android settings to grant alert access") }
        }
    }

    private fun requestAlertAccess() {
        val flow = model.permissionLaunching() ?: return
        when (flow.capability) {
            AlertCapability.NOTIFICATIONS -> {
                val prefs = getSharedPreferences("alert_access", MODE_PRIVATE)
                val canRequest = Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                    Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    (!prefs.getBoolean("notification_requested", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                if (canRequest) {
                    prefs.edit().putBoolean("notification_requested", true).apply()
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else openNotificationSettings()
            }
            AlertCapability.CHANNEL -> launchAccessSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, AlertAccess.channelId(flow.operation.priority)))
            AlertCapability.EXACT_ALARMS -> launchAccessSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            AlertCapability.FULLSCREEN -> launchAccessSettings(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
        }
    }
    override fun onStart() {
        super.onStart()
        connectivity.registerDefaultNetworkCallback(networkCallback)
        ContextCompat.registerReceiver(this, localChange, IntentFilter(RemindRepository.LOCAL_CHANGE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    override fun onStop() {
        cancelRecording()
        model.onBackground()
        connectivity.unregisterNetworkCallback(networkCallback)
        unregisterReceiver(localChange)
        super.onStop()
    }
    override fun onResume() {
        super.onResume()
        model.onResume()
        com.qcbru.remind.alerts.AlertNotifier.foregroundAlarm = { uid, id, occurrence ->
            runOnUiThread {
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                    !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
                    startActivity(Intent(this, com.qcbru.remind.alerts.PriorityAlarmActivity::class.java).apply {
                        putExtra("uid", uid)
                        putExtra("reminderId", id)
                        putExtra("occurrenceId", occurrence)
                    })
                }
            }
        }
    }

    override fun onPause() {
        com.qcbru.remind.alerts.AlertNotifier.foregroundAlarm = null
        super.onPause()
    }
    override fun onDestroy() { voice.cancel(); tts?.shutdown(); super.onDestroy() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemindScreen(state: RemindUiState, model: RemindViewModel,
    onSignIn: () -> Unit, onMic: () -> Unit, onConfirm: () -> Unit, onNotifications: () -> Unit,
    onNotificationSettings: () -> Unit, onHaptic: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val focusManager = LocalFocusManager.current
    var draft by rememberSaveable(state.uid, state.conversationId) { mutableStateOf("") }
    val draftFocus = remember { FocusRequester() }
    LaunchedEffect(state.widgetComposeRequested, state.uid, state.profileReady, state.busy) {
        if (state.widgetComposeRequested && state.profileReady && !state.busy) model.openWidgetCompose()
    }
    val conversationList = rememberLazyListState()
    var lastScrolledResponse by rememberSaveable { mutableStateOf("") }
    var draftFocused by remember { mutableStateOf(false) }
    var keyboardWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (keyboardWasVisible && !imeVisible && draftFocused) focusManager.clearFocus()
        keyboardWasVisible = imeVisible
    }
    val sendDraft = {
        if (draft.isNotBlank() && !state.busy) {
            onHaptic()
            model.send(draft)
            draft = ""
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    var filter by rememberSaveable { mutableStateOf("All") }
    var leaving by remember { mutableStateOf<Reminder?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Reminder?>(null) }
    var deleteSession by remember { mutableStateOf(false) }
    LaunchedEffect(state.notice) { if (state.notice.isNotBlank()) { snackbar.showSnackbar(state.notice); model.clearNotice() } }
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        topBar = { if (state.uid != null) Column { TopAppBar(
            title = { Text("remind", style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
        )
            if (state.accessIssues.isNotEmpty() && state.tab != "Settings" && state.permissionFlow == null) {
                TextButton(enabled = !state.busy, onClick = model::repairAccess, modifier = Modifier.fillMaxWidth()) {
                    Text("Some alerts need permission · Fix now")
                }
            }
        } },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (state.uid != null && state.profileReady && !imeVisible) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            listOf("Ask", "Upcoming", "History", "Friends", "Settings").forEach { tab ->
                NavigationBarItem(selected = state.tab == tab, onClick = { model.setTab(tab) },
                    icon = { Icon(when (tab) {
                        "Ask" -> Icons.Default.Mic
                        "Upcoming" -> Icons.Default.Notifications
                        "History" -> Icons.Default.History
                        "Friends" -> Icons.Default.Group
                        else -> Icons.Default.Settings
                    }, contentDescription = when (tab) { "Ask" -> "Create"; "Upcoming" -> "Reminders"; else -> tab }) },
                    label = { Text(when (tab) { "Ask" -> "Create"; "Upcoming" -> "Reminders"; else -> tab }) })
            }
        } } ) { padding ->
        if (state.uid == null) WelcomeScreen(Modifier.fillMaxSize().padding(padding), onSignIn)
        else if (!state.profileLoaded) AccountCheckScreen(state, Modifier.fillMaxSize().padding(padding))
        else if (!state.profileReady) ProfileScreen(state, model, Modifier.fillMaxSize().padding(padding))
        else when (state.tab) {
            "Ask" -> Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                LaunchedEffect(state.widgetFocus) {
                    if (state.widgetFocus) {
                        withFrameNanos { }
                        draftFocus.requestFocus()
                        keyboard?.show()
                        model.consumeWidgetFocus()
                    }
                }
                val hasPendingMessage = state.pendingMessage != null || state.composerProgress == ComposerProgress.TRANSCRIBING
                val reviewIndex = 1 + state.turns.size + (if (state.conversationOpener.isNotBlank()) 1 else 0) +
                    (if (state.recipientChoices.isNotEmpty()) 1 else 0)
                LaunchedEffect(state.proposal?.id, state.turns.size) {
                    val response = "${state.conversationId}:${state.turns.size}:${state.proposal?.id}"
                    if (state.turns.isNotEmpty() && response != lastScrolledResponse) {
                        val target = if (state.proposal != null) reviewIndex else (reviewIndex - 1).coerceAtLeast(0)
                        snapshotFlow { conversationList.layoutInfo.totalItemsCount }.first { it > target }
                        conversationList.animateScrollToItem(target)
                        lastScrolledResponse = response
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = conversationList,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item {
                        ScreenHeading("Create reminder", "Type or speak your reminder.")
                    }
                    if (state.conversationOpener.isNotBlank()) item { AssistantMessage(state.conversationOpener) }
                    items(state.turns) { (user, assistant) -> ConversationTurn(user, assistant) }
                    if (state.recipientChoices.isNotEmpty()) item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Choose a friend", style = MaterialTheme.typography.titleMedium)
                            state.recipientChoices.forEach { (name, username) ->
                                OutlinedButton(enabled = !state.busy, onClick = { model.chooseRecipient(username) }) { Text("$name (@$username)") }
                            }
                        }
                    }
                    state.proposal?.let { proposal -> item(key = "review:${proposal.id}") {
                        ReminderReview(proposal, state.busy || state.attemptedProposalId == proposal.id, model::setProposalPriority, state.timeZoneRevision)
                    } }
                    state.savedReceipt?.let { receipt -> item {
                        val saved = receiptReminder(receipt, state.reminders)
                        SavedReminderCard(receipt.title, saved?.nextDueAt, saved != null, model::viewSavedReminder, state.timeZoneRevision)
                    } }
                    if (hasPendingMessage) item(key = "pending-message") { PendingConversationMessage(state.pendingMessage) }
                    state.composerProgress?.takeUnless { it == ComposerProgress.TRANSCRIBING || it == ComposerProgress.SAVING }?.let { progress -> item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(progress.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } }
                    state.composerError?.let { error -> item {
                        Column {
                            Text(error, color = MaterialTheme.colorScheme.error)
                            state.failedRequest?.let { failed ->
                                Text(failed, style = MaterialTheme.typography.bodyMedium)
                                Row {
                                    TextButton(enabled = !state.busy && draft.isBlank(), onClick = model::retryFailedRequest) { Text("Retry") }
                                    TextButton(enabled = !state.busy, onClick = {
                                        draft = if (draft.isBlank()) failed else "$draft\n$failed"
                                        model.clearFailedRequest(); draftFocus.requestFocus(); keyboard?.show()
                                    }) { Text("Edit") }
                                }
                            }
                        }
                    } }
                }
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(value = draft, onValueChange = { draft = it }, enabled = !state.busy,
                                modifier = Modifier.weight(1f).focusRequester(draftFocus).onFocusChanged { draftFocused = it.isFocused },
                                label = { Text(if (state.proposal != null) "Ask for a change" else "Reminder") },
                                singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendDraft() }))
                            IconButton(enabled = draft.isNotBlank() && !state.busy, onClick = sendDraft) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                            }
                            if (state.proposal != null) IconButton(enabled = !state.busy, onClick = {
                                focusManager.clearFocus(); onHaptic(); onMic()
                            }) { Icon(Icons.Default.Mic, contentDescription = "Speak a change") }
                        }
                        state.proposal?.let { proposal ->
                            ReminderSubmission(proposal.action, !proposal.review?.recipients.isNullOrEmpty() ||
                                state.reminders.any { it.id == proposal.targetId && it.sharedId != null }, state.busy,
                                state.composerProgress == ComposerProgress.SAVING, draft.isNotBlank() || state.failedRequest != null,
                                onConfirm = { onHaptic(); onConfirm() })
                        }
                        if (state.proposal == null && !imeVisible) FilledTonalButton(enabled = !state.busy,
                            onClick = { focusManager.clearFocus(); onHaptic(); onMic() }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Mic, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Speak reminder")
                        }
                    }
                }
            }
            "Upcoming" -> {
                val now by produceState(ZonedDateTime.now(), state.timeZoneRevision) {
                    while (true) { value = ZonedDateTime.now(); delay(60_000L - System.currentTimeMillis() % 60_000L) }
                }
                val matches = state.reminders.filter {
                    it.title.contains(search, true) && (filter == "All" || (filter == "Shared") == (it.sharedId != null))
                }
                var completed by rememberSaveable { mutableStateOf(false) }
                val target = state.reminders.find { it.id == state.viewReminderId }
                val groups = if (completed) listOf(com.qcbru.remind.data.ReminderGroup("Completed",
                    matches.filter { it.status == "completed" }.sortedByDescending { it.updatedAt }))
                    else groupUpcomingReminders(matches, now)
                val upcoming = groups.flatMap { it.reminders }
                val upcomingList = rememberLazyListState()
                LaunchedEffect(state.viewReminderId, target?.status) {
                    if (state.viewReminderId != null) { filter = "All"; search = ""; completed = target?.status == "completed" }
                }
                LaunchedEffect(state.viewReminderId, groups) {
                    val targetId = state.viewReminderId ?: return@LaunchedEffect
                    var index = 2
                    for (group in groups) {
                        index++
                        val position = group.reminders.indexOfFirst { it.id == targetId }
                        if (position >= 0) {
                            snapshotFlow { upcomingList.layoutInfo.totalItemsCount }.first { it > index + position }
                            upcomingList.animateScrollToItem(index + position)
                            model.clearViewReminderTarget()
                            break
                        }
                        index += group.reminders.size
                    }
                }
                PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = model::refresh,
                    modifier = Modifier.fillMaxSize().padding(padding)) {
                    LazyColumn(Modifier.fillMaxSize(), state = upcomingList,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("All", "Personal", "Shared").forEach { label ->
                                    FilterChip(selected = filter == label, onClick = { filter = label }, label = { Text(label) })
                                }
                            }
                            ScreenHeading("Reminders", "Scheduled reminders and items needing attention.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(!completed, { completed = false; model.clearViewReminderTarget() }, { Text("Active") })
                                FilterChip(completed, { completed = true; model.clearViewReminderTarget() }, { Text("Completed") })
                            }
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(search, { search = it }, leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                label = { Text("Search reminders") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                            Spacer(Modifier.height(18.dp))
                            Text("${upcoming.size} ${if (upcoming.size == 1) "REMINDER" else "REMINDERS"}",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.viewReminderId != null) item {
                            Column {
                                Text(if (state.refreshing) "Refreshing your saved reminder…" else if (upcoming.any { it.id == state.viewReminderId })
                                    "Your saved reminder" else "This reminder is unavailable.")
                                if (!state.refreshing && upcoming.none { it.id == state.viewReminderId }) Row {
                                    TextButton(onClick = model::refresh) { Text("Refresh") }
                                    TextButton(onClick = model::clearViewReminderTarget) { Text("Dismiss") }
                                }
                            }
                        }
                        groups.forEach { group ->
                            item(key = "group:${group.label}") { Text(group.label, style = MaterialTheme.typography.titleMedium) }
                            items(group.reminders, key = { it.id }) { reminder -> ReminderCard(reminder,
                                onEdit = { draft = "Change my reminder “${reminder.title}” to "; model.setTab("Ask") },
                                onHistory = { model.openHistory(reminder.id) }, onDelete = { deleting = reminder },
                                onLeave = { leaving = reminder }, onPriority = { model.priorityOverride(reminder, it) },
                                waitingToSync = reminder.id in state.pendingSyncIds, timeZoneRevision = state.timeZoneRevision,
                                onRetrySchedule = if (reminder.id in state.scheduleFailures) ({ model.retrySchedule(reminder.id) }) else null,
                                onAction = { onHaptic(); model.act(reminder, it) }) }
                        }
                        if (upcoming.isEmpty()) item {
                            val filtered = search.isNotBlank() || filter != "All"
                            EmptyState(when {
                                search.isNotBlank() -> "No matching reminders"
                                filter == "Shared" -> "No shared reminders"
                                filter == "Personal" -> "No personal reminders"
                                else -> "Nothing scheduled yet"
                            }, if (filtered) "Try another search or clear your filters." else "Create a reminder to get started.")
                            Button(onClick = { if (filtered) { search = ""; filter = "All" } else model.setTab("Ask") },
                                modifier = Modifier.fillMaxWidth()) { Text(if (filtered) "Clear filters" else "Create reminder") }
                        }
                    }
                }
            }
            "History" -> PullToRefreshBox(isRefreshing = state.refreshing,
                onRefresh = model::refresh, modifier = Modifier.fillMaxSize().padding(padding)) { LazyColumn(Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { ScreenHeading("History", "Past reminders and recent activity.") }
                val past = state.reminders.filter { !it.active }
                items(past, key = { it.id }) { reminder -> ReminderCard(reminder,
                    onEdit = { draft = "Change my reminder “${reminder.title}” to "; model.setTab("Ask") },
                    onHistory = { model.openHistory(reminder.id) }, onDelete = { deleting = reminder },
                    onLeave = { leaving = reminder }, onPriority = { model.priorityOverride(reminder, it) },
                    waitingToSync = reminder.id in state.pendingSyncIds, timeZoneRevision = state.timeZoneRevision, onAction = { model.act(reminder, it) }) }
                if (past.isEmpty() && state.events.isEmpty()) item {
                    EmptyState("No history yet", "Completed reminders and actions appear here.")
                }
                if (state.events.isNotEmpty()) item {
                    Spacer(Modifier.height(10.dp))
                    Text("RECENT ACTIONS", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(state.events) { event ->
                    val action = event["action"]?.toString().orEmpty()
                    val title = state.reminders.find { it.id == event["reminderId"] }?.title ?: "Reminder"
                    Surface(shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface) {
                        ListItem(headlineContent = { Text(title) },
                            supportingContent = { Text("${action.replaceFirstChar { it.uppercase() }} · ${dateLabel((event["at"] as? Number)?.toLong())}") },
                            leadingContent = { Icon(Icons.Default.History, contentDescription = null) })
                    }
                }
            } }
            "Friends" -> FriendsScreen(state, model, Modifier.fillMaxSize().padding(padding))
            else -> SettingsScreen(state, Modifier.fillMaxSize().padding(padding).padding(16.dp),
                onTheme = model::setTheme, onSpoken = model::setSpokenReplies,
                onNotifications = onNotifications, onNotificationSettings = onNotificationSettings,
                onSignOut = model::signOut)
        }
    }
    if (state.uid != null && state.snoozeReminderId != null) AlertDialog(
        onDismissRequest = model::closeSnoozeChooser,
        title = { Text("Remind me later") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val options by produceState(calendarSnoozeOptions(ZonedDateTime.now())) {
                while (true) {
                    value = calendarSnoozeOptions(ZonedDateTime.now())
                    delay(60_000L - System.currentTimeMillis() % 60_000L)
                }
            }
            OutlinedButton(onClick = { model.snooze(minutes = 60) }, modifier = Modifier.fillMaxWidth()) {
                Text("In 1 hour")
            }
            options.forEach { option ->
                OutlinedButton(onClick = { model.snooze(exactAt = option.at) }, modifier = Modifier.fillMaxWidth()) {
                    Text(option.label)
                }
            }
            Text("A regular reminder may arrive sooner.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = model::closeSnoozeChooser) { Text("Cancel") } })
    val showInviteLoading = state.inviteLoading && state.uid != null &&
        (state.profileReady || (!state.profileLoaded && state.profileChecking))
    if (showInviteLoading || state.inviter != null || state.inviteError != null) {
        val loading = showInviteLoading
        AlertDialog(
            onDismissRequest = { if (!loading) model.closeInvite() },
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = !loading, dismissOnClickOutside = !loading),
            title = { Text(state.inviter?.let { "Add $it?" } ?: "Friend invitation") },
            text = {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Loading invitation…")
                    }
                } else Text(state.inviteError ?: "You will both become friends and can share reminders.")
            },
            confirmButton = {
                if (!loading && state.inviter != null) {
                    TextButton(onClick = model::acceptInvite, enabled = !state.busy) { Text("Add Friend") }
                }
            },
            dismissButton = {
                if (!loading) TextButton(onClick = model::closeInvite) {
                    Text(if (state.inviteError != null) "Close" else "Cancel")
                }
            },
        )
    }
    leaving?.let { reminder -> AlertDialog(onDismissRequest = { leaving = null }, title = { Text("Leave this reminder?") },
        text = { Text("Your alerts stop. Other participants keep the shared reminder.") },
        confirmButton = { TextButton(onClick = { model.leave(reminder); leaving = null }) { Text("Leave") } },
        dismissButton = { TextButton(onClick = { leaving = null }) { Text("Cancel") } }) }
    deleting?.let { reminder -> AlertDialog(onDismissRequest = { deleting = null },
        title = { Text(if (reminder.sharedId != null) "Delete for everyone?" else "Delete reminder?") },
        text = { Text("“${reminder.title}” and its records will be permanently deleted.") },
        confirmButton = { TextButton(onClick = { model.delete(reminder); deleting = null }) { Text("Delete permanently") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } }) }
    if (state.detailReminderId != null) AlertDialog(onDismissRequest = model::closeHistory,
        title = { Text("Conversations") },
        text = { Column(Modifier.height(350.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.historyLoading) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text("Loading conversations…")
            }
            state.historyError?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = model::retryHistory) { Text("Retry") }
            }
            if (!state.historyLoading && state.historyError == null && state.sessions.isEmpty()) {
                Text("No saved conversations for this reminder yet.",
                    style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("SAVED CONVERSATIONS", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.sessions.forEach { (id, linkedAt) ->
                Row(Modifier.fillMaxWidth().clickable { model.selectSession(id) }
                    .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.ChatBubbleOutline, contentDescription = null,
                        modifier = Modifier.size(18.dp))
                    Text(dateLabel(linkedAt), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    if (state.selectedSession == id) Icon(Icons.Default.Check,
                        contentDescription = "Selected", modifier = Modifier.size(18.dp))
                }
            }
            if (state.savedTurns.isNotEmpty()) HorizontalDivider()
            state.savedTurns.forEach { (user, assistant) -> ConversationTurn(user, assistant) }
            if (!state.historyLoading && state.historyError == null && state.selectedSession != null && state.savedTurns.isEmpty()) Text("No messages in this conversation.")
            if (state.selectedSession != null) TextButton(onClick = { deleteSession = true }) {
                Icon(Icons.Default.DeleteOutline, contentDescription = null,
                    modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Delete this conversation")
            }
        } }, confirmButton = { TextButton(onClick = model::closeHistory) { Text("Close") } })
    if (deleteSession) AlertDialog(onDismissRequest = { deleteSession = false }, title = { Text("Delete conversation?") },
        confirmButton = { TextButton(onClick = { model.deleteSession(); deleteSession = false }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleteSession = false }) { Text("Keep") } })
}

@Composable
internal fun ReminderCard(reminder: Reminder, onEdit: () -> Unit, onHistory: () -> Unit,
    onDelete: () -> Unit, onAction: (String) -> Unit, onLeave: () -> Unit = {}, onPriority: (Boolean?) -> Unit = {}, waitingToSync: Boolean = false, timeZoneRevision: Int = 0, onRetrySchedule: (() -> Unit)? = null) {
    var menuExpanded by remember { mutableStateOf(false) }
    var alertsExpanded by remember { mutableStateOf(false) }
    val alertOptions: List<Pair<Boolean?, String>> = if (reminder.sharedId != null)
        listOf(false to "Normal", true to "Priority", null to "Follow shared setting")
        else listOf(false to "Normal", true to "Priority")
    val selectedAlert = if (reminder.sharedId != null) reminder.priorityOverride else reminder.priority
    if (alertsExpanded) AlertDialog(onDismissRequest = { alertsExpanded = false }, title = { Text("My alerts") },
        text = { Column { alertOptions.forEach { (value, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = selectedAlert == value,
                    onClick = { alertsExpanded = false; onPriority(value) })
                TextButton(onClick = { alertsExpanded = false; onPriority(value) }) { Text(label) }
            }
        } } }, confirmButton = { TextButton(onClick = { alertsExpanded = false }) { Text("Close") } })
    var scheduleExpanded by rememberSaveable(reminder.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (reminder.currentAlert)
            MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
        border = if (reminder.currentAlert) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(if (reminder.currentAlert) "NEEDS ATTENTION" else if (reminder.active) "NEXT UP" else "PAST REMINDER",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(5.dp))
                    Text(reminder.title, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("Edit") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = { menuExpanded = false; onEdit() })
                        DropdownMenuItem(text = { Text("Conversations") },
                            leadingIcon = { Icon(Icons.Default.ChatBubbleOutline, contentDescription = null) },
                            onClick = { menuExpanded = false; onHistory() })
                        if (reminder.sharedId != null) DropdownMenuItem(text = { Text("Leave reminder") },
                            onClick = { menuExpanded = false; onLeave() })
                        DropdownMenuItem(text = { Text("My alerts · ${alertOptions.first { it.first == selectedAlert }.second}") },
                            onClick = { menuExpanded = false; alertsExpanded = true })
                        DropdownMenuItem(text = { Text(if (reminder.sharedId != null) "Delete for everyone" else "Delete") },
                            leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
                            onClick = { menuExpanded = false; onDelete() })
                    }
                }
            }
            if (reminder.sharedId != null) Text("Shared · ${reminder.participantNames.joinToString()}", style = MaterialTheme.typography.bodySmall)
            onRetrySchedule?.let { retry -> TextButton(onClick = retry) { Text("Retry scheduling") } }
            if (waitingToSync) Text("Waiting to sync", style = MaterialTheme.typography.labelMedium)
            recurrenceScheduleLabel(reminder.rule)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (reminder.priority) Text("Priority alarm", style = MaterialTheme.typography.labelMedium)
            if (reminder.notes.isNotBlank()) Text(reminder.notes,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            reminder.nextDueAt?.let { due ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Schedule, contentDescription = null, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Text("Next: ${dateLabel(due)}${if (reminder.currentScheduledAt != null) " · follow-up" else ""}",
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { scheduleExpanded = !scheduleExpanded }) {
                        Icon(if (scheduleExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (scheduleExpanded) "Show fewer times" else "Show more times")
                    }
                }
                if (scheduleExpanded) {
                    val regular = if (reminder.currentScheduledAt != null)
                        Schedule.preview(reminder.rule, reminder.currentScheduledAt, 3)
                    else Schedule.preview(reminder.rule, due, 2)
                    if (regular.isNotEmpty()) Text("${if (reminder.currentScheduledAt != null) "SCHEDULED" else "LATER"} TIMES",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    regular.forEach { time ->
                        Text(dateLabel(time), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (reminder.currentAlert) {
                Text("Awaiting Done since ${dateLabel(reminder.lastScheduledAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                reminder.lastScheduledAt?.let { at ->
                    reminderActions(reminder, at).forEach { action ->
                        FilledTonalButton(onClick = { onAction(action.id) }, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                Text(action.label)
                                if (action.id != "snooze") Text(action.next?.let { "Next · ${dateLabel(it)}" }
                                    ?: "No further alerts scheduled", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(state: RemindUiState, modifier: Modifier, onTheme: (String) -> Unit,
    onSpoken: (Boolean) -> Unit, onNotifications: () -> Unit, onNotificationSettings: () -> Unit,
    onSignOut: () -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        ScreenHeading("Settings", "Make Remind work the way you like.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Text("Choose a look for this phone.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system", "light", "dark").forEach { mode ->
                        FilterChip(selected = state.theme == mode, onClick = { onTheme(mode) },
                            label = { Text(mode.replaceFirstChar { it.uppercase() }) })
                    }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column {
                ListItem(headlineContent = { Text("Spoken replies") },
                    supportingContent = { Text("Read replies aloud after voice requests") },
                    trailingContent = { Switch(state.spokenReplies, onCheckedChange = onSpoken) })
                HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Notifications", style = MaterialTheme.typography.titleMedium)
                    Text("Test delivery and allow accurate local alerts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onNotifications, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null,
                            Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Test notification")
                    }
                    OutlinedButton(onClick = onNotificationSettings, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Schedule, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Notification settings")
                    }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Text(state.email, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onSignOut, enabled = !state.signingOut) {
                    if (state.signingOut) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (state.signingOut) "Signing out…" else "Sign out")
                }
            }
        }
    }
}

@Composable
private fun WelcomeScreen(modifier: Modifier, onSignIn: () -> Unit) {
    Box(modifier) {
        Column(Modifier.align(Alignment.Center).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Surface(shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null,
                    modifier = Modifier.padding(20.dp).size(32.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Text("Make room for what matters.", style = MaterialTheme.typography.headlineMedium)
            Text("Create reminders by typing or speaking.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                Text("Continue with Google")
            }
        }
    }
}

@Composable
private fun ScreenHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ConversationTurn(user: String, assistant: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ConversationMessage(user, fromUser = true)
        if (assistant.isNotBlank()) AssistantMessage(assistant)
    }
}

@Composable
internal fun PendingConversationMessage(message: String?) {
    if (message != null) {
        ConversationMessage(message, fromUser = true)
        return
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(ComposerProgress.TRANSCRIBING.label)
            }
        }
    }
}

@Composable
private fun AssistantMessage(text: String) {
    ConversationMessage(text, fromUser = false)
}

@Composable
private fun ConversationMessage(text: String, fromUser: Boolean) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (fromUser) Alignment.TopEnd else Alignment.TopStart,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = maxWidth * 0.8f),
            shape = MaterialTheme.shapes.large,
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            border = if (fromUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Text(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = if (fromUser) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Default.Notifications, contentDescription = null,
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
