package pl.sniadaniowcy.dostawy.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

object LocationHelper {
    fun currentLocation(context: Context, callback: (Location?) -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            callback(null)
            return
        }
        try {
            LocationServices.getFusedLocationProviderClient(context)
                .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener(callback)
                .addOnFailureListener { callback(null) }
        } catch (_: SecurityException) {
            callback(null)
        }
    }

    fun distanceMeters(
        userLat: Double,
        userLng: Double,
        companyLat: Double,
        companyLng: Double
    ): Float {
        val result = FloatArray(1)
        Location.distanceBetween(userLat, userLng, companyLat, companyLng, result)
        return result[0]
    }
}
