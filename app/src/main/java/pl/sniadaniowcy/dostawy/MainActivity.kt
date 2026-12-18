package pl.sniadaniowcy.dostawy

import android.Manifest
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.common.api.ResolvableApiException
import android.provider.OpenableColumns
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import pl.sniadaniowcy.dostawy.data.Company
import pl.sniadaniowcy.dostawy.data.DeliveryOrder
import pl.sniadaniowcy.dostawy.data.TodayOrder
import pl.sniadaniowcy.dostawy.data.WorkEntry
import pl.sniadaniowcy.dostawy.data.WageSettings
import pl.sniadaniowcy.dostawy.data.weekdayShort
import pl.sniadaniowcy.dostawy.geofence.GeofenceManager
import pl.sniadaniowcy.dostawy.geofence.NotificationHelper
import pl.sniadaniowcy.dostawy.geofence.NotificationSoundOption
import pl.sniadaniowcy.dostawy.location.LocationHelper
import pl.sniadaniowcy.dostawy.ui.*
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.roundToInt

private val CleanMapTileSource = TileSourceFactory.MAPNIK

private data class WeatherHour(
    val hourLabel: String,
    val temperature: Double,
    val precipitationProbability: Int,
    val weatherCode: Int,
    val cloudCover: Int
)

private data class WeatherSummary(
    val hours: List<WeatherHour>
)

private data class LooseNote(
    val id: Long,
    val title: String,
    val text: String,
    val updatedAt: Long
)

private data class CommissionRate(val companyName: String, val rate: Double)

private fun loadCommissionRates(context: Context): List<CommissionRate> = runCatching {
    val raw = context.getSharedPreferences("earnings_commissions", Context.MODE_PRIVATE).getString("rates", "[]") ?: "[]"
    val array = JSONArray(raw)
    (0 until array.length()).mapNotNull { i ->
        val item = array.getJSONObject(i)
        val name = item.optString("name").trim()
        val rate = item.optDouble("rate", -1.0)
        if (name.isNotBlank() && rate >= 0.0) CommissionRate(name, rate) else null
    }
}.getOrDefault(emptyList())

private fun saveCommissionRates(context: Context, rates: List<CommissionRate>) {
    val array = JSONArray()
    rates.forEach { rate -> array.put(JSONObject().put("name", rate.companyName).put("rate", rate.rate)) }
    context.getSharedPreferences("earnings_commissions", Context.MODE_PRIVATE).edit().putString("rates", array.toString()).apply()
}

private data class InvoiceProduct(
    val id: Long,
    val category: String,
    val price: Double
)

private data class InvoiceLine(
    val category: String,
    val price: Double,
    val quantity: Int
)

private data class InvoiceRecord(
    val id: Long,
    val timestamp: Long,
    val lines: List<InvoiceLine>
)

private fun defaultInvoiceProducts(): List<InvoiceProduct> {
    val values = listOf(
        "Słodka bułka" to 6.5,
        "Napój" to 9.0,
        "Sałatka" to 11.0,
        "Deser" to 11.0,
        "Kanapka" to 12.0,
        "Deser" to 12.0,
        "Kanapka" to 13.0,
        "Zupa" to 13.0,
        "Deser" to 13.0,
        "Kanapka" to 14.0,
        "Kanapka" to 15.0,
        "Burger" to 18.0,
        "Tortilla" to 18.0,
        "Obiad" to 20.0,
        "Sałatka" to 20.0,
        "Obiad" to 21.0,
        "Obiad" to 22.0,
        "Sałatka" to 22.0,
        "Sałatka" to 23.0,
        "Obiad" to 25.0,
        "Obiad" to 27.0,
        "Obiad" to 29.0
    )
    return values.mapIndexed { index, (category, price) -> InvoiceProduct((index + 1).toLong(), category, price) }
}

private fun invoiceProductsToJson(products: List<InvoiceProduct>): String {
    val arr = JSONArray()
    products.forEach { product ->
        arr.put(JSONObject().apply {
            put("id", product.id)
            put("category", product.category)
            put("price", product.price)
        })
    }
    return arr.toString()
}

private fun invoiceProductsFromJson(raw: String?): List<InvoiceProduct> = runCatching {
    if (raw.isNullOrBlank()) return@runCatching defaultInvoiceProducts()
    val arr = JSONArray(raw)
    List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        InvoiceProduct(o.getLong("id"), o.getString("category"), o.getDouble("price"))
    }
}.getOrElse { defaultInvoiceProducts() }

private fun invoiceRecordsToJson(records: List<InvoiceRecord>): String {
    val arr = JSONArray()
    records.forEach { record ->
        arr.put(JSONObject().apply {
            put("id", record.id)
            put("timestamp", record.timestamp)
            put("lines", JSONArray().apply {
                record.lines.forEach { line ->
                    put(JSONObject().apply {
                        put("category", line.category)
                        put("price", line.price)
                        put("quantity", line.quantity)
                    })
                }
            })
        })
    }
    return arr.toString()
}

private fun invoiceRecordsFromJson(raw: String?): List<InvoiceRecord> = runCatching {
    if (raw.isNullOrBlank()) return@runCatching emptyList()
    val arr = JSONArray(raw)
    List(arr.length()) { i ->
        val o = arr.getJSONObject(i)
        val linesJson = o.getJSONArray("lines")
        val lines = List(linesJson.length()) { j ->
            val l = linesJson.getJSONObject(j)
            InvoiceLine(l.getString("category"), l.getDouble("price"), l.getInt("quantity"))
        }
        InvoiceRecord(o.getLong("id"), o.getLong("timestamp"), lines)
    }
}.getOrElse { emptyList() }

private suspend fun fetchOpoleWorkWeather(): Result<WeatherSummary> = withContext(Dispatchers.IO) {
    runCatching {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=50.6751&longitude=17.9213&hourly=temperature_2m,precipitation_probability,weather_code,cloud_cover&timezone=Europe%2FWarsaw&forecast_days=1"
        )
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "SniAppka/6.0")
        }
        try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            val root = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val hourly = root.getJSONObject("hourly")
            val times = hourly.getJSONArray("time")
            val temps = hourly.getJSONArray("temperature_2m")
            val precipitationProbability = hourly.optJSONArray("precipitation_probability")
            val weatherCodes = hourly.optJSONArray("weather_code")
            val cloudCovers = hourly.optJSONArray("cloud_cover")

            val selected = mutableListOf<Int>()
            for (i in 0 until times.length()) {
                val time = times.getString(i)
                val hour = time.substringAfter('T').substringBefore(':').toIntOrNull() ?: continue
                if (hour in 7..12) selected += i
            }
            if (selected.isEmpty()) error("Brak prognozy godzinowej")

            val hours = selected.map { idx ->
                val rawTime = times.getString(idx)
                val hour = rawTime.substringAfter('T').substringBefore(':').toIntOrNull() ?: 0
                WeatherHour(
                    hourLabel = String.format(Locale.getDefault(), "%d:00", hour),
                    temperature = temps.getDouble(idx),
                    precipitationProbability = (precipitationProbability?.optInt(idx, 0) ?: 0).coerceIn(0, 100),
                    weatherCode = weatherCodes?.optInt(idx, 0) ?: 0,
                    cloudCover = cloudCovers?.optInt(idx, 0) ?: 0
                )
            }
            WeatherSummary(hours = hours)
        } finally {
            connection.disconnect()
        }
    }
}

private fun sunshineLabel(hour: WeatherHour): String {
    val code = hour.weatherCode
    return when {
        code in 95..99 -> "⛈️ Burza"
        code in 71..77 || code in 85..86 -> "🌨️ Śnieg"
        code in 51..67 || code in 80..82 || hour.precipitationProbability >= 30 -> "🌧️ Deszcz"
        code in listOf(45, 48) -> "🌫️ Mgła"
        code == 0 || hour.cloudCover <= 20 -> "☀️ Słońce"
        code in 1..2 || hour.cloudCover <= 60 -> "🌤️ Słońce/chmury"
        code == 3 || hour.cloudCover > 60 -> "☁️ Pochmurno"
        else -> "🌤️ Zmiennie"
    }
}

sealed interface Screen {
    data object Wallet : Screen
    data object Companies : Screen
    data object Packing : Screen
    data object Map : Screen
    data object Earnings : Screen
    data object Calculator : Screen
    data object Messages : Screen
    data object Notes : Screen
    data object Invoice : Screen
    data class EarningsForm(val entryId: Long? = null) : Screen
    data class CompanyDetails(val id: Long) : Screen
    data class CompanyForm(val id: Long? = null) : Screen
    data class OrderForm(val companyId: Long, val orderId: Long? = null) : Screen
    data object Settings : Screen
}

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()
    private var locationEnabled by mutableStateOf(false)
    private var locationPermissionGranted by mutableStateOf(false)
    private var locationPromptOpened = false
    private var notificationCompanyId by mutableStateOf<Long?>(null)
    private var notificationOnlyToday by mutableStateOf(false)

    private fun isLocationEnabled(): Boolean {
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    private fun openLocationSettings() {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun requestEnableLocation() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L).build()
        val settingsRequest = LocationSettingsRequest.Builder()
            .addLocationRequest(request)
            .setAlwaysShow(true)
            .build()
        LocationServices.getSettingsClient(this).checkLocationSettings(settingsRequest)
            .addOnSuccessListener { locationEnabled = isLocationEnabled() }
            .addOnFailureListener { error ->
                if (error is ResolvableApiException) {
                    runCatching { error.startResolutionForResult(this, 1001) }
                        .onFailure { openLocationSettings() }
                } else openLocationSettings()
            }
    }

    @Deprecated("Deprecated in Android API; retained for location settings resolution compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            locationEnabled = isLocationEnabled()
            locationPromptOpened = false
        }
    }

    override fun onResume() {
        super.onResume()
        locationEnabled = isLocationEnabled()
        locationPermissionGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (locationEnabled) {
            locationPromptOpened = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationCompanyId = intent.getLongExtra("open_company_id", -1L).takeIf { it > 0 }
        notificationOnlyToday = intent.getBooleanExtra("open_company_today_only", false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationCompanyId = intent.getLongExtra("open_company_id", -1L).takeIf { it > 0 }
        notificationOnlyToday = intent.getBooleanExtra("open_company_today_only", false)

        locationEnabled = isLocationEnabled()
        locationPermissionGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        setContent {
            SniadaniowcyTheme {
                val locationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
                    locationPermissionGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                    if (locationPermissionGranted && !isLocationEnabled()) requestEnableLocation()
                }
                if (!locationEnabled || !locationPermissionGranted) {
                    LocationRequiredScreen(
                        locationEnabled = locationEnabled,
                        onEnableLocation = {
                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                                locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            } else {
                                locationPromptOpened = true
                                requestEnableLocation()
                            }
                        },
                        onOpenLocationSettings = { locationPromptOpened = true; requestEnableLocation() }
                    )
                    return@SniadaniowcyTheme
                }

                val state by vm.state.collectAsStateWithLifecycle()
                var screen by remember {
                    mutableStateOf<Screen>(
                        notificationCompanyId?.let { Screen.CompanyDetails(it) } ?: Screen.Wallet
                    )
                }

                LaunchedEffect(notificationCompanyId, notificationOnlyToday) {
                    notificationCompanyId?.let { screen = Screen.CompanyDetails(it) }
                }
                var weather by remember { mutableStateOf<WeatherSummary?>(null) }
                var weatherLoading by remember { mutableStateOf(true) }
                var weatherError by remember { mutableStateOf<String?>(null) }
                val weatherPrefs = remember { getSharedPreferences("weather_popup", Context.MODE_PRIVATE) }
                val todayWeatherKey = LocalDate.now().toString()
                var hideWeatherToday by remember {
                    mutableStateOf(weatherPrefs.getString("hide_weather_date", null) == todayWeatherKey)
                }
                var weatherPopupVisible by remember { mutableStateOf(!hideWeatherToday) }

                LaunchedEffect(Unit) {
                    weatherLoading = true
                    fetchOpoleWorkWeather()
                        .onSuccess { weather = it; weatherError = null }
                        .onFailure { weatherError = "Nie udało się pobrać pogody." }
                    weatherLoading = false
                }

                BackHandler(enabled = screen != Screen.Wallet) {
                    screen = when (val current = screen) {
                        Screen.Companies, Screen.Packing, Screen.Map, Screen.Earnings, Screen.Calculator, Screen.Messages, Screen.Notes, Screen.Invoice, Screen.Settings -> Screen.Wallet
                        is Screen.EarningsForm -> Screen.Earnings
                        is Screen.CompanyDetails -> Screen.Companies
                        is Screen.CompanyForm -> current.id?.let { Screen.CompanyDetails(it) } ?: Screen.Companies
                        is Screen.OrderForm -> Screen.CompanyDetails(current.companyId)
                        Screen.Wallet -> Screen.Wallet
                    }
                    if (screen == Screen.Wallet || screen == Screen.Companies) {
                        notificationCompanyId = null
                        notificationOnlyToday = false
                    }
                }

                Surface(Modifier.fillMaxSize(), color = BrandWhite) {
                    when (val current = screen) {
                        Screen.Wallet -> WalletScreen(
                            onCompanies = { screen = Screen.Companies }, onPacking = { screen = Screen.Packing },
                            onEarnings = { screen = Screen.Earnings }, onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages }, onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice }, onSettings = { screen = Screen.Settings }
                        )
                        Screen.Companies -> CompaniesScreen(
                            state = state,
                            onWallet = { screen = Screen.Wallet },
                            onCompanies = { screen = Screen.Companies },
                            onCompany = {
                                notificationCompanyId = null
                                notificationOnlyToday = false
                                screen = Screen.CompanyDetails(it)
                            },
                            onAdd = { screen = Screen.CompanyForm() },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings },
                            onWeather = { weatherPopupVisible = true },
                            onPacked = vm::setPackedToday,
                            onMoveCompanyUp = { vm.moveCompany(it, -1) },
                            onMoveCompanyDown = { vm.moveCompany(it, 1) }
                        )
                        Screen.Packing -> PackingScreen(
                            state = state,
                            onCompany = { screen = Screen.CompanyDetails(it) },
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings },
                            onPacked = vm::setPackedToday
                        )
                        Screen.Map -> CompaniesMapScreen(
                            state = state,
                            onCompany = { screen = Screen.CompanyDetails(it) },
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings }
                        )
                        Screen.Earnings -> EarningsScreen(
                            state = state,
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings },
                            onAdd = { screen = Screen.EarningsForm() },
                            onEdit = { screen = Screen.EarningsForm(it) },
                            onDelete = vm::deleteWorkEntry,
                            onSaveSettings = vm::saveWageSettings
                        )
                        is Screen.EarningsForm -> EarningsFormScreen(
                            settings = state.wageSettings,
                            existing = current.entryId?.let { id -> state.workEntries.firstOrNull { it.id == id } },
                            onBack = { screen = Screen.Earnings },
                            onSave = { vm.saveWorkEntry(it) { screen = Screen.Earnings } }
                        )
                        Screen.Calculator -> CalculatorScreen(
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings }
                        )
                        Screen.Messages -> MessagesScreen(
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings }
                        )
                        Screen.Notes -> NotesScreen(
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onInvoice = { screen = Screen.Invoice },
                            onSettings = { screen = Screen.Settings }
                        )
                        Screen.Invoice -> InvoiceScreen(
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onSettings = { screen = Screen.Settings }
                        )
                        is Screen.CompanyDetails -> CompanyDetailsScreen(
                            company = state.companies.firstOrNull { it.id == current.id },
                            orders = state.ordersByCompany[current.id].orEmpty(),
                            todayOrders = state.todayOrders.filter { it.company.id == current.id },
                            onlyToday = notificationOnlyToday,
                            onBack = { screen = Screen.Companies },
                            onAddOrder = { screen = Screen.OrderForm(current.id) },
                            onEditOrder = { orderId -> screen = Screen.OrderForm(current.id, orderId) },
                            onEdit = { screen = Screen.CompanyForm(current.id) },
                            onDeleteCompany = { vm.deleteCompany(current.id) { screen = Screen.Companies } },
                            onDelivered = { orderId, delivered ->
                                val isLastForToday = delivered && state.todayOrders.count { it.company.id == current.id } == 1 &&
                                    state.todayOrders.any { it.company.id == current.id && it.order.id == orderId }
                                vm.setDelivered(orderId, delivered)
                                if (isLastForToday) screen = Screen.Companies
                            },
                            onDeliveredToday = { orderId, delivered ->
                                val isLastForToday = delivered && state.todayOrders.count { it.company.id == current.id } == 1 &&
                                    state.todayOrders.any { it.company.id == current.id && it.order.id == orderId }
                                vm.setDeliveredToday(orderId, delivered)
                                if (isLastForToday) screen = Screen.Companies
                            },
                            onRecurringActive = vm::setRecurringActive,
                            onDeleteOrder = vm::deleteOrder
                        )
                        is Screen.CompanyForm -> {
                            val company = current.id?.let { id -> state.companies.firstOrNull { it.id == id } }
                            CompanyFormScreen(
                                company = company,
                                onBack = { screen = current.id?.let { Screen.CompanyDetails(it) } ?: Screen.Companies },
                                onSave = { c -> vm.saveCompany(c) { id -> screen = Screen.CompanyDetails(id) } }
                            )
                        }
                        is Screen.OrderForm -> OrderFormScreen(
                            companyId = current.companyId,
                            existing = current.orderId?.let { id -> state.ordersByCompany[current.companyId].orEmpty().firstOrNull { it.id == id } },
                            onBack = { screen = Screen.CompanyDetails(current.companyId) },
                            onSave = { vm.saveOrder(it) { screen = Screen.CompanyDetails(current.companyId) } }
                        )
                        Screen.Settings -> SettingsScreen(
                            companies = state.companies,
                            onCompanies = { screen = Screen.Companies },
                            onWallet = { screen = Screen.Wallet },
                            onPacking = { screen = Screen.Packing },
                            onMap = { screen = Screen.Map },
                            onEarnings = { screen = Screen.Earnings },
                            onCalculator = { screen = Screen.Calculator },
                            onMessages = { screen = Screen.Messages },
                            onNotes = { screen = Screen.Notes },
                            onInvoice = { screen = Screen.Invoice }
                        )
                    }
                }

                if (weatherPopupVisible) {
                    WeatherDialog(
                        weather = weather,
                        loading = weatherLoading,
                        error = weatherError,
                        hideToday = hideWeatherToday,
                        onHideTodayChange = { checked ->
                            hideWeatherToday = checked
                            weatherPrefs.edit().apply {
                                if (checked) putString("hide_weather_date", todayWeatherKey)
                                else remove("hide_weather_date")
                            }.apply()
                        },
                        onDismiss = { weatherPopupVisible = false },
                        onRetry = {
                            weatherLoading = true
                            weatherError = null
                            lifecycleScope.launch {
                                fetchOpoleWorkWeather()
                                    .onSuccess { weather = it; weatherError = null }
                                    .onFailure { weatherError = "Nie udało się pobrać pogody." }
                                weatherLoading = false
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun WeatherDialog(
    weather: WeatherSummary?,
    loading: Boolean,
    error: String?,
    hideToday: Boolean,
    onHideTodayChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Cloud, null, tint = BrandBlue, modifier = Modifier.size(34.dp)) },
        title = { Text("Pogoda w Opolu", fontWeight = FontWeight.Black) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("7:00 – 12:00", fontWeight = FontWeight.Bold, color = Color.DarkGray)
                Spacer(Modifier.height(12.dp))
                when {
                    loading -> {
                        CircularProgressIndicator(modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("Pobieram prognozę…", color = Color.Gray)
                    }
                    weather != null -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            weather.hours.forEach { hour ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFF5F7FA)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            hour.hourLabel,
                                            modifier = Modifier.width(58.dp),
                                            fontWeight = FontWeight.Black
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "${formatNumber(hour.temperature)}°C",
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                sunshineLabel(hour),
                                                fontSize = 12.sp,
                                                color = Color.DarkGray
                                            )
                                        }
                                        Text(
                                            sunshineLabel(hour).substringBefore(" "),
                                            fontSize = 26.sp
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Temperatura • warunki pogodowe", fontSize = 12.sp, color = Color.Gray)
                    }
                    else -> {
                        Text(error ?: "Brak danych pogodowych.", color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onRetry) { Text("Spróbuj ponownie") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hideToday,
                        onCheckedChange = onHideTodayChange
                    )
                    Text(
                        "Nie pokazuj już dzisiaj pogody",
                        modifier = Modifier.clickable { onHideTodayChange(!hideToday) },
                        fontSize = 14.sp
                    )
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Zamknij") } }
    )
}

@Composable
private fun BrandHeader() {
    Image(
        painter = painterResource(R.drawable.logo_sniadaniowcy),
        contentDescription = "Śniadaniowcy Opole",
        contentScale = ContentScale.Fit,
        modifier = Modifier.height(66.dp).fillMaxWidth()
    )
}

@Composable
private fun SafeTopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Wstecz") }
        Text(title, fontWeight = FontWeight.Black, fontSize = 20.sp, modifier = Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp))
        actions()
    }
}

