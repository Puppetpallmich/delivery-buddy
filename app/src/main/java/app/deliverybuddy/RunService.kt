package app.deliverybuddy

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Watches the phone's position during a run, and only then. It's started while the app is on
 * screen, so "Allow only while using the app" is enough, even with Google Maps in front.
 */
class RunService : Service(), LocationListener {
    private val trail = Approach.Trail()
    private var listening = false
    private val cleared = HashSet<Long>()

    override fun onBind(intent: Intent?) = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Repo.data.value.run == null) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, Notes.TRACKING_ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) { // restarted by Android in the background, where location isn't allowed
            Notes.problem(this, "Tap to turn distance reminders back on.")
            stopSelf(); return START_NOT_STICKY
        }
        running = true
        Notes.clearProblem(this)
        if (!listening && has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            val lm = getSystemService(LocationManager::class.java)
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (p in lm.allProviders) { lm.requestLocationUpdates(p, 4000L, 0f, this, Looper.getMainLooper()); listening = true }
            }
        }
        return START_STICKY
    }

    override fun onLocationChanged(l: Location) {
        if (l.hasAccuracy() && l.accuracy > 250) return
        val d = Repo.data.value
        if (d.run == null) { stopSelf(); return }
        fun dist(s: Stop) = if (s.lat != null && s.lon != null) meters(l.latitude, l.longitude, s.lat, s.lon) else Double.MAX_VALUE
        val r = Approach.step(
            d.stops, trail, if (l.hasSpeed()) l.speed.toDouble() else 0.0, l.elapsedRealtimeNanos / 1_000_000,
            doorMs = Repo.settings.value.minutesPerStop.coerceAtLeast(2) * 60_000L, open = d.run.part * MapsLinks.PER_LINK, distance = ::dist,
        )
        if (d.stops.any { !it.visited && it.id in r.visited }) Repo.update { x -> x.copy(stops = x.stops.map { if (it.id in r.visited) it.copy(visited = true) else it }) }
        for (id in r.fire) d.stops.firstOrNull { it.id == id }?.let { Reminders.fire(this, id, dist(it) / METERS_PER_MILE) }
        Approach.leftBehind(Repo.data.value.stops, trail.closest, ::dist).filter { cleared.add(it.id) }.let { Reminders.done(this, it) }
        val stopped = l.hasSpeed() && l.speed < 2
        Parts.check(this, if (stopped) Approach.stoppedAt(Repo.data.value.stops, ::dist) else emptySet())
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) Notes.problem(this, "Location is turned off, so distance reminders won't work.")
    }
    override fun onProviderEnabled(provider: String) = Notes.clearProblem(this)
    @Deprecated("Needed on Android 9 and older") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}

    override fun onDestroy() {
        running = false
        getSystemService(LocationManager::class.java).removeUpdates(this)
        super.onDestroy()
    }

    private fun note() = NotificationCompat.Builder(this, Notes.TRACKING).setSmallIcon(R.drawable.ic_pin)
        .setContentTitle("Delivery run in progress").setContentText("Watching for when to call customers. Tap to see your stops.")
        .setContentIntent(Notes.openApp(this)).setOngoing(true).build()

    companion object {
        var running = false
            private set
        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, RunService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, RunService::class.java))
    }
}
