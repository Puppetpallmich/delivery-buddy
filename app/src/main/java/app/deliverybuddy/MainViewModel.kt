package app.deliverybuddy

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val geo = Geo(app)
    private val scanner = TextScanner(app)
    /** What the app is busy doing, or null. */
    val busy = MutableStateFlow<String?>(null)
    val message = MutableStateFlow<String?>(null)
    /** A photo of another driver's list, waiting for a yes or no. */
    val otherDriver = MutableStateFlow<Scan?>(null)
    /** Set once a route is ready and the screen should open Maps. */
    val launchRun = MutableStateFlow(false)
    /** The part of the route the driver asked for, until any unfinished earlier stops are settled. */
    val wantPart = MutableStateFlow<Int?>(null)
    val data: StateFlow<Data> = Repo.data
    val settings: StateFlow<Settings> = Repo.settings

    private fun newId() = maxOf(System.currentTimeMillis(), (data.value.stops.maxOfOrNull { it.id } ?: 0) + 1)
    private fun blank(id: Long) = settings.value.let { Stop(id = id, miles = it.miles, minutesBefore = it.minutesBefore) }

    fun addStop() = Repo.update { it.copy(stops = it.stops + blank(newId())) }
    /** Taking one off on purpose lowers the count to expect, unless it was one too many. */
    fun remove(id: Long) = Repo.update { d ->
        val s = d.stops.firstOrNull { it.id == id }; val e = d.expected
        val left = d.stops.filterNot { it.id == id }
        if (left.none { it.listed } && d.run == null) Data(left) else d.copy(stops = left, expected = if (e != null && s != null && s.listed && !s.elsewhere && d.stops.count { it.listed && !it.elsewhere } <= e) (e - 1).takeIf { it > 0 } else e)
    }
    fun edit(id: Long, f: (Stop) -> Stop) = Repo.updateStop(id) { old ->
        f(old).let { if (it.address != old.address) it.copy(lat = null, lon = null, found = "", warning = "") else it }.settleNotes()
    }
    fun clear() = Repo.update { Data() }

    fun newPhotoUri(): Uri {
        val app = getApplication<Application>()
        val dir = photoDir().apply { mkdirs() }
        return FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", File(dir, "scan_${System.currentTimeMillis()}.jpg"))
    }
    private fun photoDir() = File(getApplication<Application>().cacheDir, "scans")

    fun scan(uri: Uri) = work("Reading the photo…") {
        try {
            val scan = scanner.read(uri)
            if (scan.orders.isEmpty()) { message.value = "No addresses found in that photo. Try again closer up, straight on, and without glare."; return@work }
            if (data.value.stops.any { it.listed } && Readings.differentDriver(data.value.driver, scan.driver)) { otherDriver.value = scan; return@work }
            add(scan)
        } finally { photoDir().listFiles()?.forEach { it.delete() } }
    }

    fun addOtherDriver(yes: Boolean) { val scan = otherDriver.value; otherDriver.value = null; if (yes && scan != null) add(scan) }

    private fun add(scan: Scan) {
        val now = System.currentTimeMillis()
        var id = maxOf(newId(), now)
        Repo.update { d ->
            Merge.add(d, scan) { o -> val due = o.time?.resolve(now); blank(id++).copy(dueAt = due, remind = if (due != null) Remind.TIME else Remind.LOCATION) }
        }
        val count = data.value.countWarning()
        message.value = listOf(
            count,
            // The count already covers rows that were missed.
            if (scan.skipped > 0 && count.isEmpty() && data.value.expected == null) (if (scan.skipped == 1) "One row" else "${scan.skipped} rows") + " in the list couldn't be read. Take another picture, closer up." else "",
            tooMany(data.value.stops.count { it.listed }),
        ).filter { it.isNotEmpty() }.joinToString("\n\n").ifEmpty { null }
    }

    fun saveStore(address: String, onDone: () -> Unit = {}) = work("Finding the store…") {
        val m = geo.find(address.trim(), null)
        if (m == null) message.value = "Couldn't find that store address. Include the city and state."
        else {
            Repo.saveSettings(settings.value.copy(store = address.trim(), storeFound = m.place.label, storeLat = m.place.lat, storeLon = m.place.lon))
            onDone()
        }
    }

    fun startRun() {
        val stops = data.value.stops.filter { it.address.isNotBlank() }
        val store = settings.value.storePlace
        val problem = when {
            store == null -> "Set the store address in Settings first."
            stops.isEmpty() -> "Add at least one delivery."
            stops.size > MAX_STOPS -> tooMany(stops.size)
            data.value.stops.any { it.listed && it.address.isBlank() } -> "One delivery has no address. Type it in, or remove it."
            stops.any { it.remind == Remind.TIME && it.dueAt == null } -> "Set a delivery time for ${stops.first { it.remind == Remind.TIME && it.dueAt == null }.title}, or remind by distance instead."
            stops.any { it.usesMiles && it.miles <= 0 } -> "Set a reminder distance above 0 for ${stops.first { it.usesMiles && it.miles <= 0 }.title}."
            else -> null
        }
        if (problem != null) { message.value = problem; return }
        work("Finding addresses…") {
            val checked = stops.mapIndexed { i, s ->
                busy.value = "Finding address ${i + 1} of ${stops.size}…"
                if (s.lat != null && (s.warning.isBlank() || s.acceptedFor == s.address)) return@mapIndexed s
                val m = geo.find(s.address, store) ?: return@mapIndexed s.copy(warning = "Couldn't find this address. Check the spelling.")
                s.copy(lat = m.place.lat, lon = m.place.lon, found = m.place.label, warning = m.warning)
            }
            Repo.update { it.copy(stops = checked) }
            val bad = checked.count { it.lat == null || (it.warning.isNotBlank() && it.acceptedFor != it.address) }
            if (bad > 0) { message.value = if (bad == 1) "One address needs a look. It's marked in red." else "$bad addresses need a look. They're marked in red."; return@work }

            busy.value = "Picking the best order…"
            val s = settings.value
            val places = listOf(store!!) + checked.map { Place(it.found, it.lat!!, it.lon!!) } + store
            val times = DriveTimeSource.get(places, s.orsKey)
            if (!s.returnToStore) times.seconds.forEach { it[it.size - 1] = 0.0 }
            val now = System.currentTimeMillis()
            val perStop = s.minutesPerStop * 60.0
            val order = withContext(Dispatchers.Default) { DeliveryOrder.best(times.seconds, checked.map { st -> st.dueAt?.let { (it - now) / 1000.0 } }, perStop) }
            val etas = DeliveryOrder.arrivals(times.seconds, perStop, order)
            Repo.update {
                Data(order.mapIndexed { i, node -> checked[node - 1].copy(etaAt = now + (etas[i] * 1000).toLong(), reminded = false, visited = false) }, Run(now, times.source, s.returnToStore))
            }
            launchRun.value = true
        }
    }


    fun endRun() {
        Reminders.cancelAll(getApplication())
        RunService.stop(getApplication())
        Repo.update { Data() }
    }

    /** Back to editing, keeping the stops. */
    fun changeStops() {
        Reminders.cancelAll(getApplication())
        RunService.stop(getApplication())
        Repo.update { d -> Data(d.stops.filterNot { it.visited }) }
    }

    private fun work(label: String, block: suspend () -> Unit) {
        if (busy.value != null) return
        busy.value = label
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: IOException) { message.value = if (getApplication<Application>().online()) "The address lookup isn't answering right now. The internet connection looks fine, so wait a minute and try again."
                else "There's no internet connection right now, so the address can't be looked up. Try again once the phone is back online." }
            catch (e: Exception) { message.value = "Something went wrong: ${e.message ?: e.javaClass.simpleName}" }
            finally { busy.value = null }
        }
    }
}