@Composable
private fun BottomMenu(
    selected: Int,
    onCompanies: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onNotes: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit,
    onWallet: () -> Unit = {}
) {
    var toolsExpanded by remember { mutableStateOf(false) }
    NavigationBar(containerColor = Color.White) {
        NavigationBarItem(selected = selected == 0, onClick = onWallet, icon = { Icon(Icons.Default.AccountBalanceWallet, null) }, label = { Text("Portfel", fontSize = 9.sp) })
        NavigationBarItem(selected = selected == 1, onClick = onCompanies, icon = { Icon(Icons.Default.Business, null) }, label = { Text("Firmy", fontSize = 9.sp) })
        NavigationBarItem(selected = selected == 2, onClick = onPacking, icon = { Icon(Icons.Default.Inventory2, null) }, label = { Text("Pakuj", fontSize = 9.sp) })
        NavigationBarItem(selected = selected == 4, onClick = onEarnings, icon = { Icon(Icons.Default.Payments, null) }, label = { Text("Zarobki", fontSize = 9.sp) })
        NavigationBarItem(selected = selected == 6, onClick = onMessages, icon = {
            Box(Modifier.size(28.dp)) {
                Icon(Icons.Default.Chat, null, tint = Color.Black, modifier = Modifier.size(24.dp).align(Alignment.CenterStart))
                Surface(modifier = Modifier.size(13.dp).align(Alignment.BottomEnd), shape = RoundedCornerShape(50), color = Color(0xFF25D366)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Call, null, tint = Color.White, modifier = Modifier.size(8.dp)) }
                }
            }
        }, label = { Text("Wiad.", fontSize = 9.sp) })
        NavigationBarItem(selected = selected in setOf(5, 7, 8), onClick = { toolsExpanded = true }, icon = {
            Box {
                Icon(Icons.Default.Build, "Narzędzia")
                DropdownMenu(expanded = toolsExpanded, onDismissRequest = { toolsExpanded = false }) {
                    DropdownMenuItem(text = { Text("Kalkulator") }, leadingIcon = { Icon(Icons.Default.Calculate, null) }, onClick = { toolsExpanded = false; onCalculator() })
                    DropdownMenuItem(text = { Text("Notatki") }, leadingIcon = { Icon(Icons.Default.NoteAlt, null) }, onClick = { toolsExpanded = false; onNotes() })
                    DropdownMenuItem(text = { Text("Faktura") }, leadingIcon = { Icon(Icons.Default.ReceiptLong, null) }, onClick = { toolsExpanded = false; onInvoice() })
                }
            }
        }, label = { Text("Narzędzia", fontSize = 9.sp) })
    }
}

@Composable
private fun LocationRequiredScreen(
    locationEnabled: Boolean,
    onEnableLocation: () -> Unit,
    onOpenLocationSettings: () -> Unit
) {
    Surface(Modifier.fillMaxSize(), color = BrandWhite) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.LocationOff, null, modifier = Modifier.size(72.dp), tint = BrandBlue)
            Spacer(Modifier.height(18.dp))
            Text("Wymagana lokalizacja", fontWeight = FontWeight.Black, fontSize = 24.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                if (!locationEnabled) "Włącz lokalizację GPS, aby ŚniAppka mogła przypominać o dostawach przy firmach."
                else "Zezwól ŚniAppce na dostęp do lokalizacji, aby korzystać z aplikacji.",
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = Color.DarkGray
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onEnableLocation, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                Icon(Icons.Default.MyLocation, null)
                Spacer(Modifier.width(8.dp))
                Text(if (locationEnabled) "Zezwól na lokalizację" else "Włącz lokalizację", fontWeight = FontWeight.Bold)
            }
            if (locationEnabled) {
                TextButton(onClick = onOpenLocationSettings) { Text("Otwórz ustawienia lokalizacji") }
            }
        }
    }
}

@Composable
private fun CompaniesScreen(
    state: UiState,
    onWallet: () -> Unit,
    onCompanies: () -> Unit,
    onCompany: (Long) -> Unit,
    onAdd: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onNotes: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit,
    onWeather: () -> Unit,
    onPacked: (Long, Boolean) -> Unit,
    onMoveCompanyUp: (Long) -> Unit,
    onMoveCompanyDown: (Long) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sniadaniowcy_prefs", Context.MODE_PRIVATE) }
    var userLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) LocationHelper.currentLocation(context) { loc -> if (loc != null) userLocation = loc.latitude to loc.longitude }
    }

    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationHelper.currentLocation(context) { loc -> if (loc != null) userLocation = loc.latitude to loc.longitude }
        } else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    val activeTotal = state.todayOrders.count { !it.deliveredToday }
    val packedCount = state.todayOrders.count { it.packed }
    val dateLabel = remember { LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale("pl", "PL"))) }
    var todayMode by remember {
        mutableStateOf(prefs.getBoolean("companies_today_mode", false))
    }
    val todayCompanyIds = state.todayOrders.filter { !it.deliveredToday }.map { it.company.id }.toSet()
    val visibleCompanies = if (todayMode) state.companies.filter { it.id in todayCompanyIds } else state.companies

    Scaffold(
        bottomBar = { BottomMenu(1, onCompanies, onPacking, onMap, onEarnings, onCalculator, onMessages, onNotes, onInvoice, onSettings, onWallet) }
    ) { padding ->
        Column(Modifier.padding(padding).statusBarsPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Zamówienia", fontSize = 28.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                IconButton(onClick = onWeather) { Icon(Icons.Default.Cloud, "Pogoda 7:00–12:00", tint = BrandBlue) }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Ustawienia") }
            }
            BrandHeader()
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("${state.companies.size}", "firm", Icons.Default.Business, Modifier.weight(1f))
                StatCard("$activeTotal", "dzisiaj", Icons.Default.Assignment, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))

            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        Text("FIRMY", fontWeight = FontWeight.Black, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = SoftGray
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Business, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Wszystkie (${state.companies.size})", fontWeight = FontWeight.Bold)
                                }
                            }
                            FilterChip(
                                selected = todayMode,
                                onClick = {
                                    todayMode = !todayMode
                                    prefs.edit().putBoolean("companies_today_mode", todayMode).apply()
                                },
                                label = { Text(if (todayMode) "Tylko dzisiejsze" else "Pokaż tylko dzisiejsze", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Default.Today, null, modifier = Modifier.size(18.dp)) }
                            )
                        }
                        if (todayMode) {
                            Text(
                                "Filtr aktywny: pokazuję tylko firmy z dostawami na dziś.",
                                fontSize = 12.sp,
                                color = BrandBlue,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
                items(visibleCompanies, key = { it.id }) { company ->
                    val index = state.companies.indexOfFirst { it.id == company.id }
                    val count = state.todayOrders.count { it.company.id == company.id && !it.deliveredToday }
                    val distance = userLocation?.let { (lat, lng) -> LocationHelper.distanceMeters(lat, lng, company.latitude, company.longitude) }
                    CompanyCard(
                        company = company,
                        activeCount = count,
                        distanceMeters = distance,
                        canMoveUp = !todayMode && index > 0,
                        canMoveDown = !todayMode && index >= 0 && index < state.companies.lastIndex,
                        onMoveUp = { onMoveCompanyUp(company.id) },
                        onMoveDown = { onMoveCompanyDown(company.id) },
                        onClick = { onCompany(company.id) }
                    )
                }
                if (state.companies.isEmpty()) {
                    item { EmptyBox("Nie masz jeszcze żadnych firm.\nDodaj pierwszą firmę i przypisz jej lokalizację.") }
                } else if (todayMode && visibleCompanies.isEmpty()) {
                    item { EmptyBox("Na dziś nie masz już żadnych firm do odwiedzenia. 🎉") }
                }
            }

            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(54.dp), shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Dodaj firmę", fontWeight = FontWeight.Bold)
            }
        }
    }
}


private data class WalletTransaction(val id: Long, val delta: Double, val timestamp: Long, val description: String, val undone: Boolean = false)

private fun walletHistoryToJson(items: List<WalletTransaction>): String = JSONArray().apply {
    items.forEach { item -> put(JSONObject().apply {
        put("id", item.id); put("delta", item.delta); put("timestamp", item.timestamp)
        put("description", item.description); put("undone", item.undone)
    }) }
}.toString()

