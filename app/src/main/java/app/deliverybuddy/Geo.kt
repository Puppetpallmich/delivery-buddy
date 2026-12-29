package app.deliverybuddy

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Whether the phone has a connection that really reaches the internet. */
fun Context.online(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

/** [warning] is blank when the match looks right. */
class Match(val place: Place, val warning: String)

/** Looks up addresses with the phone's built-in Google lookup, which needs no key. */
class Geo(context: Context) {
    private val geocoder = Geocoder(context.applicationContext, Locale.US)

    /** Null if nothing matched. Throws [IOException] if the lookup itself failed. */
    suspend fun find(address: String, near: Place?): Match? {
        val query = address.replace(UNIT, " ").replace(Regex("""\s+"""), " ").trim(' ', ',')
        var list = if (near != null) lookup(query, near) else emptyList()
        if (list.isEmpty()) list = lookup(query, null)
        val a = (if (near == null) list.firstOrNull() else list.minByOrNull { meters(near.lat, near.lon, it.latitude, it.longitude) }) ?: return null
        val line = a.getAddressLine(0) ?: query
        val number = Regex("""^\d+""").find(query)?.value
        val miles = near?.let { meters(it.lat, it.lon, a.latitude, a.longitude) / METERS_PER_MILE } ?: 0.0
        val warning = when {
            number != null && Regex("""\d+""").find(a.subThoroughfare ?: "")?.value != number && !line.startsWith(number) -> "Couldn't find that exact house number. Closest match: $line"
            miles > FAR_MILES -> "This is %.0f miles from the store: %s".format(Locale.US, miles, line)
            else -> ""
        }
        return Match(Place(line, a.latitude, a.longitude), warning)
    }

    /** One quick retry, since the lookup can fail once right after the signal comes back. */
    private suspend fun lookup(q: String, near: Place?): List<Address> =
        try { lookupOnce(q, near) } catch (e: IOException) { delay(1_000); lookupOnce(q, near) }

    private suspend fun lookupOnce(q: String, near: Place?): List<Address> = withTimeoutOrNull(12_000) {
        if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { c ->
            val l = object : Geocoder.GeocodeListener {
                override fun onGeocode(r: MutableList<Address>) { if (c.isActive) c.resume(r) }
                override fun onError(m: String?) { if (c.isActive) c.resumeWithException(IOException(m ?: "lookup failed")) }
            }
            if (near == null) geocoder.getFromLocationName(q, 3, l)
            else geocoder.getFromLocationName(q, 5, near.lat - BOX, near.lon - BOX * 1.4, near.lat + BOX, near.lon + BOX * 1.4, l)
        } else withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            (if (near == null) geocoder.getFromLocationName(q, 3)
            else geocoder.getFromLocationName(q, 5, near.lat - BOX, near.lon - BOX * 1.4, near.lat + BOX, near.lon + BOX * 1.4)) ?: emptyList()
        }
    } ?: throw IOException("lookup timed out")

    companion object {
        private const val BOX = 0.3 // degrees, about 20 miles
        private const val FAR_MILES = 15.0
        private val UNIT = Regex("""[,\s]+(?:(?:Apt|Apartment|Unit|Ste|Suite|Rm|Room|Floor|Fl)\b\.?|#)\s*#?\s*[A-Za-z0-9-]+""", RegexOption.IGNORE_CASE)
    }
}
