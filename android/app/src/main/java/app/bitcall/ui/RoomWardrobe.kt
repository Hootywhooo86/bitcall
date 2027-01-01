package app.bitcall.ui

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.bitcall.assist.ChipSound
import app.bitcall.game.GameSave
import app.bitcall.game.GameStore
import app.bitcall.game.ItemType
import app.bitcall.game.SHOP
import app.bitcall.game.ShopItem
import app.bitcall.game.Slot
import app.bitcall.game.levelFor
import app.bitcall.game.owns
import app.bitcall.game.shopItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RACKS: List<Pair<String, (ShopItem) -> Boolean>> = listOf(
    "HATS" to { it.slot == Slot.HEAD }, "FACE" to { it.slot == Slot.FACE }, "CLOTHES" to { it.slot == Slot.BODY },
    "IN HAND" to { it.slot == Slot.HELD }, "PLACES" to { it.type == ItemType.PLACE }, "TUNES" to { it.type == ItemType.TUNE },
)

/** Try anything on before buying; the mirror shows it straight away. */
@Composable
internal fun WardrobePage(save: GameSave, wide: Boolean, onAction: (String) -> Unit) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val item = shopItem(picked)
    if (wide) Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(0.9f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Mirror(save, item, Modifier.weight(1f).fillMaxWidth())
            Deal(save, item, onAction)
        }
        Racks(save, picked, Modifier.weight(1.1f)) { picked = it }
    } else BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        val mirror = (maxHeight * 0.36f).coerceIn(150.dp, 300.dp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Mirror(save, item, Modifier.fillMaxWidth().height(mirror).padding(top = 8.dp))
            Deal(save, item, onAction)
            Racks(save, picked, Modifier.weight(1f)) { picked = it }
        }
    }
}

@Composable
private fun Mirror(save: GameSave, item: ShopItem?, modifier: Modifier) {
    val view = LocalView.current
    val outfit = if (item?.type == ItemType.OUTFIT) save.outfit + (item.slot!! to item.id) else save.outfit
    val place = if (item?.type == ItemType.PLACE) item.ref else save.place
    // A pixel poof whenever he puts something new on for real.
    val worn = save.outfit.values.toSet() + save.place
    val poof = remember { mutableIntStateOf(9) }
    var before by remember { mutableStateOf(worn) }
    LaunchedEffect(worn) {
        if (worn == before) return@LaunchedEffect
        before = worn
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        for (k in 0..9) { poof.intValue = k; delay(60) }
    }
    BoxWithConstraints(modifier.drawBehind { pixelBlock(Color(0xFF0B0A1A), 0f, 0f, size.width, size.height, ap().toFloat()) }.padding(ART_PX * 2).clipToBounds()) {
        SceneBackdrop(Modifier.matchParentSize(), place = placeOf(place), towers = 0)
        val big = minOf(maxWidth, maxHeight, 384.dp)
        DressedBit(if (item != null) "wave" else "idle", Modifier.align(Alignment.BottomCenter), size = big, outfit = outfit)
        Canvas(Modifier.align(Alignment.BottomCenter).size(big).graphicsLayer {}) {
            val t = poof.intValue
            if (t < 9) {
                val a = ap().toFloat()
                for (i in 0 until 16) {
                    val ang = i / 16.0 * 2 * Math.PI
                    val d = size.width * (0.18f + t * 0.035f)
                    val s = (if (t < 5) 5 else 9 - t) * a * (if (i % 2 == 0) 2 else 1)
                    val x = size.width / 2 + Math.cos(ang).toFloat() * d
                    val y = size.height * 0.68f + Math.sin(ang).toFloat() * d * 0.8f
                    drawRect(if (i % 3 == 0) Color(0xFFFFF6B0) else Color.White, Offset(Math.floor((x / a).toDouble()).toFloat() * a, Math.floor((y / a).toDouble()).toFloat() * a), Size(s, s))
                }
            }
        }
    }
}

