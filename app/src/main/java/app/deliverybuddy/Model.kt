package app.deliverybuddy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

enum class Remind { LOCATION, TIME, OFF }

data class Place(val label: String, val lat: Double, val lon: Double)

data class Stop(
    val id: Long,
    val address: String = "",
    val phone: String = "",
    val name: String = "",
    /** Delivery time, epoch ms. */
    val dueAt: Long? = null,
    val remind: Remind = Remind.LOCATION,
    val miles: Double = 0.5,
    val minutesBefore: Int = 5,
    val lat: Double? = null,
    val lon: Double? = null,
    /** What the map lookup matched. */
    val found: String = "",
    /** Something the driver should look at before leaving. */
    val warning: String = "",
    /** Address text the driver confirmed despite a warning. */
    val acceptedFor: String = "",
    /** The scanner was unsure which phone/time belongs here, or couldn't read one. */
    val scanNote: String = "",
    val etaAt: Long? = null,
    val reminded: Boolean = false,
    val visited: Boolean = false,
    /** The order number on the store's screen. */
    val orderId: String = "",
    /** Read from a photo of some other kind of list, so the delivery screen's own count doesn't include it. */
    val elsewhere: Boolean = false,
) {
    val remindAt: Long? get() = if (remind == Remind.TIME) dueAt?.minus(minutesBefore * 60_000L) else null
    val title: String get() = name.ifBlank { address }
    /** Drops "nothing was read" notes once the driver has filled that in. */
    fun settleNotes(): Stop {
        var n = scanNote
        if (address.isNotBlank()) n = n.replace(Board.NO_ADDRESS, "")
        if (phone.isNotBlank()) n = n.replace(OrderParser.NO_PHONE, "")
        if (dueAt != null) n = n.replace(OrderParser.NO_TIME, "")
        return if (n == scanNote) this else copy(scanNote = n.trim())
    }
}