private fun walletHistoryFromJson(raw: String?): List<WalletTransaction> = runCatching {
    val array = JSONArray(raw ?: "[]")
    List(array.length()) { i -> array.getJSONObject(i).let { o ->
        WalletTransaction(o.optLong("id"), o.optDouble("delta"), o.optLong("timestamp"), o.optString("description"), o.optBoolean("undone"))
    } }
}.getOrDefault(emptyList())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalletScreen(
    onCompanies: () -> Unit, onPacking: () -> Unit, onEarnings: () -> Unit,
    onCalculator: () -> Unit, onMessages: () -> Unit, onNotes: () -> Unit,
    onInvoice: () -> Unit, onSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sniadaniowcy_prefs", Context.MODE_PRIVATE) }
    var balance by remember { mutableDoubleStateOf(prefs.getString("wallet_balance", "0")?.toDoubleOrNull() ?: 0.0) }
    var history by remember { mutableStateOf(walletHistoryFromJson(prefs.getString("wallet_history", null)).takeLast(20)) }
    var quickTips by remember {
        mutableStateOf(prefs.getString("wallet_quick_tips", "1,2,5,10")?.split(",")?.mapNotNull { it.toDoubleOrNull() }?.filter { it > 0 }?.take(10)?.ifEmpty { listOf(1.0,2.0,5.0,10.0) } ?: listOf(1.0,2.0,5.0,10.0))
    }
    var amountText by remember { mutableStateOf("") }
    var settingsOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(true) }
    var historyPage by remember { mutableIntStateOf(0) }
    var inventoryExpanded by remember { mutableStateOf(false) }
    var stockCount by remember { mutableIntStateOf(prefs.getInt("cans_stock_count", 0)) }
    var shiftStartCount by remember { mutableIntStateOf(prefs.getInt("cans_shift_start", 0)) }
    var shiftAddedCount by remember { mutableIntStateOf(prefs.getInt("cans_shift_added", 0)) }
    var shiftAdjustmentCount by remember { mutableIntStateOf(prefs.getInt("cans_shift_adjustment", 0)) }
    var stockAdjustmentText by remember { mutableStateOf("") }
    var shiftActive by remember { mutableStateOf(prefs.getBoolean("cans_shift_active", false)) }
    var remainingText by remember { mutableStateOf("") }
    var packsText by remember { mutableStateOf("1") }
    var canPrice by remember { mutableStateOf(prefs.getString("cans_price", "6.5") ?: "6.5") }
    var cansPerPack by remember { mutableStateOf(prefs.getString("cans_per_pack", "12") ?: "12") }
    var walletMode by remember { mutableIntStateOf(0) }
    var moreUnlocked by remember { mutableStateOf(false) }
    var pinDialogOpen by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    val storedWalletPin = prefs.getString("wallet_more_pin", null)
    val biometricPrompt = remember(context) {
        val activity = context as FragmentActivity
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    moreUnlocked = true
                    pinDialogOpen = false
                    pinInput = ""
                    pinError = null
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        pinInput = ""
                        pinConfirm = ""
                        pinError = if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) null else errString.toString()
                        pinDialogOpen = true
                    }
                }
                override fun onAuthenticationFailed() {
                    pinError = "Nie rozpoznano odcisku palca. Spróbuj ponownie lub użyj PIN-u."
                }
            }
        )
    }
    fun persist(newBalance: Double, newHistory: List<WalletTransaction>) {
        balance = newBalance
        history = newHistory.takeLast(20)
        prefs.edit().putString("wallet_balance", newBalance.toString()).putString("wallet_history", walletHistoryToJson(history)).apply()
    }
    fun transact(delta: Double, label: String) {
        if (kotlin.math.abs(delta) < 0.000001) return
        val transaction = WalletTransaction(System.currentTimeMillis(), delta, System.currentTimeMillis(), label)
        persist(balance + delta, history + transaction)
        amountText = ""
    }
    Scaffold(
        topBar = { SafeTopBar("Portfel", actions = { IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Default.Settings, "Ustaw szybkie kwoty") } }) },
        bottomBar = { BottomMenu(0, onCompanies, onPacking, {}, onEarnings, onCalculator, onMessages, onNotes, onInvoice, onSettings, {}) }
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 18.dp)) {
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF171717)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("AKTUALNE SALDO", color = Color.LightGray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(money(balance), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
            item {
                OutlinedButton(onClick = {
                    if (moreUnlocked) {
                        moreUnlocked = false
                    } else if (storedWalletPin.isNullOrBlank()) {
                        pinInput = ""
                        pinConfirm = ""
                        pinError = null
                        pinDialogOpen = true
                    } else {
                        pinInput = ""
                        pinError = null
                        val biometricStatus = BiometricManager.from(context)
                            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        if (biometricStatus == BiometricManager.BIOMETRIC_SUCCESS) {
                            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                                .setTitle("Odblokuj sekcję Więcej")
                                .setSubtitle("Przyłóż palec do czytnika")
                                .setAllowedAuthenticators(BiometricPrompt.Authenticators.BIOMETRIC_WEAK)
                                .setNegativeButtonText("Użyj PIN-u")
                                .build()
                            biometricPrompt.authenticate(promptInfo)
                        } else {
                            pinConfirm = ""
                            pinError = "Odcisk palca jest niedostępny. Odblokuj PIN-em."
                            pinDialogOpen = true
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Icon(if (moreUnlocked) Icons.Default.LockOpen else Icons.Default.Fingerprint, null); Spacer(Modifier.width(8.dp)); Text(if (moreUnlocked) "Ukryj więcej" else "Więcej") }
            }
            item {
                TabRow(selectedTabIndex = walletMode, containerColor = Color(0xFFF3F3F3), contentColor = Color.Black) {
                    Tab(selected = walletMode == 0, onClick = { walletMode = 0 }, text = { Text("Dodaj", fontWeight = FontWeight.Bold) }, icon = { Icon(Icons.Default.Add, null, tint = Color(0xFF208747)) })
                    Tab(selected = walletMode == 1, onClick = { walletMode = 1 }, text = { Text("Odejmij", fontWeight = FontWeight.Bold) }, icon = { Icon(Icons.Default.Remove, null, tint = Color(0xFFC62828)) })
                }
                val addMode = walletMode == 0
                Card(colors = CardDefaults.cardColors(containerColor = if (addMode) Color(0xFFE8F7EC) else Color(0xFFFFEAEA)), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (addMode) "DODAJ PIENIĄDZE" else "ODEJMIJ PIENIĄDZE", color = if (addMode) Color(0xFF16733A) else Color(0xFFB3261E), fontWeight = FontWeight.Black)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            quickTips.forEach { value -> Button(onClick = { transact(if (addMode) value else -value, if (addMode) "Dodano szybkim przyciskiem" else "Odjęto szybkim przyciskiem") }, colors = ButtonDefaults.buttonColors(containerColor = if (addMode) Color(0xFF208747) else Color(0xFFC62828)), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text(if (addMode) "+${formatNumber(value)} zł" else "−${formatNumber(value)} zł", fontSize = 13.sp) } }
                        }
                    }
                }
            }
            item {
                Text("Własna kwota", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = amountText, onValueChange = { amountText = it }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("Kwota") }, suffix = { Text("zł") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Button(onClick = { val amount = amountText.replace(',', '.').toDoubleOrNull() ?: 0.0; transact(if (walletMode == 0) amount else -amount, if (walletMode == 0) "Dodano ręcznie" else "Odjęto ręcznie") }, colors = ButtonDefaults.buttonColors(containerColor = if (walletMode == 0) Color(0xFF208747) else Color(0xFFC62828))) { Text(if (walletMode == 0) "+ Dodaj" else "− Odejmij") }
                }
            }
            if (moreUnlocked) item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF4F4F4))) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.LocalDrink, null, tint = Color(0xFF333333))
                            Spacer(Modifier.width(8.dp))
                            Text("Sprzedaż puszek", fontSize = 17.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                            TextButton(onClick = { inventoryExpanded = !inventoryExpanded }) { Text(if (inventoryExpanded) "Zwiń" else "Otwórz") }
                        }
                        Text("Stan magazynu: $stockCount puszek", fontWeight = FontWeight.Bold)
                        if (inventoryExpanded) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = packsText, onValueChange = { packsText = it.filter(Char::isDigit) }, label = { Text("Zgrzewki") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                Button(onClick = {
                                    val packs = packsText.toIntOrNull() ?: 0
                                    val packSize = cansPerPack.toIntOrNull()?.coerceAtLeast(1) ?: 12
                                    if (packs > 0) {
                                        val added = packs * packSize
                                        stockCount += added
                                        if (shiftActive) shiftAddedCount += added
                                        prefs.edit().putInt("cans_stock_count", stockCount).putInt("cans_shift_added", shiftAddedCount).apply()
                                        packsText = "1"
                                    }
                                }) { Text("Dodaj zgrzewki") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = canPrice, onValueChange = { canPrice = it }, label = { Text("Cena za puszkę") }, suffix = { Text("zł") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                OutlinedTextField(value = cansPerPack, onValueChange = { cansPerPack = it.filter(Char::isDigit) }, label = { Text("Puszki w zgrzewce") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            }
                            Button(onClick = {
                                prefs.edit().putString("cans_price", canPrice.replace(',', '.')).putString("cans_per_pack", (cansPerPack.toIntOrNull()?.coerceAtLeast(1) ?: 12).toString()).apply()
                                cansPerPack = (cansPerPack.toIntOrNull()?.coerceAtLeast(1) ?: 12).toString()
                            }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF333333))) { Text("Zapisz ustawienia puszek") }
                            Divider()
                            Text("Ręczna korekta stanu", fontWeight = FontWeight.Bold)
                            Text("Licznik korekty: wpisz liczbę na plus lub minus. Nie wymaga podawania powodu.", fontSize = 12.sp, color = Color.Gray)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = stockAdjustmentText,
                                    onValueChange = { stockAdjustmentText = it.filterIndexed { index, c -> c.isDigit() || (c == '-' && index == 0) } },
                                    label = { Text("Zmiana sztuk (+/−)") },
                                    placeholder = { Text("np. -1") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                Button(onClick = {
                                    val delta = stockAdjustmentText.toIntOrNull()
                                    if (delta != null && delta != 0 && stockCount + delta >= 0) {
                                        stockCount += delta
                                        if (shiftActive) shiftAdjustmentCount += delta
                                        prefs.edit().putInt("cans_stock_count", stockCount).putInt("cans_shift_adjustment", shiftAdjustmentCount).apply()
                                        remainingText = stockCount.toString()
                                        stockAdjustmentText = ""
                                    }
                                }, enabled = (stockAdjustmentText.toIntOrNull() ?: 0) != 0 && stockCount + (stockAdjustmentText.toIntOrNull() ?: 0) >= 0) { Text("Zmień stan") }
                            }
                            if (!shiftActive) {
                                Button(onClick = {
                                    shiftStartCount = stockCount
                                    shiftAddedCount = 0
                                    shiftAdjustmentCount = 0
                                    shiftActive = true
                                    remainingText = stockCount.toString()
                                    prefs.edit().putInt("cans_shift_start", shiftStartCount).putInt("cans_shift_added", 0).putInt("cans_shift_adjustment", 0).putBoolean("cans_shift_active", true).apply()
                                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF208747))) { Text("Rozpocznij zmianę / liczenie") }
                            } else {
                                Text("Na początku zmiany: $shiftStartCount puszek${if (shiftAddedCount > 0) " • dokupiono: $shiftAddedCount" else ""}${if (shiftAdjustmentCount != 0) " • korekty: ${if (shiftAdjustmentCount > 0) "+" else ""}$shiftAdjustmentCount" else ""}", fontSize = 12.sp, color = Color.Gray)
                                OutlinedTextField(value = remainingText, onValueChange = { remainingText = it.filter(Char::isDigit) }, label = { Text("Ile puszek zostało na koniec zmiany?") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                val remaining = remainingText.toIntOrNull()
                                val expectedStock = (shiftStartCount + shiftAddedCount + shiftAdjustmentCount).coerceAtLeast(0)
                                val sold = remaining?.let { (expectedStock - it).coerceAtLeast(0) } ?: 0
                                val unitPrice = canPrice.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 6.5
                                Text("Sprzedane: $sold puszek • ${money(sold * unitPrice)}", fontWeight = FontWeight.Bold)
                                Button(onClick = {
                                    if (remaining != null && remaining >= 0 && remaining <= expectedStock) {
                                        val soldCount = expectedStock - remaining
                                        val price = canPrice.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 6.5
                                        stockCount = remaining
                                        if (soldCount > 0 && price > 0) transact(soldCount * price, "Sprzedaż puszek: $soldCount × ${formatNumber(price)} zł")
                                        shiftActive = false
                                        shiftAddedCount = 0
                                        shiftStartCount = remaining
                                        shiftAdjustmentCount = 0
                                        prefs.edit().putInt("cans_stock_count", stockCount).putInt("cans_shift_start", shiftStartCount).putInt("cans_shift_added", 0).putInt("cans_shift_adjustment", 0).putBoolean("cans_shift_active", false).apply()
                                    }
                                }, enabled = remaining != null && remaining >= 0 && remaining <= expectedStock, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF208747))) { Text("Zakończ zmianę i dodaj sprzedaż do portfela") }
                            }
                        }
                    }
                }
            }
            if (moreUnlocked) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Historia operacji", fontSize = 19.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    TextButton(onClick = { historyOpen = !historyOpen }) { Text(if (historyOpen) "Zwiń" else "Pokaż (${history.size})") }
                    val undoIndex = history.indexOfLast { !it.undone && !it.description.startsWith("Cofnięto:") }
                    TextButton(enabled = undoIndex >= 0, onClick = {
                        if (undoIndex >= 0) {
                            val target = history[undoIndex]
                            val marked = history.toMutableList().also { it[undoIndex] = target.copy(undone = true) }
                            val undo = WalletTransaction(System.currentTimeMillis(), -target.delta, System.currentTimeMillis(), "Cofnięto: ${target.description}")
                            persist(balance - target.delta, marked + undo)
                        }
                    }) { Text("Cofnij") }
                }
            }
            if (moreUnlocked && historyOpen) {
                val pages = (history.size + 4) / 5
                val pageItems = history.reversed().drop(historyPage * 5).take(5)
                if (history.isEmpty()) item { EmptyBox("Historia jest pusta.") }
                items(pageItems, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().background(if (item.delta >= 0) Color(0xFFF1FAF3) else Color(0xFFFFF1F1), RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.description, fontWeight = FontWeight.SemiBold, textDecoration = if (item.undone) TextDecoration.LineThrough else TextDecoration.None)
                            Text(java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("pl", "PL")).format(java.util.Date(item.timestamp)), fontSize = 11.sp, color = Color.Gray)
                        }
                        Text("${if (item.delta >= 0) "+" else "−"}${money(kotlin.math.abs(item.delta))}", fontWeight = FontWeight.Black, color = if (item.delta >= 0) Color(0xFF16733A) else Color(0xFFB3261E))
                    }
                }
                if (pages > 1) item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = historyPage > 0, onClick = { historyPage-- }) { Text("‹ Poprzednie") }
                        Text("Strona ${historyPage + 1} z $pages", fontSize = 12.sp, color = Color.Gray)
                        TextButton(enabled = historyPage < pages - 1, onClick = { historyPage++ }) { Text("Następne ›") }
                    }
                }
            }
        }
    }
    if (settingsOpen) TipSettingsDialog(current = quickTips, onDismiss = { settingsOpen = false }, onSave = { values -> quickTips = values; prefs.edit().putString("wallet_quick_tips", values.joinToString(",")).apply(); settingsOpen = false })
    if (pinDialogOpen) AlertDialog(
        onDismissRequest = { pinDialogOpen = false },
        title = { Text(if (storedWalletPin.isNullOrBlank()) "Ustaw PIN do sekcji Więcej" else "Wpisz PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pinInput, { pinInput = it.filter(Char::isDigit).take(8); pinError = null }, label = { Text("PIN (4–8 cyfr)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                if (storedWalletPin.isNullOrBlank()) OutlinedTextField(pinConfirm, { pinConfirm = it.filter(Char::isDigit).take(8); pinError = null }, label = { Text("Powtórz PIN") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                pinError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (storedWalletPin.isNullOrBlank()) {
                if (pinInput.length < 4) pinError = "PIN musi mieć co najmniej 4 cyfry."
                else if (pinInput != pinConfirm) pinError = "Wpisane PIN-y nie są takie same."
                else { prefs.edit().putString("wallet_more_pin", pinInput).apply(); moreUnlocked = true; pinDialogOpen = false }
            } else if (pinInput == storedWalletPin) { moreUnlocked = true; pinDialogOpen = false }
            else pinError = "Nieprawidłowy PIN."
        }) { Text(if (storedWalletPin.isNullOrBlank()) "Zapisz PIN" else "Odblokuj") } },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!storedWalletPin.isNullOrBlank()) {
                    TextButton(onClick = {
                        pinError = null
                        val promptInfo = BiometricPrompt.PromptInfo.Builder()
                            .setTitle("Odblokuj sekcję Więcej")
                            .setSubtitle("Potwierdź tożsamość odciskiem palca")
                            .setAllowedAuthenticators(BiometricPrompt.Authenticators.BIOMETRIC_WEAK)
                            .setNegativeButtonText("Użyj PIN-u")
                            .build()
                        biometricPrompt.authenticate(promptInfo)
                    }) { Icon(Icons.Default.Fingerprint, null); Spacer(Modifier.width(4.dp)); Text("Palcem") }
                }
                TextButton(onClick = { pinDialogOpen = false }) { Text("Anuluj") }
            }
        }
    )
}

@Composable
private fun WalletCard(balance: Double, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick).border(1.dp, BorderGray, RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = SoftGray)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.AccountBalanceWallet, null)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("STAN W NERCE", fontSize = 11.sp, fontWeight = FontWeight.Black, color = Color.DarkGray)
                Text(money(balance), fontSize = 21.sp, fontWeight = FontWeight.Black)
            }
            Text("Zmień", color = BrandBlue, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalletDialog(
    current: Double,
    quickTips: List<Double>,
    onQuickTipsChange: (List<Double>) -> Unit,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit
) {
    var text by remember(current) { mutableStateOf(formatNumber(current)) }
    var tipSettingsOpen by remember { mutableStateOf(false) }
    val value = text.replace(',', '.').toDoubleOrNull() ?: current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stan pieniędzy w nerce") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Kwota") },
                    suffix = { Text("zł") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Szybko dodaj napiwek", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { tipSettingsOpen = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Settings, "Ustaw szybkie kwoty", modifier = Modifier.size(19.dp))
                    }
                }
                if (quickTips.isEmpty()) {
                    Text("Brak ustawionych szybkich kwot.", fontSize = 12.sp, color = Color.Gray)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        quickTips.forEach { add ->
                            AssistChip(
                                onClick = { text = formatNumber(value + add) },
                                label = { Text("+${formatNumber(add)} zł") }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(value.coerceAtLeast(0.0)) }) { Text("Zapisz") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )

    if (tipSettingsOpen) {
        TipSettingsDialog(
            current = quickTips,
            onDismiss = { tipSettingsOpen = false },
            onSave = {
                onQuickTipsChange(it)
                tipSettingsOpen = false
            }
        )
    }
}

@Composable
private fun TipSettingsDialog(
    current: List<Double>,
    onDismiss: () -> Unit,
    onSave: (List<Double>) -> Unit
) {
    var values by remember(current) { mutableStateOf(current.map { formatNumber(it) }) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Szybkie kwoty napiwków") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ustaw, ile przycisków ma się wyświetlać i jakie mają mieć kwoty.", fontSize = 13.sp)
                values.forEachIndexed { index, entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.DragHandle,
                            "Przeciągnij, aby zmienić kolejność",
                            tint = Color.Gray,
                            modifier = Modifier.padding(end = 4.dp).pointerInput(index, values.size) {
                                var dragY = 0f
                                detectDragGestures(onDragEnd = {
                                    val direction = if (dragY > 24f) 1 else if (dragY < -24f) -1 else 0
                                    val target = (index + direction).coerceIn(0, values.lastIndex)
                                    if (direction != 0 && target != index) values = values.toMutableList().also { list ->
                                        val moved = list.removeAt(index); list.add(target, moved)
                                    }
                                    dragY = 0f
                                }, onDrag = { change, amount -> dragY += amount.y; change.consume() })
                            }
                        )
                        OutlinedTextField(
                            value = entry,
                            onValueChange = { new ->
                                values = values.toMutableList().also { it[index] = new }
                                error = null
                            },
                            label = { Text("Kwota ${index + 1}") },
                            suffix = { Text("zł") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            values = values.toMutableList().also { it.removeAt(index) }
                            error = null
                        }) {
                            Icon(Icons.Default.DeleteOutline, "Usuń kwotę")
                        }
                    }
                }
                if (values.size < 10) {
                    OutlinedButton(onClick = { values = values + "" }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Dodaj kolejną kwotę")
                    }
                } else {
                    Text("Maksymalnie 10 szybkich kwot.", fontSize = 12.sp, color = Color.Gray)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsed = values.mapNotNull { it.replace(',', '.').toDoubleOrNull() }.filter { it > 0 }
                if (values.any { it.isNotBlank() && it.replace(',', '.').toDoubleOrNull() == null }) {
                    error = "Jedna z kwot ma nieprawidłowy format."
                } else if (parsed.size != values.count { it.isNotBlank() }) {
                    error = "Kwoty muszą być większe od 0."
                } else {
                    onSave(parsed)
                }
            }) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

