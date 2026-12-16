package pl.sniadaniowcy.dostawy.data

import java.time.DayOfWeek
import java.time.LocalDate

data class Company(
    val id: Long = 0,
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 50f
)

data class DeliveryOrder(
    val id: Long = 0,
    val companyId: Long,
    val title: String,
    val details: String,
    val createdAt: Long = System.currentTimeMillis(),
    val deliveredAt: Long? = null,
    val recurrenceDays: Set<Int> = emptySet(),
    val scheduledDate: LocalDate? = null,
    val active: Boolean = true
) {
    val isRecurring: Boolean get() = recurrenceDays.isNotEmpty()
    val isDelivered: Boolean get() = !isRecurring && deliveredAt != null

    fun occursOn(date: LocalDate): Boolean {
        if (!active) return false
        if (!isRecurring) {
            if (deliveredAt != null) return false
            return scheduledDate?.let { it == date } ?: true
        }
        return recurrenceDays.contains(date.dayOfWeek.value)
    }
}

data class TodayOrder(
    val order: DeliveryOrder,
    val company: Company,
    val packed: Boolean = false,
    val deliveredToday: Boolean = false
)

fun weekdayShort(day: Int): String = when (day) {
    DayOfWeek.MONDAY.value -> "Pon"
    DayOfWeek.TUESDAY.value -> "Wt"
    DayOfWeek.WEDNESDAY.value -> "Śr"
    DayOfWeek.THURSDAY.value -> "Czw"
    DayOfWeek.FRIDAY.value -> "Pt"
    DayOfWeek.SATURDAY.value -> "Sob"
    DayOfWeek.SUNDAY.value -> "Nd"
    else -> "?"
}

data class WageSettings(
    val basePay: Double = 200.0,
    val baseHours: Double = 6.0,
    val vacationDays: Int = 26
) {
    val hourlyRate: Double get() = if (baseHours > 0) basePay / baseHours else 0.0
}

data class WorkEntry(
    val id: Long = 0,
    val date: LocalDate,
    val basePay: Double,
    val baseHours: Double,
    val startMinutes: Int,
    val endMinutes: Int,
    val commissions: List<Double> = emptyList(),
    val overtimeReason: String = "",
    val homeWorkMinutes: Int = 0,
    val isVacation: Boolean = false
) {
    val workedMinutes: Int get() = if (isVacation) 0 else (endMinutes - startMinutes).coerceAtLeast(0)
    val baseMinutes: Int get() = (baseHours * 60.0).toInt()
    val overtimeMinutes: Int get() = if (isVacation) 0 else (workedMinutes - baseMinutes).coerceAtLeast(0)
    val hourlyRate: Double get() = if (baseHours > 0) basePay / baseHours else 0.0
    val overtimePay: Double get() = overtimeMinutes / 60.0 * hourlyRate
    val homeWorkPay: Double get() = if (isVacation) 0.0 else homeWorkMinutes / 60.0 * hourlyRate
    val commissionTotal: Double get() = if (isVacation) 0.0 else commissions.sum()
    val totalPay: Double get() = basePay + commissionTotal + overtimePay + homeWorkPay
}
