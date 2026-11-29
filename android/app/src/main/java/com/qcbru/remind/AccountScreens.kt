package com.qcbru.remind

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.Normalizer
import java.util.Locale

private val combiningMarks = Regex("\\p{M}+")

internal fun filterFriends(friends: List<Map<String, String>>, query: String): List<Map<String, String>> {
    fun fold(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKD)
        .replace(combiningMarks, "").lowercase(Locale.ROOT)
    val search = fold(query.trim().removePrefix("@"))
    if (search.isEmpty()) return friends
    return friends.filter { friend ->
        listOf("displayName", "username", "nickname").any { field -> fold(friend[field].orEmpty()).contains(search) }
    }
}

@Composable
fun AccountCheckScreen(state: RemindUiState, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        if (state.profileChecking) CircularProgressIndicator()
        Text(state.profileStatus)
    }
}

@Composable
fun ProfileScreen(state: RemindUiState, model: RemindViewModel, modifier: Modifier = Modifier) {
    var name by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    Column(modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Make yourself known", style = MaterialTheme.typography.headlineMedium)
        Text("Friends see your name and username. Your email stays private.")
        OutlinedTextField(name, { name = it.take(60) }, label = { Text("Name") }, singleLine = true)
        OutlinedTextField(username, { username = it.take(24) }, label = { Text("Username") }, singleLine = true,
            supportingText = { Text("3–24 letters, numbers, or underscores") })
        Button(onClick = { model.saveProfile(name, username) }, enabled = !state.busy && name.isNotBlank() && username.matches(Regex("[A-Za-z0-9_]{3,24}"))) { Text("Continue") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(state: RemindUiState, model: RemindViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(state.uid) { model.loadFriends() }
    var search by rememberSaveable(state.uid) { mutableStateOf("") }
    var editingName by rememberSaveable(state.uid) { mutableStateOf(false) }
    var editingNickname by rememberSaveable(state.uid) { mutableStateOf<String?>(null) }
    val visibleFriends = remember(state.friends, search) { filterFriends(state.friends, search) }
    var removing by remember { mutableStateOf<Map<String, String>?>(null) }
    PullToRefreshBox(isRefreshing = state.friendsRefreshing, onRefresh = model::loadFriends, modifier = modifier) {
        Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Friends", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${state.displayName} · @${state.username}", Modifier.weight(1f))
                TextButton(onClick = { editingName = true }, enabled = !state.busy) { Text("Edit name") }
            }
            Text("Friends can share reminders with you. Everyone can edit. Done and snooze affect only you.")
            Button(onClick = {
                model.shareFriendLink { url ->
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Add me on Remind: $url")
                    }, "Share invitation"))
                }
            }, enabled = !state.busy) {
                Text(if (state.preparingFriendLink) "Getting link…" else "Share friend link")
            }
            if (state.friends.isEmpty()) Text("No friends yet. Send an invitation to get started.")
            else {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(),
                    label = { Text("Search friends") }, singleLine = true)
                if (visibleFriends.isEmpty()) Text("No matching friends.")
            }
            visibleFriends.forEach { friend ->
                val name = friend["displayName"].orEmpty()
                val nickname = friend["nickname"]?.takeIf { it.isNotBlank() }
                ListItem(
                    headlineContent = { Text(nickname ?: name) },
                    supportingContent = {
                        Text(listOfNotNull(name.takeIf { nickname != null }, "@${friend["username"]}").joinToString(" · "))
                    },
                    trailingContent = {
                        var showActions by remember(friend["uid"]) { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { showActions = true }, enabled = !state.busy) { Text("Actions") }
                            DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                                DropdownMenuItem(text = { Text("Edit nickname") }, onClick = {
                                    showActions = false
                                    editingNickname = friend["uid"]
                                })
                                DropdownMenuItem(text = { Text("Remove") }, onClick = {
                                    showActions = false
                                    removing = friend
                                })
                            }
                        }
                    },
                )
            }
        }
    }
    if (editingName) {
        FriendNameDialog("Edit name", "Name", state.displayName, state.busy,
            onDismiss = { editingName = false },
            onSave = { value, onError -> model.updateDisplayName(value, { editingName = false }, onError) })
    }
    state.friends.firstOrNull { editingNickname != null && it["uid"] == editingNickname }?.let { friend ->
        val friendUid = checkNotNull(editingNickname)
        key(friendUid) {
            FriendNameDialog("Edit nickname", "Nickname", friend["nickname"].orEmpty(), state.busy,
                hint = "Only you can see this nickname. Clear it to use your friend’s name.",
                onDismiss = { editingNickname = null },
                onSave = { value, onError -> model.setFriendNickname(friendUid, value, { editingNickname = null }, onError) })
        }
    }
    removing?.let { friend -> AlertDialog(onDismissRequest = { removing = null },
        title = { Text("Remove ${friend["displayName"]}?") },
        text = { Text("Existing shared reminders remain. You can leave those individually.") },
        confirmButton = { TextButton(onClick = { model.removeFriend(friend["uid"]!!); removing = null }) { Text("Remove friend") } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }) }
}

@Composable
internal fun FriendNameDialog(
    title: String,
    label: String,
    initialValue: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, (String) -> Unit) -> Unit,
    hint: String? = null,
) {
    var draft by rememberSaveable { mutableStateOf(initialValue) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hint?.let { Text(it) }
                OutlinedTextField(draft, { draft = it.take(60); error = null },
                    label = { Text(label) }, enabled = !busy, singleLine = true, isError = error != null,
                    supportingText = error?.let { message -> { Text(message) } })
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (hint != null || draft.isNotBlank()), onClick = {
                error = null
                onSave(draft) { error = it }
            }) { Text(if (busy) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