@Composable
private fun PackingScreen(
    state: UiState,
    onCompany: (Long) -> Unit,
    onCompanies: () -> Unit,
    onWallet: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onNotes: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit,
    onPacked: (Long, Boolean) -> Unit
) {
    val packedCount = state.todayOrders.count { it.packed }
    val dateLabel = remember { LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale("pl", "PL"))) }
    Scaffold(
        topBar = { SafeTopBar("Do spakowania dzisiaj") },
        bottomBar = { BottomMenu(2, onCompanies, {}, onMap, onEarnings, onCalculator, onMessages, onNotes, onInvoice, onSettings, onWallet) }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 20.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(dateLabel.replaceFirstChar { it.uppercase() }, fontSize = 13.sp, color = Color.Gray)
                        Text("${state.todayOrders.size} pozycji na dziś", fontWeight = FontWeight.Black, fontSize = 20.sp)
                    }
                    if (state.todayOrders.isNotEmpty()) {
                        Text("$packedCount/${state.todayOrders.size} spakowane", fontSize = 12.sp, color = BrandBlue, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (state.todayOrders.isEmpty()) {
                item { EmptyBox("Na dzisiaj nie ma żadnych aktywnych zamówień.") }
            } else {
                items(state.todayOrders, key = { "packing_${it.order.id}" }) { item ->
                    PackingCard(item, onPacked = { onPacked(item.order.id, it) }, onCompany = { onCompany(item.company.id) })
                }
            }
        }
    }
}

@Composable
private fun PackingCard(item: TodayOrder, onPacked: (Boolean) -> Unit, onCompany: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onCompany).border(1.dp, BorderGray, RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = if (item.packed) SoftGray else Color.White)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = item.packed, onCheckedChange = onPacked)
            Column(Modifier.weight(1f)) {
                Text(item.order.title, fontWeight = FontWeight.Bold, textDecoration = if (item.packed) TextDecoration.LineThrough else null)
                Text(item.company.name, color = BrandBlue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                if (item.order.details.isNotBlank()) Text(item.order.details, fontSize = 12.sp, color = Color.DarkGray)
            }
            Icon(Icons.Default.ChevronRight, null)
        }
    }
}

