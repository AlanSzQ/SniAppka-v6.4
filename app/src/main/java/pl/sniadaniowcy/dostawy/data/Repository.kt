package pl.sniadaniowcy.dostawy.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Repository(private val db: AppDatabase) {
    suspend fun companies() = withContext(Dispatchers.IO) { db.getCompanies() }
    suspend fun company(id: Long) = withContext(Dispatchers.IO) { db.getCompany(id) }
    suspend fun orders(companyId: Long) = withContext(Dispatchers.IO) { db.getOrders(companyId, includeDelivered = false) }
    suspend fun todayOrders() = withContext(Dispatchers.IO) { db.getTodayOrders() }
    suspend fun activeOrderCount(companyId: Long) = withContext(Dispatchers.IO) { db.activeOrderCountToday(companyId) }
    suspend fun addCompany(c: Company) = withContext(Dispatchers.IO) { db.insertCompany(c) }
    suspend fun updateCompany(c: Company) = withContext(Dispatchers.IO) { db.updateCompany(c) }
    suspend fun deleteCompany(id: Long) = withContext(Dispatchers.IO) { db.deleteCompany(id) }
    suspend fun moveCompany(id: Long, direction: Int) = withContext(Dispatchers.IO) { db.moveCompany(id, direction) }
    suspend fun addOrder(o: DeliveryOrder) = withContext(Dispatchers.IO) { db.insertOrder(o) }
    suspend fun updateOrder(o: DeliveryOrder) = withContext(Dispatchers.IO) { db.updateOrder(o) }
    suspend fun setDelivered(id: Long, delivered: Boolean) = withContext(Dispatchers.IO) { db.setOrderDelivered(id, delivered) }
    suspend fun setRecurringActive(id: Long, active: Boolean) = withContext(Dispatchers.IO) { db.setRecurringActive(id, active) }
    suspend fun setPackedToday(id: Long, packed: Boolean) = withContext(Dispatchers.IO) { db.setPackedToday(id, packed) }
    suspend fun setDeliveredToday(id: Long, delivered: Boolean) = withContext(Dispatchers.IO) { db.setDeliveredToday(id, delivered) }
    suspend fun deleteOrder(id: Long) = withContext(Dispatchers.IO) { db.deleteOrder(id) }
    suspend fun workEntries() = withContext(Dispatchers.IO) { db.getWorkEntries() }
    suspend fun wageSettings() = withContext(Dispatchers.IO) { db.getWageSettings() }
    suspend fun addWorkEntry(entry: WorkEntry) = withContext(Dispatchers.IO) { db.insertWorkEntry(entry) }
    suspend fun updateWorkEntry(entry: WorkEntry) = withContext(Dispatchers.IO) { db.updateWorkEntry(entry) }
    suspend fun deleteWorkEntry(id: Long) = withContext(Dispatchers.IO) { db.deleteWorkEntry(id) }
    suspend fun saveWageSettings(settings: WageSettings) = withContext(Dispatchers.IO) { db.saveWageSettings(settings) }
}
