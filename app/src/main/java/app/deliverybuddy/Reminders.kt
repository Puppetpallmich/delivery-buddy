package app.deliverybuddy

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings.canDrawOverlays
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notes.createChannels(this)
    }
}

fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
fun clock(ms: Long): String = SimpleDateFormat("h:mm a", Locale.US).format(Date(ms))

/** Dials straight away if allowed; otherwise opens the dialer with the number filled in. */
fun callIntent(ctx: Context, phone: String): Intent {
    val action = if (ctx.has(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
    return Intent(action, Uri.parse("tel:" + phone.filter { it.isDigit() || it == '+' })).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

fun placeCall(ctx: Context, phone: String) {
    try { ctx.startActivity(callIntent(ctx, phone)) } catch (e: Exception) { Toast.makeText(ctx, "Couldn't open the phone app", Toast.LENGTH_LONG).show() }
}

object Notes {
    const val TRACKING = "tracking"
    private const val LOUD = "calls"
    private const val QUIET = "calls_quiet"
    const val TRACKING_ID = 1
    private const val PROBLEM_ID = 2
    private const val PART_ID = 3

    fun createChannels(ctx: Context) {
        val m = ctx.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(LOUD, "Call reminders", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        m.createNotificationChannel(NotificationChannel(QUIET, "Call reminders already on screen", NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(TRACKING, "Delivery run in progress", NotificationManager.IMPORTANCE_LOW))
    }

    fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    fun call(ctx: Context, s: Stop, reason: String, loud: Boolean) {
        val b = NotificationCompat.Builder(ctx, if (loud) LOUD else QUIET)
            .setSmallIcon(R.drawable.ic_pin).setContentTitle("Call ${s.title}").setContentText("$reason · ${s.phone.ifBlank { "no number saved" }}")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$reason\n${s.phone.ifBlank { "No number saved" }}\n${s.address}"))
            .setPriority(if (loud) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setContentIntent(openApp(ctx)).setAutoCancel(true)
        if (s.phone.isNotBlank()) b.addAction(0, "Call", PendingIntent.getActivity(ctx, idFor(s), callIntent(ctx, s.phone), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        post(ctx, idFor(s), b)
    }

    fun problem(ctx: Context, text: String) = post(
        ctx, PROBLEM_ID, NotificationCompat.Builder(ctx, LOUD).setSmallIcon(R.drawable.ic_pin).setContentTitle("Call reminders need attention")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(openApp(ctx)).setAutoCancel(true),
    )

    fun nextPart(ctx: Context, n: NextPart, loud: Boolean) {
        val text = listOf(n.text, n.warning, n.mapsTip).filter { it.isNotBlank() }.joinToString("\n")
        val go = PendingIntent.getActivity(ctx, PART_ID, MainActivity.partIntent(ctx, n.next.number), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        post(ctx, PART_ID, NotificationCompat.Builder(ctx, if (loud) LOUD else QUIET).setSmallIcon(R.drawable.ic_pin).setContentTitle(n.title)
            .setContentText(n.text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(go).setAutoCancel(true).addAction(0, "Start next part", go))
    }
    fun cancelNextPart(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(PART_ID)

    fun clearProblem(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(PROBLEM_ID)
    fun cancel(ctx: Context, s: Stop) = NotificationManagerCompat.from(ctx).cancel(idFor(s))
    private fun idFor(s: Stop) = 100 + (s.id % 1_000_000).toInt()

    @android.annotation.SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, b: NotificationCompat.Builder) {
        if (Build.VERSION.SDK_INT < 33 || ctx.has(Manifest.permission.POST_NOTIFICATIONS)) NotificationManagerCompat.from(ctx).notify(id, b.build())
    }
}

object Reminders {
    const val TEST_ID = -1L
    private const val EXPIRE_CODE = 7

    /** Sets the clock-based reminders for the current run. Anything already due goes off right away. */
    fun schedule(ctx: Context) {
        val now = System.currentTimeMillis()
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        for (s in Repo.data.value.stops) {
            val at = s.remindAt ?: continue
            if (s.reminded) continue
            if (at <= now) { fire(ctx, s.id); continue }
            val exactOk = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
            if (exactOk) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(ctx, s.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(ctx, s.id))
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + 12 * 3_600_000L + 60_000, expire(ctx))
    }

    fun cancelAll(ctx: Context) {
        val alarms = ctx.getSystemService(AlarmManager::class.java)
        Repo.data.value.stops.forEach { alarms.cancel(pending(ctx, it.id)); Notes.cancel(ctx, it) }
        Notes.cancelNextPart(ctx)
        Popup.closeAll()
    }

    fun fire(ctx: Context, id: Long, miles: Double? = null) {
        val s = Repo.data.value.stops.firstOrNull { it.id == id } ?: return
        if (s.reminded || Repo.data.value.run == null) return
        if (miles == null && s.visited) return // the clock ran out on a delivery that's already done
        Repo.updateStop(id) { it.copy(reminded = true) }
        show(ctx, s, if (miles != null) "%.1f miles away".format(Locale.US, miles) else "Delivery at ${clock(s.dueAt ?: 0)}")
    }

    /** These stops are finished with, so their call cards and notifications go away. */
    fun done(ctx: Context, stops: List<Stop>) = stops.forEach { Popup.closeFor(it.id); Notes.cancel(ctx, it) }

    fun test(ctx: Context) = show(ctx, Stop(TEST_ID, "123 Example Ave, Apt 4", "212-555-0100", "Test Customer"), "This is a test")

    private fun show(ctx: Context, s: Stop, reason: String) {
        val onScreen = Popup.show(ctx.applicationContext, s, reason)
        if (s.id != TEST_ID || !onScreen) Notes.call(ctx, s, reason, loud = !onScreen)
    }

    private fun pending(ctx: Context, id: Long) = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, AlarmReceiver::class.java).setData(Uri.parse("stop:$id")).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    private fun expire(ctx: Context) = PendingIntent.getBroadcast(ctx, EXPIRE_CODE, Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", 0)
        if (id != 0L) Reminders.fire(ctx, id)
        else if (Repo.dropOld()) { Popup.closeAll(); Notes.cancelNextPart(ctx); RunService.stop(ctx) }
    }
}

/** The call card drawn on top of whatever app is open. Touches outside it still go to that app. */
object Popup {
    private var root: LinearLayout? = null
    private var partCard: View? = null
    private val callCards = HashMap<Long, View>()

    /** The newest customer goes on top, where it can't be cut off if several cards are open. The stack scrolls. */
    fun show(ctx: Context, s: Stop, reason: String): Boolean {
        closeFor(s.id)
        return put(ctx) { box -> card(ctx, s, reason).let { box.addView(it, 0); callCards[s.id] = it } }
    }

    fun closeFor(id: Long) { callCards.remove(id)?.let { close(it) } }

    /** Goes below any customer cards, so it never pushes one off the screen. */
    fun showNextPart(ctx: Context, n: NextPart): Boolean {
        closeNextPart()
        return put(ctx) { box -> nextPartCard(ctx, n).let { box.addView(it); partCard = it } }
    }

    fun closeNextPart() { partCard?.let { partCard = null; close(it) } }

    private fun put(ctx: Context, add: (LinearLayout) -> Unit): Boolean {
        if (!canDrawOverlays(ctx)) return false
        return try {
            val box = root ?: LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }.also {
                ctx.getSystemService(WindowManager::class.java).addView(ScrollView(ctx).apply { addView(it) }, WindowManager.LayoutParams(
                    MATCH_PARENT, WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
                ).apply { gravity = Gravity.BOTTOM; y = dp(ctx, 120) }) // clear of the Maps bottom bar
                root = it
            }
            add(box)
            alert(ctx)
            true
        } catch (e: RuntimeException) { false }
    }

    fun closeAll() { root?.let { r -> r.removeAllViews(); detach() } }

    private fun close(card: View) { root?.removeView(card); if (root?.childCount == 0) detach() }
    private fun detach() {
        root?.let { try { it.context.getSystemService(WindowManager::class.java).removeView(it.parent as View) } catch (_: RuntimeException) {} }
        root = null; partCard = null; callCards.clear()
    }

    private fun card(ctx: Context, s: Stop, reason: String) = panel(ctx) { text, button ->
        text(reason, 16f, 0xFF1B5E20.toInt(), true)
        text(s.title, 22f, Color.BLACK, true)
        if (s.name.isNotBlank()) text(s.address, 16f, 0xFF444444.toInt(), false)
        text(s.phone.ifBlank { "No phone number saved" }, 20f, Color.BLACK, false)
        button("Dismiss", 0xFF616161.toInt()) { Notes.cancel(ctx, s) }
        if (s.phone.isNotBlank()) button("Call", 0xFF2E7D32.toInt()) {
            if (s.id == Reminders.TEST_ID) Toast.makeText(ctx, "It works. A real one would call now.", Toast.LENGTH_LONG).show() else placeCall(ctx, s.phone)
            Notes.cancel(ctx, s)
        }
    }

    private fun nextPartCard(ctx: Context, n: NextPart) = panel(ctx) { text, button ->
        text(n.title, 22f, Color.BLACK, true)
        text(n.text, 16f, 0xFF444444.toInt(), false)
        if (n.notDone.isNotEmpty()) text(n.warning, 16f, 0xFFB3261E.toInt(), true)
        text(n.mapsTip, 16f, Color.BLACK, true)
        button("Later", 0xFF616161.toInt()) {} // the notification stays
        button("Start next part", 0xFF1A56C4.toInt()) {
            // Anything not marked done is settled in the app first.
            val number = n.next.number
            if (Parts.notDoneBefore(Repo.data.value, number).isEmpty()) Parts.start(ctx, number)
            else try { ctx.startActivity(MainActivity.partIntent(ctx, number)) } catch (e: Exception) { Toast.makeText(ctx, "Open Delivery Buddy to start the next part", Toast.LENGTH_LONG).show() }
        }
    }

    private fun panel(ctx: Context, fill: (text: (String, Float, Int, Boolean) -> Unit, button: (String, Int, () -> Unit) -> Unit) -> Unit): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(ctx, 20).toFloat(); setStroke(dp(ctx, 2), 0xFF1B5E20.toInt()) }
            elevation = dp(ctx, 8).toFloat()
            setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 18), dp(ctx, 14))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6)) }
        }
        fun text(t: String, size: Float, color: Int, bold: Boolean) = card.addView(TextView(ctx).apply {
            text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        })
        val row = LinearLayout(ctx).apply { isBaselineAligned = false; setPadding(0, dp(ctx, 10), 0, 0) }
        fun button(label: String, color: Int, onTap: () -> Unit) = row.addView(Button(ctx).apply {
            text = label; textSize = if (label.length > 8) 17f else 20f; isAllCaps = false; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(color); cornerRadius = dp(ctx, 14).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(ctx, 60), if (label.length > 8) 1.6f else 1f).apply { setMargins(dp(ctx, 4), 0, dp(ctx, 4), 0) }
            setOnClickListener { onTap(); if (card === partCard) partCard = null; callCards.values.remove(card); close(card) }
        })
        fill(::text, ::button)
        card.addView(row)
        return card
    }

    private fun alert(ctx: Context) {
        try {
            RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
            @Suppress("DEPRECATION")
            (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400), -1))
        } catch (_: RuntimeException) {}
    }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
}