@Composable
private fun StatCard(value: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier) {
    Card(modifier.border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null); Spacer(Modifier.width(10.dp))
            Column { Text(value, fontWeight = FontWeight.Black, fontSize = 22.sp); Text(label, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun CompanyCard(
    company: Company,
    activeCount: Int,
    distanceMeters: Float?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onClick: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, "Przesuń wyżej")
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, "Przesuń niżej")
                }
            }
            Row(
                Modifier.weight(1f).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Business, null, modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(company.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(company.address, fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    distanceMeters?.let {
                        Text(if (it < 1000) "${it.toInt()} m" else "%.1f km".format(it / 1000f), color = BrandBlue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Badge(containerColor = BrandBlack) {
                        Text("$activeCount", color = Color.White, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                    }
                    Text("na dziś", fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun CompanyDetailsScreen(
    company: Company?,
    orders: List<DeliveryOrder>,
    todayOrders: List<TodayOrder>,
    onlyToday: Boolean = false,
    onBack: () -> Unit,
    onAddOrder: () -> Unit,
    onEditOrder: (Long) -> Unit,
    onEdit: () -> Unit,
    onDeleteCompany: () -> Unit,
    onDelivered: (Long, Boolean) -> Unit,
    onDeliveredToday: (Long, Boolean) -> Unit,
    onRecurringActive: (Long, Boolean) -> Unit,
    onDeleteOrder: (Long) -> Unit
) {
    if (company == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Nie znaleziono firmy") }; return }
    val context = LocalContext.current
    var showDelete by remember { mutableStateOf(false) }
    var hiddenDeliveredIds by remember(company.id) { mutableStateOf(setOf<Long>()) }
    if (showDelete) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text("Usunąć firmę?") },
        text = { Text("Usunięta zostanie firma i wszystkie przypisane do niej zamówienia.") },
        confirmButton = { TextButton(onClick = { showDelete = false; onDeleteCompany() }) { Text("Usuń") } },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Anuluj") } }
    )

    Scaffold(topBar = { SafeTopBar(company.name, onBack) { IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Edytuj") }; IconButton(onClick = { showDelete = true }) { Icon(Icons.Default.Delete, "Usuń") } } }) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp)) {
            Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.LocationOn, null); Spacer(Modifier.width(8.dp)); Text(company.address, fontWeight = FontWeight.Medium) }
                    Spacer(Modifier.height(8.dp)); Text("GPS: %.6f, %.6f".format(company.latitude, company.longitude), fontSize = 12.sp)
                    Text("Strefa powiadomień: ${company.radiusMeters.toInt()} m", color = BrandBlue, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = {
                        val uri = Uri.parse("geo:${company.latitude},${company.longitude}?q=${company.latitude},${company.longitude}(${Uri.encode(company.name)})")
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }) { Icon(Icons.Default.Navigation, null); Spacer(Modifier.width(6.dp)); Text("Nawiguj") }
                }
            }

            Text("ZAMÓWIENIA", fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            val visibleOrders = orders
                .filterNot { it.id in hiddenDeliveredIds }
                .let { list ->
                    if (onlyToday) {
                        val todayIds = todayOrders.map { it.order.id }.toSet()
                        list.filter { it.id in todayIds }
                    } else list
                }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleOrders, key = { it.id }) { order ->
                    val today = todayOrders.firstOrNull { it.order.id == order.id }
                    OrderCard(
                        order = order,
                        today = today,
                        onDelivered = { orderId, delivered ->
                            if (delivered) hiddenDeliveredIds = hiddenDeliveredIds + orderId
                            else hiddenDeliveredIds = hiddenDeliveredIds - orderId
                            onDelivered(orderId, delivered)
                        },
                        onDeliveredToday = { orderId, delivered ->
                            if (delivered) hiddenDeliveredIds = hiddenDeliveredIds + orderId
                            else hiddenDeliveredIds = hiddenDeliveredIds - orderId
                            onDeliveredToday(orderId, delivered)
                        },
                        onRecurringActive = onRecurringActive,
                        onEditOrder = onEditOrder,
                        onDeleteOrder = onDeleteOrder
                    )
                }
                if (visibleOrders.isEmpty()) item { EmptyBox("Brak zamówień dla tej firmy.") }
            }
            Button(onClick = onAddOrder, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(54.dp), shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Dodaj zamówienie", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun OrderCard(
    order: DeliveryOrder,
    today: TodayOrder?,
    onDelivered: (Long, Boolean) -> Unit,
    onDeliveredToday: (Long, Boolean) -> Unit,
    onRecurringActive: (Long, Boolean) -> Unit,
    onEditOrder: (Long) -> Unit,
    onDeleteOrder: (Long) -> Unit
) {
    Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = if (!order.active || order.isDelivered) SoftGray else Color.White)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(order.title, fontWeight = FontWeight.Bold, textDecoration = if (order.isDelivered) TextDecoration.LineThrough else null)
                    if (order.details.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(order.details, fontSize = 13.sp) }
                    if (order.isRecurring) {
                        Spacer(Modifier.height(7.dp))
                        Text("CYKLICZNE • ${order.recurrenceDays.sorted().joinToString(" • ") { weekdayShort(it) }}", color = BrandBlue, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    } else {
                        Spacer(Modifier.height(7.dp))
                        val dateText = order.scheduledDate?.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                        Text(
                            when {
                                order.isDelivered -> "DOSTARCZONE${dateText?.let { " • $it" } ?: ""}"
                                dateText != null -> "JEDNORAZOWE • $dateText"
                                else -> "JEDNORAZOWE • DO DOSTARCZENIA"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                IconButton(onClick = { onEditOrder(order.id) }) { Icon(Icons.Default.Edit, "Edytuj zamówienie") }
                IconButton(onClick = { onDeleteOrder(order.id) }) { Icon(Icons.Default.DeleteOutline, "Usuń") }
            }
            if (order.isRecurring) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = order.active, onCheckedChange = { onRecurringActive(order.id, it) })
                    Spacer(Modifier.width(8.dp)); Text(if (order.active) "Aktywne" else "Wstrzymane", fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    if (today != null) {
                        val deliveryInteraction = remember { MutableInteractionSource() }
                        val deliveryPressed by deliveryInteraction.collectIsPressedAsState()
                        var deliveryConfirming by remember(order.id) { mutableStateOf(false) }
                        val deliveryScale by animateFloatAsState(
                            targetValue = when {
                                deliveryConfirming -> 1.18f
                                deliveryPressed -> 0.90f
                                else -> 1f
                            },
                            animationSpec = tween(durationMillis = 110),
                            label = "deliveryButtonScale"
                        )
                        val deliveryCheckScale by animateFloatAsState(
                            targetValue = if (deliveryConfirming) 1.35f else 1f,
                            animationSpec = tween(durationMillis = 110),
                            label = "deliveryCheckScale"
                        )
                        Button(
                            onClick = {
                                if (!deliveryConfirming) {
                                    onDeliveredToday(order.id, true)
                                }
                            },
                            enabled = !today.deliveredToday && !deliveryConfirming,
                            interactionSource = deliveryInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF20A447),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFF20A447),
                                disabledContentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                            modifier = Modifier
                                .heightIn(min = 58.dp)
                                .graphicsLayer {
                                    scaleX = deliveryScale
                                    scaleY = deliveryScale
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Oznacz jako dostarczone",
                                modifier = Modifier
                                    .size(32.dp)
                                    .graphicsLayer {
                                        scaleX = deliveryCheckScale
                                        scaleY = deliveryCheckScale
                                    }
                            )
                        }
                    }
                }
            } else {
                if (!order.isDelivered) {
                    val deliveryInteraction = remember { MutableInteractionSource() }
                    val deliveryPressed by deliveryInteraction.collectIsPressedAsState()
                    var deliveryConfirming by remember(order.id) { mutableStateOf(false) }
                    val deliveryScope = rememberCoroutineScope()
                    val deliveryScale by animateFloatAsState(
                        targetValue = when {
                            deliveryConfirming -> 1.18f
                            deliveryPressed -> 0.90f
                            else -> 1f
                        },
                        animationSpec = tween(durationMillis = 110),
                        label = "oneTimeDeliveryButtonScale"
                    )
                    val deliveryCheckScale by animateFloatAsState(
                        targetValue = if (deliveryConfirming) 1.35f else 1f,
                        animationSpec = tween(durationMillis = 110),
                        label = "oneTimeDeliveryCheckScale"
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = {
                                if (!deliveryConfirming) {
                                    onDelivered(order.id, true)
                                }
                            },
                            enabled = !deliveryConfirming,
                            interactionSource = deliveryInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF20A447),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFF20A447),
                                disabledContentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                            modifier = Modifier
                                .heightIn(min = 58.dp)
                                .graphicsLayer {
                                    scaleX = deliveryScale
                                    scaleY = deliveryScale
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Oznacz jednorazowe jako dostarczone",
                                modifier = Modifier
                                    .size(32.dp)
                                    .graphicsLayer {
                                        scaleX = deliveryCheckScale
                                        scaleY = deliveryCheckScale
                                    }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanyFormScreen(company: Company?, onBack: () -> Unit, onSave: (Company) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(company) { mutableStateOf(company?.name.orEmpty()) }
    var address by remember(company) { mutableStateOf(company?.address.orEmpty()) }
    var lat by remember(company) { mutableStateOf(company?.latitude?.toString().orEmpty()) }
    var lng by remember(company) { mutableStateOf(company?.longitude?.toString().orEmpty()) }
    var radius by remember(company) { mutableFloatStateOf(company?.radiusMeters ?: 50f) }
    var locating by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var mapPickerOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun fillAddressFromLocation(latitude: Double, longitude: Double) {
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                try {
                    Geocoder(context, Locale("pl", "PL")).getFromLocation(latitude, longitude, 1)?.firstOrNull()
                } catch (_: Exception) { null }
            }
            if (found != null) {
                address = listOfNotNull(
                    found.thoroughfare?.let { street ->
                        found.subThoroughfare?.let { number -> "$street $number" } ?: street
                    },
                    found.locality ?: found.subAdminArea
                ).filter { it.isNotBlank() }.joinToString(", ").ifBlank { found.getAddressLine(0).orEmpty() }
            } else if (address.isBlank()) {
                error = "Pobrano lokalizację, ale nie udało się automatycznie ustalić adresu."
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            locating = true
            LocationHelper.currentLocation(context) { loc ->
                locating = false
                if (loc != null) {
                    lat = "%.7f".format(Locale.US, loc.latitude)
                    lng = "%.7f".format(Locale.US, loc.longitude)
                    fillAddressFromLocation(loc.latitude, loc.longitude)
                    error = null
                } else error = "Nie udało się pobrać lokalizacji."
            }
        }
    }

    fun searchAddress() {
        if (address.isBlank()) { error = "Najpierw wpisz adres."; return }
        searching = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try { Geocoder(context, Locale("pl", "PL")).getFromLocationName(address, 1)?.firstOrNull() } catch (_: Exception) { null }
            }
            searching = false
            if (result == null) error = "Nie znaleziono tego adresu. Dopisz miasto lub popraw adres."
            else {
                lat = "%.7f".format(Locale.US, result.latitude)
                lng = "%.7f".format(Locale.US, result.longitude)
                mapPickerOpen = true
            }
        }
    }

    val la = lat.replace(',', '.').toDoubleOrNull()
    val lo = lng.replace(',', '.').toDoubleOrNull()

    if (mapPickerOpen && la != null && lo != null) {
        LocationPickerScreen(
            initialPoint = GeoPoint(la, lo),
            initialRadius = radius,
            onCancel = { mapPickerOpen = false },
            onConfirm = { point, newRadius ->
                lat = "%.7f".format(Locale.US, point.latitude)
                lng = "%.7f".format(Locale.US, point.longitude)
                radius = newRadius
                mapPickerOpen = false
                error = null
            }
        )
        return
    }

    Scaffold(topBar = {
        SafeTopBar(if (company == null) "Dodaj firmę" else "Edytuj firmę", onBack) {
            IconButton(onClick = {
                val saveLat = lat.replace(',', '.').toDoubleOrNull()
                val saveLng = lng.replace(',', '.').toDoubleOrNull()
                if (name.isBlank() || address.isBlank() || saveLat == null || saveLng == null) error = "Podaj nazwę, adres i wybierz poprawną lokalizację."
                else onSave(Company(company?.id ?: 0, name.trim(), address.trim(), saveLat, saveLng, radius))
            }) { Icon(Icons.Default.Check, "Zapisz") }
        }
    }) { padding ->
        LazyColumn(Modifier.padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { OutlinedTextField(name, { name = it }, label = { Text("Nazwa firmy") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
            item {
                OutlinedTextField(address, { address = it }, label = { Text("Adres firmy") }, placeholder = { Text("np. Ozimska 10, Opole") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { searchAddress() }, enabled = !searching, modifier = Modifier.weight(1f)) {
                        if (searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Search, null)
                        Spacer(Modifier.width(6.dp)); Text(if (searching) "Szukam…" else "Szukaj na mapie")
                    }
                    OutlinedButton(onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                            locating = true
                            LocationHelper.currentLocation(context) { loc ->
                                locating = false
                                if (loc != null) {
                                    lat = "%.7f".format(Locale.US, loc.latitude)
                                    lng = "%.7f".format(Locale.US, loc.longitude)
                                    fillAddressFromLocation(loc.latitude, loc.longitude)
                                    error = null
                                } else error = "Nie udało się pobrać lokalizacji."
                            }
                        } else launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }, enabled = !locating, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.MyLocation, null); Spacer(Modifier.width(6.dp)); Text(if (locating) "Pobieram…" else "Moja lokalizacja")
                    }
                }
            }

            if (la != null && lo != null) {
                item {
                    Card(
                        Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = SoftGray)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.LocationOn, null, tint = BrandBlue)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Lokalizacja ustawiona", fontWeight = FontWeight.Bold)
                                    Text("GPS: $lat, $lng", fontSize = 11.sp, color = Color.DarkGray)
                                    Text("Strefa powiadomienia: ${radius.roundToInt()} m", fontSize = 12.sp, color = BrandBlue, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { mapPickerOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Map, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Wybierz / popraw punkt na mapie")
                            }
                        }
                    }
                }
            } else {
                item { EmptyBox("Wpisz adres i wybierz „Szukaj na mapie” albo użyj swojej lokalizacji.") }
            }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun LocationPickerScreen(
    initialPoint: GeoPoint,
    initialRadius: Float,
    onCancel: () -> Unit,
    onConfirm: (GeoPoint, Float) -> Unit
) {
    var selectedPoint by remember(initialPoint.latitude, initialPoint.longitude) { mutableStateOf(initialPoint) }
    var selectedRadius by remember(initialRadius) { mutableFloatStateOf(initialRadius.coerceIn(10f, 150f)) }
    BackHandler(onBack = onCancel)

    Scaffold(
        topBar = { SafeTopBar("Wybierz lokalizację", onBack = onCancel) },
        bottomBar = {
            Surface(shadowElevation = 8.dp, color = Color.White) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onConfirm(selectedPoint, selectedRadius) },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Check, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Zatwierdź lokalizację", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Anuluj") }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Surface(color = SoftGray) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.TouchApp, null, tint = BrandBlue)
                        Spacer(Modifier.width(8.dp))
                        Text("Dotknij mapy, aby ustawić środek firmy.", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Zasięg", fontWeight = FontWeight.Bold, modifier = Modifier.width(58.dp))
                        Slider(
                            value = selectedRadius,
                            onValueChange = { selectedRadius = (it / 5f).roundToInt() * 5f },
                            valueRange = 10f..150f,
                            steps = 27,
                            modifier = Modifier.weight(1f)
                        )
                        Text("${selectedRadius.roundToInt()} m", fontWeight = FontWeight.Black, color = BrandBlue, modifier = Modifier.width(54.dp))
                    }
                    Text("Kolorowe koło na mapie pokazuje obszar, w którym aplikacja ma wykrywać firmę.", fontSize = 11.sp, color = Color.DarkGray)
                }
            }
            PointPickerMap(
                latitude = selectedPoint.latitude,
                longitude = selectedPoint.longitude,
                radiusMeters = selectedRadius,
                onPoint = { selectedPoint = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Text(
                "Wybrany punkt: %.6f, %.6f • promień: %d m".format(Locale.US, selectedPoint.latitude, selectedPoint.longitude, selectedRadius.roundToInt()),
                fontSize = 11.sp,
                color = Color.Gray,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun PointPickerMap(
    latitude: Double,
    longitude: Double,
    radiusMeters: Float,
    onPoint: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnPoint by rememberUpdatedState(onPoint)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            MapView(context).apply {
                setTileSource(CleanMapTileSource)
                setMultiTouchControls(true)
                controller.setZoom(18.5)
                controller.setCenter(GeoPoint(latitude, longitude))
                overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { currentOnPoint(p); return true }
                    override fun longPressHelper(p: GeoPoint): Boolean { currentOnPoint(p); return true }
                }))
                overlays.add(Polygon().apply {
                    setPoints(Polygon.pointsAsCircle(GeoPoint(latitude, longitude), radiusMeters.toDouble()))
                    fillColor = android.graphics.Color.argb(55, 60, 160, 220)
                    strokeColor = android.graphics.Color.rgb(25, 115, 170)
                    strokeWidth = 3f
                    title = "Strefa firmy"
                })
                overlays.add(Marker(this).apply {
                    position = GeoPoint(latitude, longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = "Lokalizacja firmy"
                })
                overlays.add(CopyrightOverlay(context))
            }
        },
        update = { map ->
            val point = GeoPoint(latitude, longitude)
            map.overlays.filterIsInstance<Marker>().firstOrNull()?.position = point
            map.overlays.filterIsInstance<Polygon>().firstOrNull()?.setPoints(Polygon.pointsAsCircle(point, radiusMeters.toDouble()))
            map.invalidate()
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrderFormScreen(companyId: Long, existing: DeliveryOrder? = null, onBack: () -> Unit, onSave: (DeliveryOrder) -> Unit) {
    val context = LocalContext.current
    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var details by remember(existing) { mutableStateOf(existing?.details.orEmpty()) }
    var recurring by remember(existing) { mutableStateOf(existing?.isRecurring ?: false) }
    var selectedDays by remember(existing) { mutableStateOf(existing?.recurrenceDays ?: emptySet()) }
    var oneTimeDate by remember(existing) { mutableStateOf(existing?.scheduledDate ?: LocalDate.now().plusDays(1)) }
    var notificationEnabled by remember(existing) {
        mutableStateOf(existing?.let { NotificationHelper.isOrderNotificationEnabled(context, companyId, it.title, it.details) } ?: true)
    }
    var error by remember { mutableStateOf<String?>(null) }
    val days = listOf(1 to "Pon", 2 to "Wt", 3 to "Śr", 4 to "Czw", 5 to "Pt", 6 to "Sob", 7 to "Nd")
    val oneTimeDateFormatter = remember { DateTimeFormatter.ofPattern("EEEE, dd.MM.yyyy", Locale("pl", "PL")) }

    fun save() {
        when {
            title.isBlank() -> error = "Wpisz nazwę zamówienia."
            recurring && selectedDays.isEmpty() -> error = "Zaznacz przynajmniej jeden dzień tygodnia."
            else -> {
                NotificationHelper.setOrderNotificationEnabled(context, companyId, title.trim(), details.trim(), notificationEnabled)
                onSave(
                DeliveryOrder(
                    id = existing?.id ?: 0L,
                    companyId = companyId,
                    title = title.trim(),
                    details = details.trim(),
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    deliveredAt = existing?.deliveredAt,
                    recurrenceDays = if (recurring) selectedDays else emptySet(),
                    scheduledDate = if (recurring) null else oneTimeDate,
                    active = existing?.active ?: true
                )
                )
            }
        }
    }

    Scaffold(topBar = {
        SafeTopBar(if (existing == null) "Dodaj zamówienie" else "Edytuj zamówienie", onBack) {
            IconButton(onClick = { save() }) { Icon(Icons.Default.Check, "Zapisz") }
        }
    }) { padding ->
        LazyColumn(
            Modifier.padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item {
                OutlinedTextField(
                    title,
                    { title = it; error = null },
                    label = { Text("Co dostarczyć / dla kogo") },
                    placeholder = { Text("np. Kurczak ostry dla Dawida") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                OutlinedTextField(
                    details,
                    { details = it },
                    label = { Text("Dodatkowe informacje") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Powiadomienie pod firmą", fontWeight = FontWeight.Bold)
                        Text("Włącz, jeśli aplikacja ma przypominać o tym zamówieniu po dojechaniu do firmy.", fontSize = 12.sp, color = Color.Gray)
                    }
                    Switch(checked = notificationEnabled, onCheckedChange = { notificationEnabled = it })
                }
            }
            item {
                Text("RODZAJ ZAMÓWIENIA", fontWeight = FontWeight.Black, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = !recurring,
                        onClick = { recurring = false; error = null },
                        label = { Text("Jednorazowe") },
                        leadingIcon = { if (!recurring) Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = recurring,
                        onClick = { recurring = true; error = null },
                        label = { Text("Cykliczne") },
                        leadingIcon = { if (recurring) Icon(Icons.Default.Repeat, null, Modifier.size(16.dp)) }
                    )
                }
            }

            if (!recurring) {
                item {
                    Text("DZIEŃ REALIZACJI", fontWeight = FontWeight.Black, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            DatePickerDialog(
                                context,
                                { _, year, month, day ->
                                    oneTimeDate = LocalDate.of(year, month + 1, day)
                                    error = null
                                },
                                oneTimeDate.year,
                                oneTimeDate.monthValue - 1,
                                oneTimeDate.dayOfMonth
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Icon(Icons.Default.CalendarMonth, null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            oneTimeDate.format(oneTimeDateFormatter).replaceFirstChar { it.uppercase() },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                item {
                    Text("DNI TYGODNIA", fontWeight = FontWeight.Black, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        days.forEach { (number, label) ->
                            FilterChip(
                                selected = selectedDays.contains(number),
                                onClick = {
                                    selectedDays = if (selectedDays.contains(number)) selectedDays - number else selectedDays + number
                                    error = null
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selectedDays = setOf(1,2,3,4,5) }) { Text("Pon–Pt") }
                        TextButton(onClick = { selectedDays = (1..7).toSet() }) { Text("Codziennie") }
                        TextButton(onClick = { selectedDays = emptySet() }) { Text("Wyczyść") }
                    }
                }
            }

            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                    Text(
                        if (recurring)
                            "Zamówienie będzie automatycznie pojawiało się rano na liście „Do spakowania dzisiaj” w wybrane dni."
                        else
                            "Zamówienie pojawi się w „Do spakowania dzisiaj” tylko w wybranym dniu: ${oneTimeDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}.",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun CompaniesMapScreen(state: UiState, onCompany: (Long) -> Unit, onCompanies: () -> Unit,
    onWallet: () -> Unit, onPacking: () -> Unit, onEarnings: () -> Unit, onCalculator: () -> Unit, onMessages: () -> Unit, onNotes: () -> Unit, onInvoice: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var userLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val selectedCompany = state.companies.firstOrNull { it.id == selectedId }

    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationHelper.currentLocation(context) { loc -> if (loc != null) userLocation = loc.latitude to loc.longitude }
        }
    }

    Scaffold(
        topBar = { SafeTopBar("Mapa firm") },
        bottomBar = { BottomMenu(3, onCompanies, onPacking, {}, onEarnings, onCalculator, onMessages, onNotes, onInvoice, onSettings, onWallet) }
    ) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 12.dp)) {
            if (state.companies.isEmpty()) EmptyBox("Dodaj firmę, aby pojawiła się na mapie.")
            else {
                CompaniesMap(state.companies, state.todayOrders, userLocation, onSelected = { selectedId = it }, modifier = Modifier.weight(1f).fillMaxWidth())
                if (selectedCompany != null) {
                    val count = state.todayOrders.count { it.company.id == selectedCompany.id }
                    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp).border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(selectedCompany.name, fontWeight = FontWeight.Black); Text(selectedCompany.address, fontSize = 12.sp); Text("$count zamówień na dziś", color = BrandBlue, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                            Button(onClick = { onCompany(selectedCompany.id) }) { Text("Otwórz") }
                        }
                    }
                } else Text("Dotknij znacznika firmy.", modifier = Modifier.padding(10.dp), color = Color.Gray)
            }
        }
    }
}

@Composable
private fun CompaniesMap(
    companies: List<Company>,
    todayOrders: List<TodayOrder>,
    userLocation: Pair<Double, Double>?,
    onSelected: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnSelected by rememberUpdatedState(onSelected)
    AndroidView(
        modifier = modifier.border(1.dp, BorderGray, RoundedCornerShape(12.dp)),
        factory = { context -> MapView(context).apply {
            setTileSource(CleanMapTileSource)
            setMultiTouchControls(true)
            controller.setZoom(12.5)
        } },
        update = { map ->
            map.overlays.clear()
            companies.forEach { company ->
                val count = todayOrders.count { it.company.id == company.id }
                val marker = Marker(map).apply {
                    position = GeoPoint(company.latitude, company.longitude); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = company.name; snippet = "$count zamówień na dziś"
                    setOnMarkerClickListener { _, _ -> currentOnSelected(company.id); true }
                }
                map.overlays.add(marker)
            }
            userLocation?.let { (lat, lng) ->
                map.overlays.add(Marker(map).apply { position = GeoPoint(lat, lng); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Twoja lokalizacja" })
            }
            map.overlays.add(CopyrightOverlay(map.context))
            val center = userLocation?.let { GeoPoint(it.first, it.second) } ?: companies.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
            if (center != null) map.controller.setCenter(center)
            map.invalidate()
        }
    )
}

@Composable
private fun EarningsScreen(
    state: UiState,
    onCompanies: () -> Unit,
    onWallet: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onNotes: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onSaveSettings: (WageSettings) -> Unit
) {
    val context = LocalContext.current
    var month by remember { mutableStateOf(YearMonth.now()) }
    var settingsDialog by remember { mutableStateOf(false) }
    val monthEntries = state.workEntries.filter { YearMonth.from(it.date) == month }.sortedByDescending { it.date }
    val vacationUsed = state.workEntries.count { it.isVacation && it.date.year == month.year }
    val vacationRemaining = (state.wageSettings.vacationDays - vacationUsed).coerceAtLeast(0)
    val monthFormatter = remember { DateTimeFormatter.ofPattern("LLLL yyyy", Locale("pl", "PL")) }
    val summary = remember(monthEntries, month) { workSummaryText(monthEntries, month) }
    val csv = remember(monthEntries) { workCsv(monthEntries) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(csv) } }
    }

    if (settingsDialog) WageSettingsDialog(
        current = state.wageSettings,
        onDismiss = { settingsDialog = false },
        onSave = { onSaveSettings(it); settingsDialog = false }
    )

    Scaffold(
        topBar = { SafeTopBar("Zarobki") },
        bottomBar = { BottomMenu(4, onCompanies, onPacking, onMap, {}, onCalculator, onMessages, onNotes, onInvoice, onSettings, onWallet) },
        floatingActionButton = { FloatingActionButton(onClick = onAdd) { Icon(Icons.Default.Add, "Dodaj dzień") } }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 90.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.Default.ChevronLeft, "Poprzedni miesiąc") }
                    Text(month.format(monthFormatter).replaceFirstChar { it.uppercase() }, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.Black, fontSize = 20.sp)
                    IconButton(onClick = { month = month.plusMonths(1) }) { Icon(Icons.Default.ChevronRight, "Następny miesiąc") }
                }
            }
            item {
                Card(Modifier.fillMaxWidth().clickable { settingsDialog = true }.border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Paid, null); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("USTAWIONA STAWKA", fontSize = 11.sp, fontWeight = FontWeight.Black)
                            Text("${money(state.wageSettings.basePay)} / ${formatNumber(state.wageSettings.baseHours)} h", fontWeight = FontWeight.Bold)
                            Text("${money(state.wageSettings.hourlyRate)} za godzinę", fontSize = 12.sp, color = Color.DarkGray)
                            Text("Urlop: $vacationUsed / ${state.wageSettings.vacationDays} • zostało $vacationRemaining dni", fontSize = 12.sp, color = BrandBlue, fontWeight = FontWeight.Bold)
                        }
                        Text("Zmień", color = BrandBlue, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item {
                val base = monthEntries.sumOf { it.basePay }
                val commissions = monthEntries.sumOf { it.commissionTotal }
                val overtime = monthEntries.sumOf { it.overtimePay }
                val homeWork = monthEntries.sumOf { it.homeWorkPay }
                val total = monthEntries.sumOf { it.totalPay }
                Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("PODSUMOWANIE MIESIĄCA", fontWeight = FontWeight.Black, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        SummaryRow("Dni pracy", monthEntries.count { !it.isVacation }.toString())
                        SummaryRow("Dni urlopu", monthEntries.count { it.isVacation }.toString())
                        SummaryRow("Podstawa", money(base))
                        SummaryRow("Prowizje", money(commissions))
                        SummaryRow("Nadgodziny", money(overtime))
                        SummaryRow("Praca w domu", money(homeWork))
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        SummaryRow("RAZEM", money(total), strong = true)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Rozliczenie", summary))
                        android.widget.Toast.makeText(context, "Skopiowano rozliczenie", android.widget.Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(4.dp)); Text("Kopiuj") }
                    OutlinedButton(onClick = {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, summary) }, "Wyślij rozliczenie"))
                    }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(4.dp)); Text("Wyślij") }
                    OutlinedButton(onClick = { exportLauncher.launch("rozliczenie_${month}.csv") }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(4.dp)); Text("CSV") }
                }
            }
            item { Text("DNI PRACY", fontWeight = FontWeight.Black, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
            if (monthEntries.isEmpty()) item { EmptyBox("Nie masz zapisanych dni pracy w tym miesiącu.") }
            items(monthEntries, key = { "work_${it.id}" }) { entry ->
                WorkEntryCard(entry, onEdit = { onEdit(entry.id) }, onDelete = { onDelete(entry.id) })
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), fontWeight = if (strong) FontWeight.Black else FontWeight.Normal)
        Text(value, fontWeight = if (strong) FontWeight.Black else FontWeight.Bold, color = if (strong) BrandBlue else Color.Unspecified)
    }
}