// What each kind of call reminder uses, and how it's described on screen.
val Stop.usesTime get() = remind == Remind.TIME
val Stop.usesMiles get() = remind != Remind.OFF
val Remind.chip get() = when (this) { Remind.LOCATION -> "When close"; Remind.TIME -> "Time or close"; Remind.OFF -> "Don't" }
fun Stop.reminderText() = when (remind) {
    Remind.LOCATION -> "Reminder at ${trim(miles)} miles away"
    Remind.TIME -> "Reminder at ${remindAt?.let(::clock) ?: "a time you still need to set"} or ${trim(miles)} miles away, whichever comes first"
    Remind.OFF -> "No reminder"
}
fun trim(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()

/** [prompted] is how far the "start next part" popups have got; see [Parts]. [part] is the last part opened in Maps. */
data class Run(val startedAt: Long, val source: String, val returnToStore: Boolean, val prompted: Int = 0, val part: Int = 1)

/** [expected] is how many deliveries the store's screen said there are. [driver] is whose list it is; it goes when the customers do. */
data class Data(val stops: List<Stop> = emptyList(), val run: Run? = null, val expected: Int? = null, val driver: String = "")

data class Settings(
    val store: String = "",
    val storeFound: String = "",
    val storeLat: Double? = null,
    val storeLon: Double? = null,
    val miles: Double = 0.5,
    val minutesBefore: Int = 5,
    val minutesPerStop: Int = 3,
    val returnToStore: Boolean = true,
    val orsKey: String = "",
    val setupDone: Boolean = false,
) {
    val storePlace: Place? get() = if (storeLat != null && storeLon != null) Place(storeFound.ifBlank { store }, storeLat, storeLon) else null
}

/** The one copy of the app's data, saved privately on the phone. Main thread only. */
object Repo {
    private const val MAX_AGE_MS = 12 * 3_600_000L
    private lateinit var ctx: Context
    private val _data = MutableStateFlow(Data())
    private val _settings = MutableStateFlow(Settings())
    val data: StateFlow<Data> = _data
    val settings: StateFlow<Settings> = _settings

    fun init(context: Context) {
        ctx = context.applicationContext
        _settings.value = readSettings()
        _data.value = try { readData() } catch (e: Exception) { Data() }
        dropOld()
    }

    private val prefs get() = ctx.getSharedPreferences("delivery", Context.MODE_PRIVATE)

    fun update(f: (Data) -> Data) {
        val next = f(_data.value)
        _data.value = next
        val e = prefs.edit()
        if (next.stops.isEmpty() && next.run == null && next.expected == null && next.driver.isEmpty()) e.remove("data").remove("touched")
        else e.putString("data", write(next)).putLong("touched", System.currentTimeMillis())
        e.apply()
    }

    fun updateStop(id: Long, f: (Stop) -> Stop) = update { d -> d.copy(stops = d.stops.map { if (it.id == id) f(it) else it }) }

    fun saveSettings(s: Settings) {
        _settings.value = s
        prefs.edit().putString("settings", JSONObject().apply {
            put("store", s.store); put("storeFound", s.storeFound)
            s.storeLat?.let { put("storeLat", it) }; s.storeLon?.let { put("storeLon", it) }
            put("miles", s.miles); put("minutesBefore", s.minutesBefore); put("minutesPerStop", s.minutesPerStop)
            put("returnToStore", s.returnToStore); put("orsKey", s.orsKey); put("setupDone", s.setupDone)
        }.toString()).apply()
    }

    /** Customer info doesn't outlive the shift. */
    fun dropOld(): Boolean {
        val touched = prefs.getLong("touched", 0)
        if (touched == 0L || System.currentTimeMillis() - touched < MAX_AGE_MS) return false
        update { Data() }
        return true
    }

    private fun readSettings(): Settings {
        val j = JSONObject(prefs.getString("settings", null) ?: return Settings())
        val d = Settings()
        return Settings(
            j.optString("store"), j.optString("storeFound"), j.dbl("storeLat"), j.dbl("storeLon"),
            j.optDouble("miles", d.miles), j.optInt("minutesBefore", d.minutesBefore), j.optInt("minutesPerStop", d.minutesPerStop),
            j.optBoolean("returnToStore", true), j.optString("orsKey"), j.optBoolean("setupDone"),
        )
    }

    private fun write(d: Data) = JSONObject().apply {
        put("stops", JSONArray(d.stops.map { s ->
            JSONObject().apply {
                put("id", s.id); put("address", s.address); put("phone", s.phone); put("name", s.name)
                s.dueAt?.let { put("dueAt", it) }; put("remind", s.remind.name); put("miles", s.miles); put("min", s.minutesBefore)
                s.lat?.let { put("lat", it) }; s.lon?.let { put("lon", it) }; put("found", s.found); put("warning", s.warning)
                put("accepted", s.acceptedFor); put("note", s.scanNote); s.etaAt?.let { put("eta", it) }
                put("reminded", s.reminded); put("visited", s.visited); put("order", s.orderId); put("elsewhere", s.elsewhere)
            }
        }))
        d.expected?.let { put("expected", it) }
        if (d.driver.isNotEmpty()) put("driver", d.driver)
        d.run?.let { put("run", JSONObject().put("at", it.startedAt).put("source", it.source).put("back", it.returnToStore).put("prompted", it.prompted).put("part", it.part)) }
    }.toString()

    private fun readData(): Data {
        val j = JSONObject(prefs.getString("data", null) ?: return Data())
        val a = j.getJSONArray("stops")
        return Data(
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Stop(
                    o.getLong("id"), o.optString("address"), o.optString("phone"), o.optString("name"), o.lng("dueAt"),
                    Remind.valueOf(o.optString("remind", "LOCATION")), o.optDouble("miles", 0.5), o.optInt("min", 5),
                    o.dbl("lat"), o.dbl("lon"), o.optString("found"), o.optString("warning"), o.optString("accepted"),
                    o.optString("note"), o.lng("eta"), o.optBoolean("reminded"), o.optBoolean("visited"), o.optString("order"), o.optBoolean("elsewhere"),
                )
            },
            j.optJSONObject("run")?.let { Run(it.getLong("at"), it.optString("source"), it.optBoolean("back", true), it.optInt("prompted"), it.optInt("part", 1)) },
            if (j.has("expected")) j.getInt("expected") else null, j.optString("driver"),
        )
    }

    private fun JSONObject.dbl(k: String) = if (has(k)) getDouble(k) else null
    private fun JSONObject.lng(k: String) = if (has(k)) getLong(k) else null
}

/** A clock time as read off a screen. [pm] is null when the screen didn't say. */
data class ClockTime(val hour: Int, val minute: Int, val pm: Boolean?) {
    /** The date and time this most likely means: the next one coming up, or one that only just passed. */
    fun resolve(now: Long): Long {
        val hours = when {
            hour > 12 || hour == 0 -> listOf(hour)
            pm == null -> listOf(hour % 12, hour % 12 + 12)
            else -> listOf(hour % 12 + if (pm) 12 else 0)
        }
        val graceMs = 2 * 3_600_000L
        return (0..1).flatMap { day -> hours.map { at(now, day, it) } }.filter { it >= now - graceMs }.min()
    }

    private fun at(now: Long, day: Int, h: Int) = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, day)
        set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
