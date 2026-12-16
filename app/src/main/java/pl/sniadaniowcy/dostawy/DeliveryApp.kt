package pl.sniadaniowcy.dostawy

import android.app.Application
import org.osmdroid.config.Configuration
import pl.sniadaniowcy.dostawy.data.AppDatabase
import pl.sniadaniowcy.dostawy.data.Repository
import pl.sniadaniowcy.dostawy.geofence.NotificationHelper

class DeliveryApp : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().userAgentValue = packageName
        database = AppDatabase(this)
        repository = Repository(database)
        NotificationHelper.createChannel(this)
    }
}