@Composable
private fun WageSettingsDialog(current: WageSettings, onDismiss: () -> Unit, onSave: (WageSettings) -> Unit) {
    var pay by remember(current) { mutableStateOf(formatNumber(current.basePay)) }
    var hours by remember(current) { mutableStateOf(formatNumber(current.baseHours)) }
    var vacationDays by remember(current) { mutableStateOf(current.vacationDays.toString()) }
    val p = pay.replace(',', '.').toDoubleOrNull()
    val h = hours.replace(',', '.').toDoubleOrNull()
    val v = vacationDays.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Domyślna stawka") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(pay, { pay = it }, label = { Text("Podstawa za dzień") }, suffix = { Text("zł") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(hours, { hours = it }, label = { Text("Standardowy dzień pracy") }, suffix = { Text("h") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(vacationDays, { vacationDays = it.filter(Char::isDigit) }, label = { Text("Roczna pula urlopu") }, suffix = { Text("dni") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                if (p != null && h != null && h > 0) Text("Stawka godzinowa: ${money(p / h)}", color = BrandBlue, fontWeight = FontWeight.Bold)
                Text("Zmiana dotyczy nowych wpisów. Stare dni zachowują stawkę, z którą zostały zapisane.", fontSize = 12.sp, color = Color.DarkGray)
            }
        },
        confirmButton = { Button(enabled = p != null && p >= 0 && h != null && h > 0 && v != null && v >= 0, onClick = { onSave(WageSettings(p!!, h!!, v!!)) }) { Text("Zapisz") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

@Composable
private fun WorkEntryCard(entry: WorkEntry, onEdit: () -> Unit, onDelete: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Usunąć ten dzień?") }, confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text("Usuń") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("Anuluj") } })
    Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), fontWeight = FontWeight.Black, fontSize = 17.sp)
                    if (entry.isVacation) Text("🏖️ URLOP", fontSize = 12.sp, color = BrandBlue, fontWeight = FontWeight.Black)
                    else Text("${minutesText(entry.startMinutes)} – ${minutesText(entry.endMinutes)} • ${entry.workedMinutes / 60} h ${entry.workedMinutes % 60} min", fontSize = 12.sp, color = Color.DarkGray)
                }
                Text(money(entry.totalPay), fontWeight = FontWeight.Black, fontSize = 18.sp, color = BrandBlue)
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Edytuj") }
                IconButton(onClick = { confirm = true }) { Icon(Icons.Default.DeleteOutline, "Usuń") }
            }
            HorizontalDivider(Modifier.padding(vertical = 7.dp))
            Text(if (entry.isVacation) "Płatny urlop: ${money(entry.basePay)}" else "Podstawa: ${money(entry.basePay)}", fontSize = 13.sp, fontWeight = if (entry.isVacation) FontWeight.Bold else FontWeight.Normal)
            if (!entry.isVacation && entry.commissions.isNotEmpty()) Text("Prowizje: ${entry.commissions.joinToString(" + ") { money(it) }} = ${money(entry.commissionTotal)}", fontSize = 13.sp)
            if (!entry.isVacation && entry.overtimeMinutes > 0) Text("Nadgodziny: ${entry.overtimeMinutes / 60}:${(entry.overtimeMinutes % 60).toString().padStart(2, '0')} = ${money(entry.overtimePay)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (!entry.isVacation && entry.homeWorkMinutes > 0) {
                Surface(shape = RoundedCornerShape(8.dp), color = SoftGray, modifier = Modifier.padding(top = 5.dp)) {
                    Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.HomeWork, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Dom: ${entry.homeWorkMinutes / 60}:${(entry.homeWorkMinutes % 60).toString().padStart(2, '0')} • ${money(entry.homeWorkPay)}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (!entry.isVacation && entry.overtimeReason.isNotBlank()) Text("Powód: ${entry.overtimeReason}", fontSize = 12.sp, color = Color.DarkGray)
        }
    }
}

@Composable
private fun EarningsFormScreen(settings: WageSettings, existing: WorkEntry? = null, onBack: () -> Unit, onSave: (WorkEntry) -> Unit) {
    val context = LocalContext.current
    val commissionRates = remember { loadCommissionRates(context) }
    var commissionQuantities by remember(existing?.id) { mutableStateOf(commissionRates.associate { it.companyName to "" }) }
    var date by remember(existing?.id) { mutableStateOf(existing?.date ?: LocalDate.now()) }
    var pay by remember(existing?.id) { mutableStateOf(formatNumber(existing?.basePay ?: settings.basePay)) }
    var hours by remember(existing?.id) { mutableStateOf(formatNumber(existing?.baseHours ?: settings.baseHours)) }
    var start by remember(existing?.id) { mutableStateOf(existing?.let { minutesText(it.startMinutes) } ?: "05:00") }
    var end by remember(existing?.id) { mutableStateOf(existing?.let { minutesText(it.endMinutes) } ?: "12:15") }
    var commissions by remember(existing?.id) { mutableStateOf(existing?.commissions?.joinToString(" + ") { formatNumber(it) } ?: "") }
    var homeWork by remember(existing?.id) { mutableStateOf(existing?.let { minutesText(it.homeWorkMinutes) } ?: "00:00") }
    var reason by remember(existing?.id) { mutableStateOf(existing?.overtimeReason ?: "") }
    var isVacation by remember(existing?.id) { mutableStateOf(existing?.isVacation ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun showTimePicker(current: String, onPicked: (String) -> Unit) {
        val minutes = parseTimeMinutes(current) ?: 0
        android.app.TimePickerDialog(
            context,
            { _, hour, minute -> onPicked("%02d:%02d".format(hour, minute)) },
            minutes / 60,
            minutes % 60,
            true
        ).show()
    }

    fun buildEntry(): WorkEntry? {
        val p = pay.replace(',', '.').toDoubleOrNull()
        val h = hours.replace(',', '.').toDoubleOrNull()
        val sm = if (isVacation) 0 else parseTimeMinutes(start)
        val em = if (isVacation) 0 else parseTimeMinutes(end)
        val home = if (isVacation) 0 else parseTimeMinutes(homeWork)
        if (p == null || p < 0 || h == null || h <= 0 || sm == null || em == null || (!isVacation && em < sm) || home == null) return null
        val otherCommissions = commissions.replace(',', '.').split(Regex("[+;\\s]+")).mapNotNull { it.trim().takeIf(String::isNotBlank)?.toDoubleOrNull() }
        val calculatedCommissions = commissionRates.mapNotNull { rate ->
            val quantity = commissionQuantities[rate.companyName]?.toIntOrNull() ?: 0
            if (quantity > 0) rate.rate * quantity else null
        }
        val comm = if (isVacation) emptyList() else otherCommissions + calculatedCommissions
        return WorkEntry(
            id = existing?.id ?: 0L,
            date = date,
            basePay = p,
            baseHours = h,
            startMinutes = sm,
            endMinutes = em,
            commissions = comm,
            overtimeReason = if (isVacation) "Urlop" else reason.trim(),
            homeWorkMinutes = home,
            isVacation = isVacation
        )
    }
    val preview = buildEntry()

    Scaffold(topBar = { SafeTopBar(if (existing == null) "Dodaj dzień pracy" else "Edytuj dzień pracy", onBack) { IconButton(onClick = {
        val entry = buildEntry()
        if (entry == null) error = "Sprawdź stawkę i godziny pracy." else onSave(entry)
    }) { Icon(Icons.Default.Check, "Zapisz") } } }) { padding ->
        LazyColumn(Modifier.padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                OutlinedButton(onClick = {
                    android.app.DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text(date.format(DateTimeFormatter.ofPattern("EEEE, dd.MM.yyyy", Locale("pl", "PL"))).replaceFirstChar { it.uppercase() }) }
            }
            item {
                Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = if (isVacation) SoftGray else Color.White)) {
                    Row(Modifier.fillMaxWidth().clickable { isVacation = !isVacation }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isVacation, onCheckedChange = { isVacation = it })
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Urlop", fontWeight = FontWeight.Black)
                            Text("Zapisz ten dzień jako płatny dzień urlopowy", fontSize = 12.sp, color = Color.DarkGray)
                        }
                    }
                }
            }
            item { OutlinedTextField(pay, { pay = it }, label = { Text("Podstawa za dzień") }, suffix = { Text("zł") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) }
            item { OutlinedTextField(hours, { hours = it }, label = { Text("Standardowa liczba godzin") }, suffix = { Text("h") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) }
            if (!isVacation) item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showTimePicker(start) { start = it } }, modifier = Modifier.weight(1f).height(58.dp)) {
                        Icon(Icons.Default.Schedule, null)
                        Spacer(Modifier.width(8.dp))
                        Column { Text("Od", fontSize = 11.sp); Text(start, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                    }
                    OutlinedButton(onClick = { showTimePicker(end) { end = it } }, modifier = Modifier.weight(1f).height(58.dp)) {
                        Icon(Icons.Default.Schedule, null)
                        Spacer(Modifier.width(8.dp))
                        Column { Text("Do", fontSize = 11.sp); Text(end, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                    }
                }
            }
            if (!isVacation) item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Praca w domu", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Dodatkowo płatna wg stawki godzinowej", fontSize = 10.sp, color = Color.DarkGray)
                    }
                    OutlinedButton(onClick = { showTimePicker(homeWork) { homeWork = it } }, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(48.dp)) {
                        Icon(Icons.Default.HomeWork, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(homeWork, fontWeight = FontWeight.Black)
                    }
                }
            }
            if (!isVacation && commissionRates.isNotEmpty()) item {
                Card(colors = CardDefaults.cardColors(containerColor = SoftGray), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("PROWIZJE FIRMOWE", fontWeight = FontWeight.Black, fontSize = 13.sp)
                        commissionRates.forEach { rate ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(rate.companyName, fontWeight = FontWeight.Bold)
                                    Text("${money(rate.rate)} / szt.", fontSize = 11.sp, color = Color.Gray)
                                }
                                OutlinedTextField(
                                    value = commissionQuantities[rate.companyName].orEmpty(),
                                    onValueChange = { value -> commissionQuantities = commissionQuantities.toMutableMap().apply { put(rate.companyName, value.filter(Char::isDigit)) } },
                                    label = { Text("Ilość") },
                                    singleLine = true,
                                    modifier = Modifier.width(105.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                Text("${money((commissionQuantities[rate.companyName]?.toIntOrNull() ?: 0) * rate.rate)}", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            if (!isVacation) item {
                OutlinedTextField(
                    value = commissions,
                    onValueChange = { value ->
                        commissions = value.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' || ch == ',' || ch == '.' }
                    },
                    label = { Text("Inne prowizje (zł)") },
                    placeholder = { Text("np. 1 + 10") },
                    supportingText = { Text("Dodatkowe kwoty poza prowizjami firmowymi") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    singleLine = true
                )
            }
            if (!isVacation) item {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Powód nadgodzin / notatka") },
                    placeholder = { Text("np. szkoły Brzeg, Meriva szyba") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        val entry = buildEntry()
                        if (entry == null) error = "Sprawdź stawkę i godziny pracy." else onSave(entry)
                    })
                )
            }
            if (preview != null) item {
                Card(colors = CardDefaults.cardColors(containerColor = SoftGray), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("WYLICZENIE", fontWeight = FontWeight.Black, fontSize = 12.sp)
                        if (preview.isVacation) {
                            Text("🏖️ Dzień urlopowy", fontWeight = FontWeight.Bold, color = BrandBlue)
                            Text("Płatne jak standardowy dzień: ${money(preview.basePay)}")
                        } else {
                            Text("Praca: ${minutesText(preview.startMinutes)} – ${minutesText(preview.endMinutes)}")
                            Text("Stawka: ${money(preview.hourlyRate)}/h")
                            Text("Nadgodziny: ${preview.overtimeMinutes / 60}:${(preview.overtimeMinutes % 60).toString().padStart(2, '0')} = ${money(preview.overtimePay)}")
                            Text("Prowizje: ${money(preview.commissionTotal)}")
                            if (preview.homeWorkMinutes > 0) Text("Praca w domu: ${preview.homeWorkMinutes / 60}:${(preview.homeWorkMinutes % 60).toString().padStart(2, '0')} = ${money(preview.homeWorkPay)}")
                        }
                        Spacer(Modifier.height(5.dp)); Text("Razem: ${money(preview.totalPay)}", fontWeight = FontWeight.Black, fontSize = 20.sp, color = BrandBlue)
                    }
                }
            }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) } }
            item { Button(onClick = { val entry = buildEntry(); if (entry == null) error = "Sprawdź stawkę i godziny pracy." else onSave(entry) }, modifier = Modifier.fillMaxWidth().height(54.dp)) { Text(if (existing == null) "Zapisz dzień" else "Zapisz zmiany", fontWeight = FontWeight.Bold) } }
        }
    }
}

