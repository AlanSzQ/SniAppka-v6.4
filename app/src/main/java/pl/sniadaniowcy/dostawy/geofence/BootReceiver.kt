package pl.sniadaniowcy.dostawy.geofence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import pl.sniadaniowcy.dostawy.DeliveryApp

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val app = context.applicationContext as DeliveryApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val companies = app.database.getCompanies()
                GeofenceManager.refreshAll(context, companies)
            } finally {
                pending.finish()
            }
        }
    }
}
