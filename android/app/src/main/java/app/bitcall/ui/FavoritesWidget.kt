package app.bitcall.ui

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.view.View
import android.widget.RemoteViews
import app.bitcall.R
import app.bitcall.data.Contact
import app.bitcall.data.ContactsRepo
import app.bitcall.telecom.MissedCalls
import kotlinx.coroutines.runBlocking

/** Home-screen widget: your first four ★ favourites as pixel sprites. Tap one to call. */
class FavoritesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val faves = if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
            runBlocking { ContactsRepo.all(context) }.filter { it.starred }.take(4) else emptyList()
        val views = RemoteViews(context.packageName, R.layout.widget_favorites)
        val slots = listOf(R.id.slot0, R.id.slot1, R.id.slot2, R.id.slot3)
        val imgs = listOf(R.id.img0, R.id.img1, R.id.img2, R.id.img3)
        val names = listOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        for (i in 0 until 4) {
            val c = faves.getOrNull(i)
            if (c == null) {
                views.setViewVisibility(slots[i], if (i == 0 && faves.isEmpty()) View.VISIBLE else View.INVISIBLE)
                if (i == 0 && faves.isEmpty()) views.setTextViewText(names[0], "Star a contact ☆")
                continue
            }
            views.setViewVisibility(slots[i], View.VISIBLE)
            views.setImageViewBitmap(imgs[i], SpriteBitmaps.forContact(context, c, 96))
            views.setTextViewText(names[i], c.name.substringBefore(' '))
            views.setOnClickPendingIntent(slots[i], MissedCalls.callIntent(context, c.primary, 100 + i))
        }
        manager.updateAppWidget(ids, views)
    }

    companion object {
        /** Redraw every placed widget (called when favourites change). */
        fun refresh(context: Context) {
            val m = AppWidgetManager.getInstance(context)
            val ids = m.getAppWidgetIds(ComponentName(context, FavoritesWidget::class.java))
            if (ids.isNotEmpty()) context.sendBroadcast(
                Intent(context, FavoritesWidget::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            )
        }
    }
}

/** Long-press the app icon: your top three favourites, one tap to call. */
object FavoriteShortcuts {
    fun update(context: Context, favorites: List<Contact>) {
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = favorites.take(3).map { c ->
            ShortcutInfo.Builder(context, "fav-${c.id}")
                .setShortLabel(c.name.substringBefore(' '))
                .setLongLabel("Call ${c.name}")
                .setIcon(Icon.createWithBitmap(SpriteBitmaps.forContact(context, c, 144)))
                .setIntent(
                    Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_CALL_NUMBER)
                        .putExtra(MainActivity.EXTRA_NUMBER, c.primary),
                )
                .build()
        }
        runCatching { sm.dynamicShortcuts = shortcuts }
    }
}