/** What the picked thing is and the one button that makes sense for it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Deal(save: GameSave, item: ShopItem?, onAction: (String) -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    Card(Modifier.fillMaxWidth()) {
        if (item == null) { Text("Tap anything to try it on.", style = px(11, p.text)); return@Card }
        val mine = owns(save, item)
        val level = levelFor(save.xp)
        val on = save.outfit[item.slot] == item.id || (item.type == ItemType.PLACE && save.place == item.ref)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.heightIn(min = 52.dp).padding(end = 10.dp), verticalArrangement = Arrangement.Center) {
                Text(item.name, style = px(13, p.text))
                val note = when {
                    mine && item.type == ItemType.TUNE -> "Yours. Pick it in Sounds."
                    on -> if (item.type == ItemType.PLACE) "Bit lives here." else "Bit's wearing it."
                    mine -> "It's yours."
                    level < item.level -> "Opens at level ${item.level}."
                    item.price == 0 -> "A gift from Bit."
                    save.coins < item.price -> "${item.price - save.coins} more coins. Quests pay coins."
                    item.type == ItemType.TUNE -> "Have a listen first."
                    item.type == ItemType.PLACE -> "Lovely view, isn't it?"
                    else -> "Looking good!"
                }
                Text(note, style = px(10, p.dim))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.type == ItemType.TUNE) PixelButton(p.surface2, Modifier.heightIn(min = 52.dp), onClick = { scope.launch(Dispatchers.Default) { ChipSound.preview(context, item.ref.toInt()) } }) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { PixelIcon("play"); Text("HEAR", style = px(11, p.text)) }
                }
                when {
                    mine && item.type == ItemType.TUNE -> Go("SOUNDS", p.accent) { onAction("settings:sounds") }
                    mine && item.type == ItemType.PLACE -> if (!on) Go("MOVE IN", p.good) { GameStore.equip(item.id) }
                    mine -> Go(if (on) "TAKE OFF" else "WEAR IT", if (on) p.surface2 else p.good) { GameStore.equip(item.id) }
                    level < item.level -> Go("LEVEL ${item.level}", p.surface2, icon = "lock", enabled = false) {}
                    item.price == 0 -> Go("TAKE IT", p.good) { GameStore.buy(item.id) }
                    else -> Go("${item.price}", if (save.coins >= item.price) p.good else p.surface2, coin = true, enabled = save.coins >= item.price) { GameStore.buy(item.id) }
                }
            }
        }
    }
}

@Composable
private fun Go(label: String, color: Color, icon: String? = null, coin: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    PixelButton(color, Modifier.heightIn(min = 52.dp), enabled = enabled, onClick = onClick) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) PixelIcon(icon)
            if (coin) { Text("BUY", style = px(11, if (enabled) onColor(color) else p.dim)); RoomIcon("coin_0") }
            Text(label, style = px(11, if (enabled) onColor(color) else p.dim))
        }
    }
}

@Composable
private fun Racks(save: GameSave, picked: String?, modifier: Modifier, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    val level = levelFor(save.xp)
    LazyVerticalGrid(
        GridCells.Adaptive(minSize = 100.dp), modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((title, wants) in RACKS) {
            item(span = { GridItemSpan(maxLineSpan) }, key = title) { Text(title, style = px(12, p.text), modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
            items(SHOP.filter(wants), key = { it.id }) { ItemCard(save, it, level, it.id == picked) { onPick(it.id) } }
        }
    }
}

@Composable
private fun ItemCard(save: GameSave, item: ShopItem, level: Int, picked: Boolean, onPick: () -> Unit) {
    val p = LocalPalette.current
    val mine = owns(save, item)
    val on = save.outfit[item.slot] == item.id || (item.type == ItemType.PLACE && save.place == item.ref)
    val locked = !mine && level < item.level
    Column(
        Modifier.selectable(picked, role = Role.Button, onClick = onPick)
            .drawBehind { pixelPanel(if (picked) p.surface2 else p.surface, if (picked) p.gold else lighten(p.surface2, 0.22f), darken(p.bg, 0.8f)) }
            .padding(8.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.height(72.dp), contentAlignment = Alignment.Center) {
            when (item.type) {
                ItemType.OUTFIT -> OutfitIcon(item.id, 72.dp)
                ItemType.PLACE -> PlaceThumb(item.ref)
                ItemType.TUNE -> PixelIcon("music", size = 64.dp, ramp = listOf("cyan", "green", "gold", "red").getOrNull(item.ref.toInt() - 6))
            }
        }
        Text(item.name, style = px(10, p.text), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                on -> { PixelIcon("check", size = 16.dp); Text("ON", style = px(10, p.good)) }
                mine -> Text("YOURS", style = px(10, p.good))
                locked -> { PixelIcon("lock", size = 16.dp); Text("LEVEL ${item.level}", style = px(10, p.dim)) }
                item.price == 0 -> Text("FREE", style = px(10, p.gold))
                else -> { RoomIcon("coin_0", size = 16.dp); Text("${item.price}", style = px(10, p.gold)) }
            }
        }
    }
}

/** A postcard of a place, painted off the main thread. */
@Composable
private fun PlaceThumb(name: String) {
    val img by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.Default) {
            val s = paintScene(44, 36, TimeOfDay.DUSK, placeOf(name), towers = 0)
            Bitmap.createBitmap(s.pixels, s.w, s.h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    Canvas(Modifier.size(88.dp, 72.dp)) { img?.let { drawSprite(it) } }
}
