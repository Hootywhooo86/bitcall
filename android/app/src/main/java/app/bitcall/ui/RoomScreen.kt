package app.bitcall.ui

import androidx.compose.runtime.Composable
import app.bitcall.data.CallEntry
import app.bitcall.data.Contact

// Placeholder until the game branch is merged.
@Composable
fun RoomScreen(contacts: List<Contact>, calls: List<CallEntry>, onBack: () -> Unit, onOpenContact: (Long) -> Unit, onAction: (String) -> Unit) { androidx.activity.compose.BackHandler(onBack = onBack) }
