package app.bitcall

import android.app.Application
import app.bitcall.assist.Sfx
import app.bitcall.data.NotesStore
import app.bitcall.data.Settings
import app.bitcall.game.GameStore
import app.bitcall.game.ItemType
import app.bitcall.telecom.CallNotifications

class BitcallApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        NotesStore.init(this)
        CallNotifications.createChannels(this)
        app.bitcall.ui.Sprites.init(this)
        startGame()
    }

    /** Bit's game listens to the app from here; nothing in it can hold up a call. */
    private fun startGame() {
        GameStore.init(this)
        GameStore.sfx = { id ->
            when (id) {
                "coin" -> Sfx.coin(this)
                "quest" -> Sfx.quest(this)
                "levelUp" -> Sfx.levelUp(this)
                "buy" -> Sfx.buy(this)
                "pat" -> Sfx.pat(this)
            }
        }
        GameStore.onUnlock = { item ->
            if (item.type == ItemType.PLACE) Settings.update { it.copy(scenePlace = item.ref) }
        }
    }
}
