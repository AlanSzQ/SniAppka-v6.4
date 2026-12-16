package pl.sniadaniowcy.dostawy.geofence

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import pl.sniadaniowcy.dostawy.data.Company

object GeofenceManager {
    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java)
        return PendingIntent.getBroadcast(context, 6100, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }

    private fun geofence(company: Company) = Geofence.Builder()
        .setRequestId("company_${company.id}")
        .setCircularRegion(company.latitude, company.longitude, company.radiusMeters)
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
        .build()

    fun refreshAll(context: Context, companies: List<Company>, onResult: ((Boolean) -> Unit)? = null) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            onResult?.invoke(false); return
        }
        val client = LocationServices.getGeofencingClient(context)
        val pi = pendingIntent(context)
        client.removeGeofences(pi).addOnCompleteListener {
            if (companies.isEmpty()) { onResult?.invoke(true); return@addOnCompleteListener }
            val request = GeofencingRequest.Builder()
                // Bez INITIAL_TRIGGER_ENTER: odświeżenie strefy nie wysyła powiadomienia,
                // jeśli użytkownik już stoi przy firmie. Alert pojawia się dopiero po nowym wejściu.
                .addGeofences(companies.take(100).map(::geofence))
                .build()
            try {
                client.addGeofences(request, pi)
                    .addOnSuccessListener { onResult?.invoke(true) }
                    .addOnFailureListener { onResult?.invoke(false) }
            } catch (_: SecurityException) { onResult?.invoke(false) }
        }
    }
}