@Composable
private fun CalculatorScreen(onCompanies: () -> Unit,
    onWallet: () -> Unit, onPacking: () -> Unit, onMap: () -> Unit, onEarnings: () -> Unit, onMessages: () -> Unit, onNotes: () -> Unit, onInvoice: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sniadaniowcy_prefs", Context.MODE_PRIVATE) }
    var display by remember { mutableStateOf("0") }
    var stored by remember { mutableStateOf<Double?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    var replace by remember { mutableStateOf(true) }
    var history by remember {
        mutableStateOf(
            prefs.getString("calculator_history", "")
                .orEmpty()
                .split('\n')
                .filter { it.isNotBlank() }
                .take(10)
        )
    }
    var historyExpanded by remember { mutableStateOf(false) }

    fun current() = display.replace(',', '.').toDoubleOrNull() ?: 0.0
    fun show(v: Double) { display = if (v.isFinite()) formatNumber(v) else "Błąd" }
    fun applyPending(rhs: Double): Double {
        val lhs = stored ?: rhs
        return when (pending) { "+" -> lhs + rhs; "−" -> lhs - rhs; "×" -> lhs * rhs; "÷" -> if (rhs == 0.0) Double.NaN else lhs / rhs; else -> rhs }
    }
    fun digit(d: String) {
        if (display == "Błąd" || replace) { display = if (d == ",") "0," else d; replace = false }
        else if (d == "," && display.contains(',')) Unit else if (display.length < 14) display += d
    }
    fun op(o: String) {
        val v = current()
        if (pending != null && !replace) {
            val r = applyPending(v)
            show(r)
            stored = r
        } else stored = v
        pending = o
        replace = true
    }

    Scaffold(topBar = { SafeTopBar("Kalkulator") }, bottomBar = { BottomMenu(5, onCompanies, onPacking, onMap, onEarnings, {}, onMessages, onNotes, onInvoice, onSettings, onWallet) }) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 16.dp, vertical = 10.dp).fillMaxSize(),
            verticalArrangement = Arrangement.Top
        ) {
            Text("Ostatnie wyniki", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
            Spacer(Modifier.height(4.dp))
            Card(
                Modifier.fillMaxWidth().heightIn(min = 74.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, BorderGray)
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.End) {
                    if (history.isEmpty()) {
                        Text("Brak wcześniejszych obliczeń", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        history.take(if (historyExpanded) 10 else 3).forEachIndexed { index, item ->
                            Text(item, fontSize = if (index == 0) 14.sp else 12.sp, fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Normal, color = if (index == 0) Color.DarkGray else Color.Gray, maxLines = 1)
                        }
                        if (history.size > 3) {
                            TextButton(onClick = { historyExpanded = !historyExpanded }, contentPadding = PaddingValues(0.dp)) {
                                Text(if (historyExpanded) "Zwiń" else "Pokaż ostatnie ${minOf(10, history.size)}")
                                Spacer(Modifier.width(3.dp))
                                Icon(if (historyExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Card(
                Modifier.fillMaxWidth().height(126.dp).border(1.dp, BorderGray, RoundedCornerShape(14.dp)),
                colors = CardDefaults.cardColors(containerColor = SoftGray)
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.Bottom) {
                    if (stored != null && pending != null) {
                        Text("${formatNumber(stored!!)} ${pending!!}", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End, fontSize = 16.sp, color = Color.Gray, maxLines = 1)
                    }
                    Text(display, Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End, fontSize = 46.sp, fontWeight = FontWeight.Black, maxLines = 1)
                }
            }
            Spacer(Modifier.height(12.dp))
            val rows = listOf(listOf("C", "±", "⌫", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"), listOf("1", "2", "3", "+"), listOf("0", "00", ",", "="))
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { key ->
                        Button(
                            onClick = {
                                when (key) {
                                    "C" -> { display = "0"; stored = null; pending = null; replace = true }
                                    "±" -> show(-current())
                                    "⌫" -> if (!replace && display.length > 1) display = display.dropLast(1) else display = "0"
                                    "+", "−", "×", "÷" -> op(key)
                                    "=" -> {
                                        if (pending != null) {
                                            val lhs = stored ?: current()
                                            val rhs = current()
                                            val operation = pending!!
                                            val result = applyPending(rhs)
                                            val resultText = if (result.isFinite()) formatNumber(result) else "Błąd"
                                            history = (listOf("${formatNumber(lhs)} $operation ${formatNumber(rhs)} = $resultText") + history).take(10)
                                            prefs.edit().putString("calculator_history", history.joinToString("\n")).apply()
                                            show(result)
                                            stored = null
                                            pending = null
                                            replace = true
                                        }
                                    }
                                    else -> digit(key)
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 3.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(0.dp)
                        ) { Text(key, fontSize = 21.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

private fun parseTimeMinutes(value: String): Int? {
    val parts = value.trim().split(':')
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

private fun minutesText(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
private fun formatNumber(value: Double): String = if (kotlin.math.abs(value - value.roundToInt()) < 0.000001) value.roundToInt().toString() else String.format(Locale("pl", "PL"), "%.2f", value).trimEnd('0').trimEnd(',')
private fun money(value: Double): String = String.format(Locale("pl", "PL"), "%.2f zł", value)

private fun workSummaryText(entries: List<WorkEntry>, month: YearMonth): String {
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM")
    val lines = entries.sortedBy { it.date }.mapNotNull { e ->
        if (e.isVacation) return@mapNotNull null
        val comm = if (e.commissions.isEmpty()) "" else " (${e.commissions.joinToString(" ") { "+${formatNumber(it)}" }})"
        val reason = if (e.overtimeReason.isBlank()) "" else " (${e.overtimeReason})"
        "${e.date.format(dateFmt)} - ${formatNumber(e.basePay)}$comm / ${minutesText(e.startMinutes)} - ${minutesText(e.endMinutes)}$reason"
    }
    val base = entries.sumOf { it.basePay }
    val comm = entries.sumOf { it.commissionTotal }
    val overtime = entries.sumOf { it.overtimePay }
    val total = entries.sumOf { it.totalPay }
    val header = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale("pl", "PL"))).replaceFirstChar { it.uppercase() }
    return buildString {
        appendLine("Rozliczenie - $header")
        appendLine()
        lines.forEach { appendLine(it) }
        appendLine()
        appendLine("Podstawa: ${money(base)}")
        appendLine("Prowizje: ${money(comm)}")
        appendLine("Nadgodziny: ${money(overtime)}")
        append("RAZEM: ${money(total)}")
    }
}

private fun workCsv(entries: List<WorkEntry>): String = buildString {
    appendLine("Data;Urlop;Podstawa;Godziny standardowe;Od;Do;Prowizje;Nadgodziny min;Kwota nadgodzin;Praca w domu min;Kwota pracy w domu;Powod;Razem")
    entries.sortedBy { it.date }.forEach { e ->
        appendLine(listOf(e.date.toString(), if (e.isVacation) "TAK" else "NIE", formatNumber(e.basePay), formatNumber(e.baseHours), minutesText(e.startMinutes), minutesText(e.endMinutes), formatNumber(e.commissionTotal), e.overtimeMinutes.toString(), formatNumber(e.overtimePay), e.homeWorkMinutes.toString(), formatNumber(e.homeWorkPay), e.overtimeReason.replace(';', ','), formatNumber(e.totalPay)).joinToString(";"))
    }
}



private fun openWhatsAppPreparedMessage(context: Context, targetJid: String, message: String) {
    val cleanTarget = targetJid.trim()
    if (cleanTarget.isNotEmpty()) {
        val directUri = Uri.parse("whatsapp://send?jid=${Uri.encode(cleanTarget)}&text=${Uri.encode(message)}")
        val directIntent = Intent(Intent.ACTION_VIEW, directUri).apply { setPackage("com.whatsapp") }
        try {
            context.startActivity(directIntent)
            return
        } catch (_: Exception) { }
    }

    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, message)
        setPackage("com.whatsapp")
    }
    try {
        context.startActivity(shareIntent)
    } catch (_: Exception) {
        val fallback = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }
        context.startActivity(Intent.createChooser(fallback, "Wyślij wiadomość"))
    }
}

@Composable
private fun MessagesScreen(
    onCompanies: () -> Unit,
    onWallet: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onNotes: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("whatsapp_messages", Context.MODE_PRIVATE) }

    fun loadMessages(): List<String> {
        val count = prefs.getInt("message_count", -1)
        if (count >= 0) return (0 until count).mapNotNull { i ->
            prefs.getString("message_$i", null)?.takeIf { it.isNotBlank() }
        }
        // Migration from the previous fixed four-message version.
        return listOf(
            prefs.getString("msg1", "Jestem na miejscu") ?: "Jestem na miejscu",
            prefs.getString("msg2", "Będę za 1 minutę") ?: "Będę za 1 minutę",
            prefs.getString("msg3", "Będę za 2 minuty") ?: "Będę za 2 minuty",
            prefs.getString("msg4", "Będę za 5 minut") ?: "Będę za 5 minut"
        )
    }

    var messages by remember { mutableStateOf(loadMessages()) }
    var configOpen by remember { mutableStateOf(false) }

    if (configOpen) {
        var editMessages by remember(messages) { mutableStateOf(messages) }

        AlertDialog(
            onDismissRequest = { configOpen = false },
            title = { Text("Ustawienia wiadomości", fontWeight = FontWeight.Black) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Text("Szybkie wiadomości", fontWeight = FontWeight.Bold) }
                    itemsIndexed(editMessages, key = { index, _ -> index }) { index, message ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = message,
                                onValueChange = { value ->
                                    editMessages = editMessages.toMutableList().also { it[index] = value }
                                },
                                label = { Text("Wiadomość ${index + 1}") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    if (editMessages.size > 1) {
                                        editMessages = editMessages.toMutableList().also { it.removeAt(index) }
                                    }
                                },
                                enabled = editMessages.size > 1
                            ) {
                                Icon(Icons.Default.Delete, "Usuń wiadomość")
                            }
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = { editMessages = editMessages + "" },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Dodaj wiadomość")
                        }
                    }
                    item {
                        Text(
                            "Możesz mieć dowolną liczbę szybkich wiadomości. Przycisk kosza usuwa daną wiadomość.",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cleaned = editMessages.map { it.trim() }.filter { it.isNotBlank() }
                        .ifEmpty { listOf("Jestem na miejscu") }
                    messages = cleaned
                    prefs.edit().apply {
                        clear()
                        putInt("message_count", cleaned.size)
                        cleaned.forEachIndexed { index, message -> putString("message_$index", message) }
                        apply()
                    }
                    configOpen = false
                }) { Text("Zapisz") }
            },
            dismissButton = { TextButton(onClick = { configOpen = false }) { Text("Anuluj") } }
        )
    }

    Scaffold(
        topBar = { SafeTopBar("Wiadomości", actions = { IconButton(onClick = { configOpen = true }) { Icon(Icons.Default.Settings, "Ustaw wiadomości") } }) },
        bottomBar = { BottomMenu(6, onCompanies, onPacking, onMap, onEarnings, onCalculator, {}, onNotes, onInvoice, onSettings, onWallet) }
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Szybkie wiadomości WhatsApp", fontWeight = FontWeight.Black, fontSize = 20.sp)
            Text("Wybierz tekst, potem wskaż grupę w WhatsAppie.", color = Color.Gray, fontSize = 13.sp)
            messages.forEach { message ->
                Button(
                    onClick = { openWhatsAppPreparedMessage(context, "", message) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Send, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        message,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }
        }
    }
}

@Composable
private fun NotesScreen(
    onCompanies: () -> Unit,
    onWallet: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onInvoice: () -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("loose_notes", Context.MODE_PRIVATE) }

    fun migrateOldNotesIfNeeded(): String {
        val existing = prefs.getString("notepad_text", null)
        if (existing != null) return existing
        return runCatching {
            val array = JSONArray(prefs.getString("notes_json", "[]") ?: "[]")
            buildString {
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    val title = o.optString("title", "").trim()
                    val text = o.optString("text", "").trim()
                    if (title.isNotBlank()) appendLine(title)
                    if (text.isNotBlank()) appendLine(text)
                    if (i < array.length() - 1 && (title.isNotBlank() || text.isNotBlank())) appendLine()
                }
            }.trimEnd()
        }.getOrDefault("")
    }

    var text by remember { mutableStateOf(migrateOldNotesIfNeeded()) }

    Scaffold(
        topBar = {
            SafeTopBar("Notatnik", actions = {
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Ustawienia") }
            })
        },
        bottomBar = { BottomMenu(7, onCompanies, onPacking, onMap, onEarnings, onCalculator, onMessages, {}, onInvoice, onSettings, onWallet) }
    ) { padding ->
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                prefs.edit().putString("notepad_text", it).apply()
            },
            placeholder = { Text("Wpisz tutaj luźne notatki…") },
            modifier = Modifier
                .padding(padding)
                .imePadding()
                .fillMaxSize()
                .padding(14.dp),
            textStyle = LocalTextStyle.current.copy(fontSize = 16.sp),
            shape = RoundedCornerShape(14.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InvoiceScreen(
    onCompanies: () -> Unit,
    onWallet: () -> Unit,
    onPacking: () -> Unit,
    onMap: () -> Unit,
    onEarnings: () -> Unit,
    onCalculator: () -> Unit,
    onMessages: () -> Unit,
    onNotes: () -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("invoice_module", Context.MODE_PRIVATE) }
    var products by remember {
        mutableStateOf(invoiceProductsFromJson(prefs.getString("products", null)))
    }
    var records by remember {
        mutableStateOf(invoiceRecordsFromJson(prefs.getString("records", null)))
    }
    var counts by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var walletMode by remember { mutableIntStateOf(0) }

    fun saveProducts(newProducts: List<InvoiceProduct>) {
        products = newProducts
        prefs.edit().putString("products", invoiceProductsToJson(newProducts)).apply()
    }
    fun saveRecords(newRecords: List<InvoiceRecord>) {
        records = newRecords
        prefs.edit().putString("records", invoiceRecordsToJson(newRecords)).apply()
    }

    val categoryOrder = listOf("Słodka bułka", "Napój", "Kanapka", "Sałatka", "Deser", "Zupa", "Burger", "Tortilla", "Obiad")
    val categories = products.groupBy { it.category }.toList().sortedWith(
        compareBy<Pair<String, List<InvoiceProduct>>> { categoryOrder.indexOf(it.first).let { idx -> if (idx < 0) Int.MAX_VALUE else idx } }
            .thenBy { it.first.lowercase(Locale.getDefault()) }
    )
    // Automatyczne grupowanie: od 3 wariantów cenowych powstaje duży kafelek kategorii.
    // Przy 1-2 wariantach każda pozycja zostaje małym, bezpośrednim kafelkiem z +/-.
    val largeCategories = categories.filter { it.second.size >= 3 }
    val smallProducts = categories.filter { it.second.size < 3 }.flatMap { it.second.sortedBy { product -> product.price } }
    val total = products.sumOf { it.price * (counts[it.id] ?: 0) }
    val selectedItems = products.filter { (counts[it.id] ?: 0) > 0 }

    if (selectedCategory != null) {
        val category = selectedCategory!!
        val variants = products.filter { it.category == category }.sortedBy { it.price }
        AlertDialog(
            onDismissRequest = { selectedCategory = null },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Category, null, tint = BrandBlue, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(category, fontWeight = FontWeight.Black, fontSize = 22.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Wybierz cenę i ilość", fontSize = 13.sp, color = Color.Gray)
                    variants.forEach { product ->
                        val qty = counts[product.id] ?: 0
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            tonalElevation = if (qty > 0) 3.dp else 0.dp,
                            color = if (qty > 0) Color(0xFFEAF7ED) else SoftGray,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${formatNumber(product.price)} zł", fontWeight = FontWeight.Black, fontSize = 19.sp, modifier = Modifier.weight(1f))
                                FilledTonalIconButton(onClick = {
                                    val newQty = (qty - 1).coerceAtLeast(0)
                                    counts = counts.toMutableMap().apply { if (newQty == 0) remove(product.id) else put(product.id, newQty) }
                                }, enabled = qty > 0) { Icon(Icons.Default.Remove, "Minus") }
                                Text(qty.toString(), modifier = Modifier.width(42.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                FilledIconButton(onClick = {
                                    counts = counts.toMutableMap().apply { put(product.id, qty + 1) }
                                }) { Icon(Icons.Default.Add, "Plus") }
                            }
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { selectedCategory = null }) { Text("Gotowe") } }
        )
    }

    if (settingsOpen) {
        var newCategory by remember { mutableStateOf("") }
        var newPrice by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { settingsOpen = false },
            title = { Text("Produkty na fakturę", fontWeight = FontWeight.Black) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("Dodaj produkt", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(newCategory, { newCategory = it }, label = { Text("Nazwa / kategoria") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            newPrice,
                            { newPrice = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' } },
                            label = { Text("Cena") },
                            suffix = { Text("zł") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = {
                                val price = newPrice.replace(',', '.').toDoubleOrNull()
                                val name = newCategory.trim()
                                if (name.isNotBlank() && price != null && price > 0) {
                                    val nextId = (products.maxOfOrNull { it.id } ?: 0L) + 1L
                                    saveProducts(products + InvoiceProduct(nextId, name, price))
                                    newCategory = ""
                                    newPrice = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Dodaj") }
                        HorizontalDivider(Modifier.padding(top = 10.dp))
                    }
                    items(products.sortedWith(compareBy<InvoiceProduct> { it.category }.thenBy { it.price }), key = { it.id }) { product ->
                        var editMode by remember(product.id) { mutableStateOf(false) }
                        var editName by remember(product.id, product.category) { mutableStateOf(product.category) }
                        var editPrice by remember(product.id, product.price) { mutableStateOf(formatNumber(product.price)) }
                        if (editMode) {
                            Card(colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(editName, { editName = it }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(editPrice, { editPrice = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' } }, label = { Text("Cena") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = { editMode = false }) { Text("Anuluj") }
                                        Button(onClick = {
                                            val price = editPrice.replace(',', '.').toDoubleOrNull()
                                            if (editName.trim().isNotBlank() && price != null && price > 0) {
                                                saveProducts(products.map { if (it.id == product.id) it.copy(category = editName.trim(), price = price) else it })
                                                editMode = false
                                            }
                                        }) { Text("Zapisz") }
                                    }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(product.category, fontWeight = FontWeight.Bold)
                                    Text("${formatNumber(product.price)} zł", color = Color.DarkGray, fontSize = 13.sp)
                                }
                                IconButton(onClick = { editMode = true }) { Icon(Icons.Default.Edit, "Edytuj") }
                                IconButton(onClick = {
                                    saveProducts(products.filterNot { it.id == product.id })
                                    counts = counts - product.id
                                }) { Icon(Icons.Default.Delete, "Usuń", tint = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                    item {
                        OutlinedButton(onClick = { saveProducts(defaultInvoiceProducts()) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Przywróć listę podstawową")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { settingsOpen = false }) { Text("Zamknij") } }
        )
    }

    if (historyOpen) {
        val nowMonth = YearMonth.now()
        val monthRecords = records.filter {
            val date = java.time.Instant.ofEpochMilli(it.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            YearMonth.from(date) == nowMonth
        }
        val aggregated = monthRecords.flatMap { it.lines }
            .groupBy { it.category to it.price }
            .map { (key, lines) -> InvoiceLine(key.first, key.second, lines.sumOf { it.quantity }) }
            .sortedWith(compareBy<InvoiceLine> { it.category }.thenBy { it.price })
        val monthTotal = aggregated.sumOf { it.price * it.quantity }
        val monthText = buildString {
            appendLine("Rozliczenie ${nowMonth.format(DateTimeFormatter.ofPattern("MM.yyyy"))}")
            aggregated.forEach { line -> appendLine("${line.quantity}x${formatNumber(line.price)} ${line.category.lowercase(Locale("pl", "PL"))}") }
            append("Razem: ${formatNumber(monthTotal)} zł")
        }
        AlertDialog(
            onDismissRequest = { historyOpen = false },
            title = { Text("Historia • ${nowMonth.format(DateTimeFormatter.ofPattern("MM.yyyy"))}", fontWeight = FontWeight.Black) },
            text = {
                Column {
                    Text("Suma miesiąca: ${formatNumber(monthTotal)} zł", fontWeight = FontWeight.Black, fontSize = 20.sp)
                    Spacer(Modifier.height(8.dp))
                    if (monthRecords.isEmpty()) Text("Brak zapisanych pobrań w tym miesiącu.", color = Color.Gray)
                    else LazyColumn(Modifier.heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(monthRecords.sortedByDescending { it.timestamp }, key = { it.id }) { record ->
                            val dt = java.time.Instant.ofEpochMilli(record.timestamp).atZone(java.time.ZoneId.systemDefault())
                            val recordTotal = record.lines.sumOf { it.price * it.quantity }
                            Card(colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(dt.format(DateTimeFormatter.ofPattern("dd.MM HH:mm")), fontWeight = FontWeight.Bold)
                                        Text(record.lines.joinToString(" • ") { "${it.quantity}×${formatNumber(it.price)} ${it.category}" }, fontSize = 12.sp, color = Color.DarkGray)
                                        Text("${formatNumber(recordTotal)} zł", fontWeight = FontWeight.Black, color = BrandBlue)
                                    }
                                    IconButton(onClick = { saveRecords(records.filterNot { it.id == record.id }) }) {
                                        Icon(Icons.Default.Delete, "Usuń", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Rozliczenie faktury", monthText))
                }, enabled = monthRecords.isNotEmpty()) { Icon(Icons.Default.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text("Kopiuj rozliczenie") }
            },
            dismissButton = { TextButton(onClick = { historyOpen = false }) { Text("Zamknij") } }
        )
    }

    Scaffold(
        topBar = {
            SafeTopBar("Faktura", actions = {
                IconButton(onClick = { historyOpen = true }) { Icon(Icons.Default.History, "Historia") }
                IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Default.Settings, "Produkty") }
            })
        },
        bottomBar = { BottomMenu(8, onCompanies, onPacking, onMap, onEarnings, onCalculator, onMessages, onNotes, {}, onSettings, onWallet) }
    ) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 14.dp).fillMaxSize()) {
            Text("Wybierz kategorię", fontWeight = FontWeight.Black, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))
            Text("Dotknij kafelka, potem wybierz cenę i ilość.", fontSize = 12.sp, color = Color.Gray)
            Spacer(Modifier.height(10.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 10.dp)) {
                if (largeCategories.isNotEmpty()) {
                    item {
                        Text("Kategorie", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.DarkGray)
                    }
                    items(largeCategories, key = { "large_${it.first}" }) { (category, variants) ->
                        val selectedQty = variants.sumOf { counts[it.id] ?: 0 }
                        val range = variants.sortedBy { it.price }
                        val priceLabel = "${formatNumber(range.first().price)}–${formatNumber(range.last().price)} zł"
                        val categoryPress = remember(category) { MutableInteractionSource() }
                        val categoryPressed by categoryPress.collectIsPressedAsState()
                        val categoryScale by animateFloatAsState(
                            targetValue = if (categoryPressed) 0.965f else 1f,
                            animationSpec = tween(120),
                            label = "invoiceCategoryPress"
                        )
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(118.dp)
                                .graphicsLayer {
                                    scaleX = categoryScale
                                    scaleY = categoryScale
                                }
                                .clickable(
                                    interactionSource = categoryPress,
                                    indication = null
                                ) { selectedCategory = category },
                            shape = RoundedCornerShape(22.dp),
                            elevation = CardDefaults.cardElevation(defaultElevation = if (selectedQty > 0) 6.dp else 3.dp),
                            colors = CardDefaults.cardColors(containerColor = if (selectedQty > 0) Color(0xFFEAF7ED) else Color(0xFFF7F8FA)),
                            border = if (selectedQty > 0) BorderStroke(1.5.dp, Color(0xFF2E7D32)) else BorderStroke(1.dp, BorderGray)
                        ) {
                            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Category, null, tint = BrandBlue, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(category, fontWeight = FontWeight.Black, fontSize = 19.sp, modifier = Modifier.weight(1f))
                                    if (selectedQty > 0) Surface(shape = RoundedCornerShape(50), color = Color(0xFF2E7D32)) {
                                        Text("$selectedQty", color = Color.White, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(priceLabel, color = BrandBlue, fontWeight = FontWeight.Black, fontSize = 17.sp, modifier = Modifier.weight(1f))
                                    Text("${variants.size} ceny • wybierz", color = Color.Gray, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                if (smallProducts.isNotEmpty()) {
                    item {
                        Text("Pojedyncze pozycje", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.DarkGray, modifier = Modifier.padding(top = if (largeCategories.isNotEmpty()) 4.dp else 0.dp))
                    }
                    items(smallProducts.chunked(2)) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { product ->
                                val qty = counts[product.id] ?: 0
                                var tilePulse by remember(product.id) { mutableStateOf(false) }
                                val tileScale by animateFloatAsState(
                                    targetValue = if (tilePulse) 1.035f else 1f,
                                    animationSpec = tween(130),
                                    label = "invoiceProductPulse"
                                )
                                LaunchedEffect(tilePulse) {
                                    if (tilePulse) {
                                        delay(120)
                                        tilePulse = false
                                    }
                                }
                                Card(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(126.dp)
                                        .graphicsLayer {
                                            scaleX = tileScale
                                            scaleY = tileScale
                                        },
                                    shape = RoundedCornerShape(20.dp),
                                    elevation = CardDefaults.cardElevation(defaultElevation = if (qty > 0) 5.dp else 2.dp),
                                    colors = CardDefaults.cardColors(containerColor = if (qty > 0) Color(0xFFEAF7ED) else Color(0xFFF7F8FA)),
                                    border = if (qty > 0) BorderStroke(1.5.dp, Color(0xFF2E7D32)) else BorderStroke(1.dp, BorderGray)
                                ) {
                                    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text(product.category, fontWeight = FontWeight.Black, fontSize = 15.sp, maxLines = 1)
                                            Text("${formatNumber(product.price)} zł", color = BrandBlue, fontWeight = FontWeight.Black, fontSize = 16.sp)
                                        }
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                            FilledTonalIconButton(
                                                onClick = {
                                                    val newQty = (qty - 1).coerceAtLeast(0)
                                                    counts = counts.toMutableMap().apply { if (newQty == 0) remove(product.id) else put(product.id, newQty) }
                                                    tilePulse = true
                                                },
                                                enabled = qty > 0,
                                                modifier = Modifier.size(36.dp)
                                            ) { Icon(Icons.Default.Remove, "Minus", modifier = Modifier.size(18.dp)) }
                                            Text(qty.toString(), fontWeight = FontWeight.Black, fontSize = 18.sp)
                                            FilledIconButton(
                                                onClick = {
                                                    counts = counts.toMutableMap().apply { put(product.id, qty + 1) }
                                                    tilePulse = true
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) { Icon(Icons.Default.Add, "Plus", modifier = Modifier.size(18.dp)) }
                                        }
                                    }
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (selectedItems.isNotEmpty()) {
                Text(
                    selectedItems.joinToString("  •  ") { product -> "${counts[product.id]}×${formatNumber(product.price)} ${product.category}" },
                    fontSize = 12.sp,
                    color = Color.DarkGray,
                    maxLines = 2
                )
                Spacer(Modifier.height(6.dp))
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFFF3F8FF),
                tonalElevation = 2.dp,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Razem", color = Color.Gray, fontSize = 12.sp)
                        Text("${formatNumber(total)} zł", fontWeight = FontWeight.Black, fontSize = 26.sp)
                    }
                    Button(
                        onClick = {
                            val lines = products.mapNotNull { product ->
                                val qty = counts[product.id] ?: 0
                                if (qty > 0) InvoiceLine(product.category, product.price, qty) else null
                            }
                            if (lines.isNotEmpty()) {
                                saveRecords(records + InvoiceRecord((records.maxOfOrNull { it.id } ?: 0L) + 1L, System.currentTimeMillis(), lines))
                                counts = emptyMap()
                            }
                        },
                        enabled = selectedItems.isNotEmpty(),
                        modifier = Modifier.height(52.dp)
                    ) { Icon(Icons.Default.Save, null); Spacer(Modifier.width(7.dp)); Text("Zapisz", fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}


@Composable
private fun WalletPinSettingsDialog(currentPin: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (currentPin.isNullOrBlank()) "Ustaw PIN portfela" else "Zmień PIN portfela") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!currentPin.isNullOrBlank()) OutlinedTextField(oldPin, { oldPin = it.filter(Char::isDigit).take(8); error = null }, label = { Text("Obecny PIN") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(8); error = null }, label = { Text("Nowy PIN (4–8 cyfr)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                OutlinedTextField(confirmPin, { confirmPin = it.filter(Char::isDigit).take(8); error = null }, label = { Text("Powtórz nowy PIN") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    !currentPin.isNullOrBlank() && oldPin != currentPin -> error = "Obecny PIN jest nieprawidłowy."
                    newPin.length < 4 -> error = "PIN musi mieć co najmniej 4 cyfry."
                    newPin != confirmPin -> error = "Nowe PIN-y nie są takie same."
                    else -> onSave(newPin)
                }
            }) { Text("Zapisz PIN") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

@Composable
private fun CommissionRatesDialog(current: List<CommissionRate>, onDismiss: () -> Unit, onSave: (List<CommissionRate>) -> Unit) {
    var rates by remember(current) { mutableStateOf(current) }
    var companyName by remember { mutableStateOf("") }
    var rateText by remember { mutableStateOf("") }
    var editingIndex by remember { mutableIntStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prowizje za firmy") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rates.isEmpty()) Text("Nie dodano jeszcze żadnej firmy.", color = Color.Gray)
                rates.forEachIndexed { index, item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.companyName, fontWeight = FontWeight.Bold)
                            Text("${money(item.rate)} / szt.", fontSize = 12.sp, color = Color.Gray)
                        }
                        IconButton(onClick = { companyName = item.companyName; rateText = formatNumber(item.rate); editingIndex = index; error = null }) { Icon(Icons.Default.Edit, "Edytuj") }
                        IconButton(onClick = { rates = rates.filterIndexed { i, _ -> i != index }; if (editingIndex == index) { editingIndex = -1; companyName = ""; rateText = "" } }) { Icon(Icons.Default.Delete, "Usuń", tint = MaterialTheme.colorScheme.error) }
                    }
                    HorizontalDivider()
                }
                Text(if (editingIndex >= 0) "Edytuj firmę" else "Dodaj firmę", fontWeight = FontWeight.Bold)
                OutlinedTextField(companyName, { companyName = it; error = null }, label = { Text("Nazwa firmy") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(rateText, { rateText = it.filter { ch -> ch.isDigit() || ch == ',' || ch == '.' }; error = null }, label = { Text("Stawka za sztukę") }, suffix = { Text("zł") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                Button(onClick = {
                    val rate = rateText.replace(',', '.').toDoubleOrNull()
                    if (companyName.isBlank() || rate == null || rate < 0.0) error = "Podaj nazwę firmy i prawidłową stawkę."
                    else {
                        val entry = CommissionRate(companyName.trim(), rate)
                        rates = if (editingIndex >= 0) rates.mapIndexed { i, old -> if (i == editingIndex) entry else old } else rates + entry
                        editingIndex = -1; companyName = ""; rateText = ""; error = null
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (editingIndex >= 0) "Zapisz zmiany" else "Dodaj firmę") }
                if (editingIndex >= 0) TextButton(onClick = { editingIndex = -1; companyName = ""; rateText = ""; error = null }) { Text("Anuluj edycję") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(rates) }) { Text("Zapisz stawki") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

@Composable
private fun SettingsScreen(companies: List<Company>, onCompanies: () -> Unit,
    onWallet: () -> Unit, onPacking: () -> Unit, onMap: () -> Unit, onEarnings: () -> Unit, onCalculator: () -> Unit, onMessages: () -> Unit, onNotes: () -> Unit, onInvoice: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    var soundDialogOpen by remember { mutableStateOf(false) }
    var commissionDialogOpen by remember { mutableStateOf(false) }
    var commissionRates by remember { mutableStateOf(loadCommissionRates(context)) }
    var pinSettingsOpen by remember { mutableStateOf(false) }
    var systemSounds by remember { mutableStateOf(NotificationHelper.availableSystemSounds(context, 5)) }
    var selectedSound by remember { mutableStateOf(NotificationHelper.selectedSound(context)) }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val customSoundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val label = try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) { null } ?: "Własny dźwięk"
            val option = NotificationSoundOption(uri.toString(), "Własny: $label")
            NotificationHelper.selectSound(context, option)
            selectedSound = option
            status = "Ustawiono własny dźwięk powiadomienia."
        }
    }

    if (pinSettingsOpen) WalletPinSettingsDialog(
        currentPin = context.getSharedPreferences("sniadaniowcy_prefs", Context.MODE_PRIVATE).getString("wallet_more_pin", null),
        onDismiss = { pinSettingsOpen = false },
        onSave = { newPin -> context.getSharedPreferences("sniadaniowcy_prefs", Context.MODE_PRIVATE).edit().putString("wallet_more_pin", newPin).apply(); pinSettingsOpen = false; status = "PIN portfela został zmieniony." }
    )
    if (commissionDialogOpen) CommissionRatesDialog(
        current = commissionRates,
        onDismiss = { commissionDialogOpen = false },
        onSave = { rates -> commissionRates = rates; saveCommissionRates(context, rates); commissionDialogOpen = false; status = "Zapisano stawki prowizji." }
    )

    if (soundDialogOpen) {
        AlertDialog(
            onDismissRequest = { soundDialogOpen = false },
            title = { Text("Dźwięk powiadomienia") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    systemSounds.take(5).forEachIndexed { index, option ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                NotificationHelper.selectSound(context, option)
                                selectedSound = option
                                soundDialogOpen = false
                                status = "Ustawiono dźwięk: ${option.label}."
                            }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selectedSound.uri == option.uri, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Dźwięk ${index + 1}", fontWeight = FontWeight.Bold)
                                Text(option.label, fontSize = 12.sp, color = Color.DarkGray)
                            }
                        }
                    }
                    if (systemSounds.isEmpty()) Text("Telefon nie udostępnił listy dźwięków systemowych.", fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = { soundDialogOpen = false }) { Text("Zamknij") } }
        )
    }

    Scaffold(topBar = { SafeTopBar("Ustawienia") }, bottomBar = { BottomMenu(9, onCompanies, onPacking, onMap, onEarnings, onCalculator, onMessages, onNotes, onInvoice, {}, onWallet) }) { padding ->
        LazyColumn(Modifier.padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BrandHeader(); Text("GPS i powiadomienia", fontWeight = FontWeight.Black, fontSize = 20.sp) }
            item { SettingsButton(Icons.Default.Payments, "Ustaw prowizje za firmy") { commissionDialogOpen = true } }
            item { SettingsButton(Icons.Default.Lock, "Ustaw / zmień PIN sekcji Więcej w portfelu") { pinSettingsOpen = true } }
            item { SettingsButton(Icons.Default.LocationOn, "Zezwól na dokładną lokalizację") { locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) } }
            if (Build.VERSION.SDK_INT >= 33) item { SettingsButton(Icons.Default.Notifications, "Zezwól na powiadomienia") { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) } }
            item { SettingsButton(Icons.Default.MyLocation, "Włącz lokalizację „Zawsze”") {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = Uri.parse("package:${context.packageName}") })
            } }
            item { SettingsButton(Icons.Default.Refresh, "Odśwież strefy GPS") {
                GeofenceManager.refreshAll(context, companies) { ok -> status = if (ok) "Strefy GPS odświeżone." else "Brak wymaganych uprawnień lokalizacji." }
            } }
            item {
                Card(Modifier.fillMaxWidth().border(1.dp, BorderGray, RoundedCornerShape(12.dp)), colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.VolumeUp, null, tint = BrandBlue)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Dźwięk powiadomienia", fontWeight = FontWeight.Black)
                                Text(selectedSound.label, fontSize = 12.sp, color = Color.DarkGray)
                            }
                        }
                        Button(onClick = { systemSounds = NotificationHelper.availableSystemSounds(context, 5); soundDialogOpen = true }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.MusicNote, null); Spacer(Modifier.width(7.dp)); Text("Wybierz z 5 dźwięków")
                        }
                        OutlinedButton(onClick = { customSoundLauncher.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.LibraryMusic, null); Spacer(Modifier.width(7.dp)); Text("Dodaj własny dźwięk")
                        }
                        TextButton(onClick = { NotificationHelper.previewSound(context, selectedSound) }, modifier = Modifier.align(Alignment.End)) {
                            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Odtwórz test")
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = SoftGray)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Ważne", fontWeight = FontWeight.Bold)
                        Text("Dla pewnego działania ustaw dokładną lokalizację, dostęp „Zawsze” i brak ograniczeń baterii. Każda firma może mieć własny promień strefy ustawiany na mapie. Małe strefy pomagają przy firmach położonych obok siebie, ale dokładność geofencingu zależy też od GPS i systemu telefonu.", fontSize = 13.sp)
                    }
                }
            }
            if (status.isNotBlank()) item { Text(status, color = BrandBlue, fontWeight = FontWeight.Bold) }
            item { Spacer(Modifier.height(12.dp)); Text("ŚniAppka • wersja 6.5 • autor: Alan Grabowski", fontSize = 12.sp, color = Color.Gray, modifier = Modifier.navigationBarsPadding().padding(bottom = 8.dp)) }
        }
    }
}

@Composable
private fun SettingsButton(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Icon(icon, null); Spacer(Modifier.width(10.dp)); Text(text, modifier = Modifier.weight(1f)); Icon(Icons.Default.ChevronRight, null)
    }
}

@Composable
private fun EmptyBox(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp).background(SoftGray, RoundedCornerShape(12.dp)).padding(20.dp), contentAlignment = Alignment.Center) { Text(text, color = Color.DarkGray) }
}
