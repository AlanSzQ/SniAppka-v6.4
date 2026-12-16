package pl.sniadaniowcy.dostawy.geofence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import pl.sniadaniowcy.dostawy.DeliveryApp

class GeofenceBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError() || event.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val pending = goAsync()
        val app = context.applicationContext as DeliveryApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
                event.triggeringGeofences.orEmpty().forEach { geofence ->
                    val id = geofence.requestId.removePrefix("company_").toLongOrNull() ?: return@forEach
                    val company = app.database.getCompany(id) ?: return@forEach
                    val today = java.time.LocalDate.now()
                    val count = app.database.getOrders(id).count { order ->
                        order.occursOn(today) &&
                            (if (order.isRecurring) !app.database.getDailyStatus(order.id, today).second else order.deliveredAt == null) &&
                            NotificationHelper.isOrderNotificationEnabled(context, id, order.title, order.details)
                    }
                    if (count > 0) NotificationHelper.notifyCompany(context, company, count)
                }
            } finally { pending.finish() }
        }
    }
}
