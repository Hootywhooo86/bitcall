package app.bitcall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.data.Contact
import app.bitcall.data.Phone

/** Favourites as big tiles in a pop-up window: tap to call, hold (or tap the i) for details. */
@Composable
fun FavoritesSheet(favorites: List<Contact>, onDismiss: () -> Unit, onInfo: (Contact) -> Unit, onCall: (String) -> Unit) {
    val p = LocalPalette.current
    PixelDialog("Favourites", onDismiss, icon = "star", confirm = null, cancel = "CLOSE", scroll = favorites.isEmpty()) {
        if (favorites.isEmpty()) {
            EmptyState("NO FAVOURITES YET", "Open PEOPLE and tap the star next to someone. They'll be one tap away here.", anim = "idle")
            return@PixelDialog
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Tap to call, hold for details.", style = px(9, p.dim))
            LazyVerticalGrid(
                GridCells.Adaptive(120.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(favorites, key = { it.id }) { c -> FavoriteTile(c, onInfo = { onInfo(c) }, onCall = { onCall(c.primary) }) }
            }
        }
    }
}

@Composable
private fun FavoriteTile(c: Contact, onInfo: () -> Unit, onCall: () -> Unit) {
    val p = LocalPalette.current
    Box {
        PixelButton(p.surface2, Modifier.fillMaxWidth().heightIn(min = 156.dp), onLongClick = onInfo, onClick = onCall) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PixelAvatar(c.name, c.photoUri, 76.dp)
                Text(c.name, style = px(12, p.text), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(Phone.pretty(c.primary), style = px(8, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        PixelIconButton("info", "Details for ${c.name}", Modifier.align(Alignment.TopEnd), size = 16.dp, onClick = onInfo)
    }
}
