package pl.sniadaniowcy.dostawy

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import pl.sniadaniowcy.dostawy.data.Company
import pl.sniadaniowcy.dostawy.data.DeliveryOrder
import pl.sniadaniowcy.dostawy.data.TodayOrder
import pl.sniadaniowcy.dostawy.data.WorkEntry
import pl.sniadaniowcy.dostawy.data.WageSettings
import pl.sniadaniowcy.dostawy.geofence.GeofenceManager

data class UiState(
    val companies: List<Company> = emptyList(),
    val ordersByCompany: Map<Long, List<DeliveryOrder>> = emptyMap(),
    val todayOrders: List<TodayOrder> = emptyList(),
    val workEntries: List<WorkEntry> = emptyList(),
    val wageSettings: WageSettings = WageSettings()
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = (app as DeliveryApp).repository
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val companies = repository.companies()
            val orders = buildMap { companies.forEach { c -> put(c.id, repository.orders(c.id)) } }
            val today = repository.todayOrders()
            val workEntries = repository.workEntries()
            val wageSettings = repository.wageSettings()
            _state.value = UiState(companies, orders, today, workEntries, wageSettings)
            GeofenceManager.refreshAll(getApplication(), companies)
        }
    }

    fun saveCompany(company: Company, onDone: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = if (company.id == 0L) repository.addCompany(company) else { repository.updateCompany(company); company.id }
            refresh(); onDone(id)
        }
    }

    fun deleteCompany(id: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch { repository.deleteCompany(id); refresh(); onDone() }
    }

    fun moveCompany(id: Long, direction: Int) {
        viewModelScope.launch { repository.moveCompany(id, direction); refresh() }
    }

    fun saveOrder(order: DeliveryOrder, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (order.id == 0L) repository.addOrder(order) else repository.updateOrder(order)
            refresh()
            onDone()
        }
    }

    fun addOrder(order: DeliveryOrder, onDone: () -> Unit = {}) = saveOrder(order, onDone)

    fun setDelivered(orderId: Long, delivered: Boolean) {
        viewModelScope.launch { repository.setDelivered(orderId, delivered); refresh() }
    }

    fun setRecurringActive(orderId: Long, active: Boolean) {
        viewModelScope.launch { repository.setRecurringActive(orderId, active); refresh() }
    }

    fun setPackedToday(orderId: Long, packed: Boolean) {
        viewModelScope.launch { repository.setPackedToday(orderId, packed); refresh() }
    }

    fun setDeliveredToday(orderId: Long, delivered: Boolean) {
        viewModelScope.launch { repository.setDeliveredToday(orderId, delivered); refresh() }
    }

    fun deleteOrder(orderId: Long) {
        viewModelScope.launch { repository.deleteOrder(orderId); refresh() }
    }

    fun saveWorkEntry(entry: WorkEntry, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (entry.id == 0L) repository.addWorkEntry(entry) else repository.updateWorkEntry(entry)
            refresh()
            onDone()
        }
    }

    fun addWorkEntry(entry: WorkEntry, onDone: () -> Unit = {}) = saveWorkEntry(entry, onDone)

    fun deleteWorkEntry(id: Long) {
        viewModelScope.launch { repository.deleteWorkEntry(id); refresh() }
    }

    fun saveWageSettings(settings: WageSettings) {
        viewModelScope.launch { repository.saveWageSettings(settings); refresh() }
    }
}
