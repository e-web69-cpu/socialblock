package com.example.socialblock

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import java.util.Calendar

/**
 * v1.16 (csak béta): Segítő – prémium, AI-kísérő.
 * A tartalom a weben fut (socialock.hu/segito); az app csak belépőt ad (saját WebView-ban, hogy a tiltott
 * böngésző se akadályozza), és esti kérdés-értesítéseket küld. Az app maga semmilyen beszélgetést nem tárol.
 */
object Segito {
    const val URL = "https://socialock.hu/segito/"
    private const val PREFS = "segito"
    private const val KEY_REMIND = "remind"
    private const val CHANNEL = "segito"
    private const val REQ = 7410
    /** Esti kérdések: 17:00-tól 20:30-ig félóránként. */
    private val SLOTS = (0..7).map { 17 * 60 + it * 30 }

    val enabled: Boolean get() = BuildConfig.PC_SYNC

    fun open(ctx: Context, param: String? = null) {
        val url = if (param.isNullOrEmpty()) URL else "$URL?$param"
        ctx.startActivity(Intent(ctx, SegitoActivity::class.java).putExtra("url", url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun remindersOn(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_REMIND, false)

    fun setReminders(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_REMIND, on).apply()
        if (on) scheduleNext(ctx) else cancel(ctx)
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, REQ, Intent(ctx, SegitoReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun cancel(ctx: Context) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(ctx))
    }

    /** A következő esti időpont (pontos riasztási engedély nélkül; néhány perc csúszás lehet). */
    fun scheduleNext(ctx: Context) {
        if (!enabled || !remindersOn(ctx)) return
        val now = Calendar.getInstance()
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val next = Calendar.getInstance().apply { set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val slot = SLOTS.firstOrNull { it > nowMin }
        if (slot != null) { next.set(Calendar.HOUR_OF_DAY, slot / 60); next.set(Calendar.MINUTE, slot % 60) }
        else { next.add(Calendar.DAY_OF_YEAR, 1); next.set(Calendar.HOUR_OF_DAY, SLOTS[0] / 60); next.set(Calendar.MINUTE, SLOTS[0] % 60) }
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pending(ctx))
    }

    fun notifyQuestion(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.segito_channel), NotificationManager.IMPORTANCE_HIGH))
        }
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(ctx, REQ + 1,
            Intent(ctx, SegitoActivity::class.java).putExtra("url", "$URL?q=szam").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.segito_notif_title))
            .setContentText(ctx.getString(R.string.segito_notif_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        nm.notify(REQ, n)
    }

    /** A létramenüből: megnyitás + esti kérdések kapcsolója. */
    fun showDialog(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.segito_dialog_body) })
        val cb = CheckBox(activity).apply { setText(R.string.segito_remind_label); isChecked = remindersOn(activity) }
        box.addView(cb)
        AlertDialog.Builder(activity)
            .setTitle(R.string.segito_menu_title)
            .setView(box)
            .setPositiveButton(R.string.segito_open) { _, _ -> applyRemind(activity, cb.isChecked); open(activity) }
            .setNegativeButton(R.string.segito_save) { _, _ -> applyRemind(activity, cb.isChecked) }
            .show()
    }

    private fun applyRemind(activity: Activity, on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ)
        }
        setReminders(activity, on)
    }
}

class SegitoReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Segito.enabled || !Segito.remindersOn(context)) return
        Segito.notifyQuestion(context)
        Segito.scheduleNext(context)
    }
}

/** Saját WebView: a Segítő akkor is megnyílik, ha a telefon böngészője tiltólistán van. */
class SegitoActivity : AppCompatActivity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        EdgeToEdge.apply(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (u.scheme == "https" && u.host == "socialock.hu" && (u.path ?: "").startsWith("/segito")) return false
                if (u.scheme == "tel") { try { startActivity(Intent(Intent.ACTION_DIAL, u)) } catch (_: Exception) {}; return true }
                if (u.host?.endsWith("google.com") == true) { finish(); return true } // gyorszárás
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })
        web.loadUrl(intent.getStringExtra("url") ?: Segito.URL)
        Segito.scheduleNext(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("url")?.let { web.loadUrl(it) }
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
