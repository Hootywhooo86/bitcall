package app.bitcall.ui

import android.Manifest
import android.accounts.AccountManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.data.Contact
import app.bitcall.data.ContactsRepo
import app.bitcall.data.Phone
import app.bitcall.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A-Z by first letter with accents folded (É files under E); everything else goes under #. */
private fun letterOf(name: String): String {
    val c = java.text.Normalizer.normalize(name.trim().take(1), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
    return if (c != null && c.isLetter()) c.toString() else "#"
}

private class PeopleList(val favorites: List<Contact>, val letters: List<Pair<String, List<Contact>>>) {
    val empty get() = letters.isEmpty()
}

private fun peopleList(contacts: List<Contact>, query: String): PeopleList {
    val q = query.trim()
    // "555-12" should find 5551200, so a query without letters is matched by its digits.
    val digits = if (q.none { it.isLetter() }) q.filter { it.isDigit() } else ""
    val shown = if (q.isEmpty()) contacts else contacts.filter { c -> c.name.contains(q, true) || (digits.isNotEmpty() && c.numbers.any { Phone.t9Matches(digits, c.name, it) }) }
    return PeopleList(shown.filter { it.starred }, shown.groupBy { letterOf(it.name) }.toList().sortedBy { if (it.first == "#") "\uFFFF" else it.first })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(contacts: List<Contact>, onChanged: () -> Unit, onOpen: (Contact) -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val access = rememberAccess(Manifest.permission.READ_CONTACTS, onChanged)
    val late = rememberLate()
    var list by remember { mutableStateOf<PeopleList?>(null) }
    LaunchedEffect(contacts, query) { list = withContext(Dispatchers.Default) { peopleList(contacts, query) } }
    fun star(c: Contact) {
        val app = context.applicationContext
        RecentJobs.io(context, onChanged) { ContactsRepo.setStarred(app, c.id, !c.starred); null }
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PixelTextField(
                query, { query = it }, Modifier.weight(1f), placeholder = "Search people", icon = "search", onClear = { query = "" },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            PixelButton(p.accent, Modifier.heightIn(min = 56.dp), onClick = { adding = true }) {
                Text("+ ADD", style = px(11, onColor(p.accent)), modifier = Modifier.padding(horizontal = 14.dp))
            }
        }
        val l = list
        when {
            !access.granted -> Scrolls {
                EmptyState("BITCALL CAN'T SEE YOUR CONTACTS", "Allow access and everyone you know shows up here.", anim = "panic", action = "ALLOW ACCESS", onAction = access.ask)
            }
            contacts.isEmpty() -> if (late) Scrolls {
                EmptyState("NOBODY HERE YET", "Add someone and they'll save to your contacts.", action = "ADD A PERSON") { adding = true }
            }
            l == null -> {}
            l.empty -> Scrolls { EmptyState("NOBODY BY THAT NAME", "Check the spelling, or add them.", anim = "idle", action = "CLEAR SEARCH") { query = "" } }
            else -> CoinRefresh(onRefresh = onChanged) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (l.favorites.isNotEmpty()) {
                        stickyHeader(key = "h-fav", contentType = "h") { LetterHeader("FAVOURITES", "star") }
                        items(l.favorites, key = { "f${it.id}" }, contentType = { "c" }) { c -> ContactRow(c, { onOpen(c) }) { star(c) } }
                    }
                    l.letters.forEach { (letter, people) ->
                        stickyHeader(key = "h$letter", contentType = "h") { LetterHeader(letter) }
                        items(people, key = { it.id }, contentType = { "c" }) { c -> ContactRow(c, { onOpen(c) }) { star(c) } }
                    }
                }
            }
        }
    }
    if (adding) AddContactDialog("", onDismiss = { adding = false }, onSaved = { adding = false; onChanged() })
}

@Composable
private fun LetterHeader(text: String, icon: String? = null) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().background(p.bg).padding(vertical = 4.dp).background(p.surface).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) PixelIcon(icon, size = 16.dp)
        Text(text, style = px(11, p.accent))
    }
}

@Composable
private fun ContactRow(c: Contact, onOpen: () -> Unit, onStar: () -> Unit) {
    val p = LocalPalette.current
    val spam = LocalBitSettings.current.spamNumbers
    val enemy = remember(c, spam) { c.numbers.any { Phone.key(it) in spam } }
    val number = remember(c) { Phone.pretty(c.primary) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 76.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PixelAvatar(c.name, c.photoUri, 60.dp, enemy)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.name, style = px(14, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(number, style = px(10, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (enemy) EnemyBadge()
        }
        StarToggle(c.starred, 18, onStar)
    }
}

/** New contact, written into the chosen Google account (so it syncs to contacts.google.com) or just this phone. */
@Composable
fun AddContactDialog(initialNumber: String, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf(initialNumber) }
    var email by rememberSaveable { mutableStateOf("") }
    var favorite by rememberSaveable { mutableStateOf(false) }
    var accounts by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // null = not chosen yet, "" = keep it on this phone only.
    var account by rememberSaveable { mutableStateOf(Settings.now.googleAccount) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val app = context.applicationContext
        accounts = (withContext(Dispatchers.IO) { ContactsRepo.googleAccounts(app) } + accounts).distinct()
        if (account == null) account = accounts.firstOrNull() ?: ""
    }
    val pickAccount = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.let { picked ->
            account = picked
            if (picked !in accounts) accounts = accounts + picked
        }
    }
    fun save() {
        if (name.isBlank() || number.isBlank()) { error = "Add a name and a phone number."; return }
        if (saving) return
        saving = true
        val app = context.applicationContext
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ContactsRepo.add(app, account?.ifEmpty { null }, name.trim(), number.trim(), email.trim(), favorite) }.isSuccess
            }
            saving = false
            if (ok) {
                Settings.update { it.copy(googleAccount = account?.ifEmpty { null }) }
                onSaved()
            } else error = "Couldn't save. Check that Bitcall is allowed to use your contacts."
        }
    }

    PixelDialog("New contact", onDismiss, icon = "person_add", confirm = if (saving) "SAVING" else "SAVE", confirmEnabled = !saving, onConfirm = { save() }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            error?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PixelIcon("warning"); Text(it, style = px(9, p.text), modifier = Modifier.weight(1f))
                }
            }
            PixelTextField(
                name, { name = it; error = null }, Modifier.fillMaxWidth(), label = "Name", error = error != null && name.isBlank(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            )
            PixelTextField(
                number, { number = it; error = null }, Modifier.fillMaxWidth(), label = "Phone", error = error != null && number.isBlank(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
            )
            PixelTextField(email, { email = it }, Modifier.fillMaxWidth(), label = "Email (optional)", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done))
            PixelCheck("Add to favourites", favorite, Modifier.fillMaxWidth()) { favorite = it }
            Text("SAVE TO", style = px(8, p.dim))
            Column {
                accounts.forEach { a -> AccountRow(a, a == account) { account = a } }
                AccountRow("This phone only", account == "") { account = "" }
            }
            BigChip("➕ ANOTHER GOOGLE ACCOUNT") {
                runCatching { pickAccount.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf(ContactsRepo.GOOGLE), null, null, null, null)) }
                    .onFailure { toast(context, "No app on this phone can do that.") }
            }
        }
    }
}

@Composable
private fun AccountRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixelIcon(if (selected) "checkbox_on" else "checkbox_off")
        Text(label, style = px(10, if (selected) p.accent else p.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
