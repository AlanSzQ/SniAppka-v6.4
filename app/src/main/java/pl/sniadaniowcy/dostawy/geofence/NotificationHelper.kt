package pl.sniadaniowcy.dostawy.geofence

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import pl.sniadaniowcy.dostawy.MainActivity
import pl.sniadaniowcy.dostawy.R
import pl.sniadaniowcy.dostawy.data.Company
import kotlin.math.abs

data class NotificationSoundOption(val uri: String, val label: String)

object NotificationHelper {
    private const val CHANNEL_PREFIX = "deliveries_nearby_sound_v2_"
    private const val PREFS = "notification_settings"
    private const val KEY_SOUND_URI = "sound_uri"
    private const val KEY_SOUND_LABEL = "sound_label"

    private fun orderNotificationKey(companyId: Long, title: String, details: String): String =
        "$companyId|${title.trim()}|${details.trim()}"

    fun isOrderNotificationEnabled(context: Context, companyId: Long, title: String, details: String): Boolean {
        val key = orderNotificationKey(companyId, title, details)
        return !context.getSharedPreferences("order_notification_preferences", Context.MODE_PRIVATE)
            .getStringSet("disabled_orders", emptySet()).orEmpty().contains(key)
    }

    fun setOrderNotificationEnabled(context: Context, companyId: Long, title: String, details: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences("order_notification_preferences", Context.MODE_PRIVATE)
        val disabled = prefs.getStringSet("disabled_orders", emptySet()).orEmpty().toMutableSet()
        val key = orderNotificationKey(companyId, title, details)
        if (enabled) disabled.remove(key) else disabled.add(key)
        prefs.edit().putStringSet("disabled_orders", disabled).apply()
    }

    fun availableSystemSounds(context: Context, limit: Int = 5): List<NotificationSoundOption> {
        val result = mutableListOf<NotificationSoundOption>()
        try {
            val manager = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_NOTIFICATION) }
            manager.cursor.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: "Dźwięk ${result.size + 1}"
                    val base = cursor.getString(RingtoneManager.URI_COLUMN_INDEX) ?: continue
                    val id = cursor.getString(RingtoneManager.ID_COLUMN_INDEX) ?: continue
                    val uri = Uri.withAppendedPath(Uri.parse(base), id).toString()
                    if (result.none { it.uri == uri }) result += NotificationSoundOption(uri, title)
                }
            }
        } catch (_: Exception) { }

        if (result.isEmpty()) {
            val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (defaultUri != null) result += NotificationSoundOption(defaultUri.toString(), "Domyślny dźwięk telefonu")
        }
        return result.take(limit)
    }

    fun selectedSound(context: Context): NotificationSoundOption {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedUri = prefs.getString(KEY_SOUND_URI, null)
        val storedLabel = prefs.getString(KEY_SOUND_LABEL, null)
        if (!storedUri.isNullOrBlank()) return NotificationSoundOption(storedUri, storedLabel ?: "Wybrany dźwięk")

        val first = availableSystemSounds(context, 1).firstOrNull()
        return first ?: NotificationSoundOption(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString().orEmpty(),
            "Domyślny dźwięk telefonu"
        )
    }

    fun selectSound(context: Context, option: NotificationSoundOption) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SOUND_URI, option.uri)
            .putString(KEY_SOUND_LABEL, option.label)
            .apply()
        ensureChannel(context, option)
    }

    fun previewSound(context: Context, option: NotificationSoundOption) {
        try {
            val uri = Uri.parse(option.uri)
            RingtoneManager.getRingtone(context, uri)?.play()
        } catch (_: Exception) { }
    }

    fun createChannel(context: Context) {
        ensureChannel(context, selectedSound(context))
    }

    private fun channelId(option: NotificationSoundOption): String = CHANNEL_PREFIX + abs(option.uri.hashCode())

    private fun ensureChannel(context: Context, option: NotificationSoundOption): String {
        val id = channelId(option)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(id) == null) {
            val audio = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val channel = NotificationChannel(id, "Dostawy w pobliżu • ${option.label}", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Powiadomienia o aktywnych zamówieniach przy firmach"
                if (option.uri.isNotBlank()) setSound(Uri.parse(option.uri), audio)
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
        return id
    }

    fun notifyCompany(context: Context, company: Company, activeCount: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }

        val prefs = context.getSharedPreferences("notification_cooldown", Context.MODE_PRIVATE)
        val last = prefs.getLong("company_${company.id}", 0L)
        if (System.currentTimeMillis() - last < 30 * 60 * 1000L) return
        prefs.edit().putLong("company_${company.id}", System.currentTimeMillis()).apply()

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("open_company_id", company.id)
            putExtra("open_company_today_only", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            company.id.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = if (activeCount == 1) "1 aktywne zamówienie" else "$activeCount aktywne zamówienia"
        val sound = selectedSound(context)
        val channelId = ensureChannel(context, sound)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Masz tutaj dostawę! • ${company.name}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\nDotknij, aby zobaczyć szczegóły."))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        NotificationManagerCompat.from(context).notify(7000 + company.id.toInt(), notification)
    }
}
