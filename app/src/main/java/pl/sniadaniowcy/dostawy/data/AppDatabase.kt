package pl.sniadaniowcy.dostawy.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

class AppDatabase(context: Context) : SQLiteOpenHelper(context, "sniadaniowcy_dostawy.db", null, 7) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE companies(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                address TEXT NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                radius REAL NOT NULL DEFAULT 50,
                sort_order INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE orders(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                company_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                details TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                delivered_at INTEGER,
                recurrence_days TEXT NOT NULL DEFAULT '',
                scheduled_date TEXT,
                active INTEGER NOT NULL DEFAULT 1,
                FOREIGN KEY(company_id) REFERENCES companies(id) ON DELETE CASCADE
            )
        """.trimIndent())

        createDailyStatus(db)
        createWorkTables(db)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE orders ADD COLUMN recurrence_days TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE orders ADD COLUMN active INTEGER NOT NULL DEFAULT 1")
            createDailyStatus(db)
        }
        if (oldVersion < 3) {
            createWorkTables(db)
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE companies ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
            readableCompanyIdsAlphabetically(db).forEachIndexed { index, id ->
                val v = ContentValues().apply { put("sort_order", index) }
                db.update("companies", v, "id=?", arrayOf(id.toString()))
            }
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE orders ADD COLUMN scheduled_date TEXT")
        }
        if (oldVersion in 3..5) {
            db.execSQL("ALTER TABLE work_entries ADD COLUMN home_work_minutes INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion in 3..6) {
            db.execSQL("ALTER TABLE work_entries ADD COLUMN is_vacation INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun createDailyStatus(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS daily_status(
                order_id INTEGER NOT NULL,
                date TEXT NOT NULL,
                packed INTEGER NOT NULL DEFAULT 0,
                delivered INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(order_id, date),
                FOREIGN KEY(order_id) REFERENCES orders(id) ON DELETE CASCADE
            )
        """.trimIndent())
    }


    private fun createWorkTables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS work_entries(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT NOT NULL,
                base_pay REAL NOT NULL,
                base_hours REAL NOT NULL,
                start_minutes INTEGER NOT NULL,
                end_minutes INTEGER NOT NULL,
                commissions TEXT NOT NULL DEFAULT '',
                overtime_reason TEXT NOT NULL DEFAULT '',
                home_work_minutes INTEGER NOT NULL DEFAULT 0,
                is_vacation INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS app_settings(
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
        """.trimIndent())
    }

    fun insertCompany(company: Company): Long {
        val nextOrder = readableDatabase.rawQuery("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM companies", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val v = ContentValues().apply {
            put("name", company.name)
            put("address", company.address)
            put("latitude", company.latitude)
            put("longitude", company.longitude)
            put("radius", company.radiusMeters)
            put("sort_order", nextOrder)
        }
        return writableDatabase.insertOrThrow("companies", null, v)
    }

    fun updateCompany(company: Company) {
        val v = ContentValues().apply {
            put("name", company.name)
            put("address", company.address)
            put("latitude", company.latitude)
            put("longitude", company.longitude)
            put("radius", company.radiusMeters)
        }
        writableDatabase.update("companies", v, "id=?", arrayOf(company.id.toString()))
    }

    fun deleteCompany(id: Long) {
        writableDatabase.delete("companies", "id=?", arrayOf(id.toString()))
    }

    fun getCompanies(): List<Company> {
        val out = mutableListOf<Company>()
        readableDatabase.rawQuery(
            "SELECT id,name,address,latitude,longitude,radius FROM companies ORDER BY sort_order ASC, name COLLATE NOCASE",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += Company(c.getLong(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4), c.getFloat(5))
            }
        }
        return out
    }

    fun getCompany(id: Long): Company? {
        readableDatabase.rawQuery(
            "SELECT id,name,address,latitude,longitude,radius FROM companies WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return Company(c.getLong(0), c.getString(1), c.getString(2), c.getDouble(3), c.getDouble(4), c.getFloat(5))
        }
    }

    private fun readableCompanyIdsAlphabetically(db: SQLiteDatabase = readableDatabase): List<Long> {
        val ids = mutableListOf<Long>()
        db.rawQuery("SELECT id FROM companies ORDER BY name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) ids += c.getLong(0)
        }
        return ids
    }

    fun moveCompany(id: Long, direction: Int) {
        if (direction == 0) return
        val db = writableDatabase
        val ids = mutableListOf<Long>()
        db.rawQuery("SELECT id FROM companies ORDER BY sort_order ASC, name COLLATE NOCASE", null).use { c ->
            while (c.moveToNext()) ids += c.getLong(0)
        }
        val from = ids.indexOf(id)
        if (from < 0) return
        val to = (from + direction).coerceIn(0, ids.lastIndex)
        if (from == to) return
        val moved = ids.removeAt(from)
        ids.add(to, moved)
        db.beginTransaction()
        try {
            ids.forEachIndexed { index, companyId ->
                val v = ContentValues().apply { put("sort_order", index) }
                db.update("companies", v, "id=?", arrayOf(companyId.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun insertOrder(order: DeliveryOrder): Long {
        val v = ContentValues().apply {
            put("company_id", order.companyId)
            put("title", order.title)
            put("details", order.details)
            put("created_at", order.createdAt)
            if (order.deliveredAt == null) putNull("delivered_at") else put("delivered_at", order.deliveredAt)
            put("recurrence_days", encodeDays(order.recurrenceDays))
            if (order.scheduledDate == null) putNull("scheduled_date") else put("scheduled_date", order.scheduledDate.toString())
            put("active", if (order.active) 1 else 0)
        }
        return writableDatabase.insertOrThrow("orders", null, v)
    }

    fun updateOrder(order: DeliveryOrder) {
        val v = ContentValues().apply {
            put("company_id", order.companyId)
            put("title", order.title)
            put("details", order.details)
            put("created_at", order.createdAt)
            if (order.deliveredAt == null) putNull("delivered_at") else put("delivered_at", order.deliveredAt)
            put("recurrence_days", encodeDays(order.recurrenceDays))
            if (order.scheduledDate == null) putNull("scheduled_date") else put("scheduled_date", order.scheduledDate.toString())
            put("active", if (order.active) 1 else 0)
        }
        writableDatabase.update("orders", v, "id=?", arrayOf(order.id.toString()))
    }

    fun deleteOrder(id: Long) {
        writableDatabase.delete("orders", "id=?", arrayOf(id.toString()))
    }

    fun setOrderDelivered(id: Long, delivered: Boolean) {
        val v = ContentValues().apply {
            if (delivered) put("delivered_at", System.currentTimeMillis()) else putNull("delivered_at")
        }
        writableDatabase.update("orders", v, "id=?", arrayOf(id.toString()))
    }

    fun setRecurringActive(id: Long, active: Boolean) {
        val v = ContentValues().apply { put("active", if (active) 1 else 0) }
        writableDatabase.update("orders", v, "id=?", arrayOf(id.toString()))
    }

    fun getOrders(companyId: Long, includeDelivered: Boolean = true): List<DeliveryOrder> {
        val where = if (includeDelivered) "company_id=?" else "company_id=? AND (recurrence_days<>'' OR delivered_at IS NULL)"
        val out = mutableListOf<DeliveryOrder>()
        readableDatabase.rawQuery(
            "SELECT id,company_id,title,details,created_at,delivered_at,recurrence_days,scheduled_date,active FROM orders WHERE $where ORDER BY recurrence_days<>'' DESC, delivered_at IS NOT NULL, created_at DESC",
            arrayOf(companyId.toString())
        ).use { c ->
            while (c.moveToNext()) out += orderFromCursor(c)
        }
        return out
    }

    fun getAllOrders(): List<DeliveryOrder> {
        val out = mutableListOf<DeliveryOrder>()
        readableDatabase.rawQuery(
            "SELECT id,company_id,title,details,created_at,delivered_at,recurrence_days,scheduled_date,active FROM orders ORDER BY created_at DESC",
            null
        ).use { c -> while (c.moveToNext()) out += orderFromCursor(c) }
        return out
    }

    private fun orderFromCursor(c: android.database.Cursor) = DeliveryOrder(
        id = c.getLong(0),
        companyId = c.getLong(1),
        title = c.getString(2),
        details = c.getString(3),
        createdAt = c.getLong(4),
        deliveredAt = if (c.isNull(5)) null else c.getLong(5),
        recurrenceDays = decodeDays(c.getString(6)),
        scheduledDate = if (c.isNull(7)) null else runCatching { LocalDate.parse(c.getString(7)) }.getOrNull(),
        active = c.getInt(8) != 0
    )

    fun getTodayOrders(date: LocalDate = LocalDate.now()): List<TodayOrder> {
        val companyList = getCompanies()
        val companies = companyList.associateBy { it.id }
        val orderIndex = companyList.mapIndexed { index, company -> company.id to index }.toMap()
        return getAllOrders().mapNotNull { order ->
            if (!order.occursOn(date)) return@mapNotNull null
            val company = companies[order.companyId] ?: return@mapNotNull null
            val status = getDailyStatus(order.id, date)
            TodayOrder(order, company, status.first, status.second)
        }.filter { !it.deliveredToday }
            .sortedWith(compareBy<TodayOrder> { orderIndex[it.company.id] ?: Int.MAX_VALUE }.thenBy { it.order.title.lowercase() })
    }

    fun activeOrderCountToday(companyId: Long, date: LocalDate = LocalDate.now()): Int {
        return getOrders(companyId).count { order ->
            if (!order.occursOn(date)) return@count false
            if (order.isRecurring) !getDailyStatus(order.id, date).second else order.deliveredAt == null
        }
    }

    fun setPackedToday(orderId: Long, packed: Boolean, date: LocalDate = LocalDate.now()) {
        upsertDailyStatus(orderId, date, packed = packed, delivered = null)
    }

    fun setDeliveredToday(orderId: Long, delivered: Boolean, date: LocalDate = LocalDate.now()) {
        upsertDailyStatus(orderId, date, packed = null, delivered = delivered)
    }

    fun getDailyStatus(orderId: Long, date: LocalDate): Pair<Boolean, Boolean> {
        readableDatabase.rawQuery(
            "SELECT packed,delivered FROM daily_status WHERE order_id=? AND date=?",
            arrayOf(orderId.toString(), date.toString())
        ).use { c ->
            if (!c.moveToFirst()) return false to false
            return (c.getInt(0) != 0) to (c.getInt(1) != 0)
        }
    }

    private fun upsertDailyStatus(orderId: Long, date: LocalDate, packed: Boolean?, delivered: Boolean?) {
        val current = getDailyStatus(orderId, date)
        val v = ContentValues().apply {
            put("order_id", orderId)
            put("date", date.toString())
            put("packed", if (packed ?: current.first) 1 else 0)
            put("delivered", if (delivered ?: current.second) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("daily_status", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getWageSettings(): WageSettings {
        var basePay = 200.0
        var baseHours = 6.0
        var vacationDays = 26
        readableDatabase.rawQuery("SELECT key,value FROM app_settings WHERE key IN ('base_pay','base_hours','vacation_days')", null).use { c ->
            while (c.moveToNext()) {
                when (c.getString(0)) {
                    "base_pay" -> basePay = c.getString(1).toDoubleOrNull() ?: basePay
                    "base_hours" -> baseHours = c.getString(1).toDoubleOrNull() ?: baseHours
                    "vacation_days" -> vacationDays = c.getString(1).toIntOrNull() ?: vacationDays
                }
            }
        }
        return WageSettings(basePay, baseHours, vacationDays)
    }

    fun saveWageSettings(settings: WageSettings) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            fun putSetting(key: String, value: String) {
                val v = ContentValues().apply { put("key", key); put("value", value) }
                db.insertWithOnConflict("app_settings", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            putSetting("base_pay", settings.basePay.toString())
            putSetting("base_hours", settings.baseHours.toString())
            putSetting("vacation_days", settings.vacationDays.toString())
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun insertWorkEntry(entry: WorkEntry): Long {
        val v = ContentValues().apply {
            put("date", entry.date.toString())
            put("base_pay", entry.basePay)
            put("base_hours", entry.baseHours)
            put("start_minutes", entry.startMinutes)
            put("end_minutes", entry.endMinutes)
            put("commissions", entry.commissions.joinToString(","))
            put("overtime_reason", entry.overtimeReason)
            put("home_work_minutes", entry.homeWorkMinutes)
            put("is_vacation", if (entry.isVacation) 1 else 0)
        }
        return writableDatabase.insertOrThrow("work_entries", null, v)
    }

    fun updateWorkEntry(entry: WorkEntry) {
        val v = ContentValues().apply {
            put("date", entry.date.toString())
            put("base_pay", entry.basePay)
            put("base_hours", entry.baseHours)
            put("start_minutes", entry.startMinutes)
            put("end_minutes", entry.endMinutes)
            put("commissions", entry.commissions.joinToString(","))
            put("overtime_reason", entry.overtimeReason)
            put("home_work_minutes", entry.homeWorkMinutes)
            put("is_vacation", if (entry.isVacation) 1 else 0)
        }
        writableDatabase.update("work_entries", v, "id=?", arrayOf(entry.id.toString()))
    }

    fun deleteWorkEntry(id: Long) {
        writableDatabase.delete("work_entries", "id=?", arrayOf(id.toString()))
    }

    fun getWorkEntries(): List<WorkEntry> {
        val out = mutableListOf<WorkEntry>()
        readableDatabase.rawQuery(
            "SELECT id,date,base_pay,base_hours,start_minutes,end_minutes,commissions,overtime_reason,home_work_minutes,is_vacation FROM work_entries ORDER BY date DESC,id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += WorkEntry(
                    id = c.getLong(0),
                    date = LocalDate.parse(c.getString(1)),
                    basePay = c.getDouble(2),
                    baseHours = c.getDouble(3),
                    startMinutes = c.getInt(4),
                    endMinutes = c.getInt(5),
                    commissions = c.getString(6).split(',').mapNotNull { it.trim().toDoubleOrNull() },
                    overtimeReason = c.getString(7),
                    homeWorkMinutes = c.getInt(8),
                    isVacation = c.getInt(9) != 0
                )
            }
        }
        return out
    }

    private fun encodeDays(days: Set<Int>) = days.sorted().joinToString(",")
    private fun decodeDays(value: String?): Set<Int> = value.orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet()
}
