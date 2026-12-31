package com.example.socialblock

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import java.util.Calendar
import java.util.Locale
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.example.socialblock.databinding.ActivityBlockOverlayBinding

class BlockOverlayActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_BLOCKED_PACKAGE = "blocked_package"
        const val EXTRA_RULE_ID = "rule_id"
    }

    private lateinit var binding: ActivityBlockOverlayBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBlockOverlayBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdge.apply(this)
        // Letiltjuk a vissza gombot (Android 16 prediktív visszalépésnél is), hogy ne lehessen „átlapozni” a blokkolón.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { /* szándékosan semmi */ }
        })

        showBlockedApp(intent)

        binding.buttonMenu.setOnClickListener { v -> InfoMenu.show(this, v) }

        binding.buttonRequestUnlock.setOnClickListener {
            startActivity(Intent(this, UnlockFlowActivity::class.java))
        }

        // v1.16 (csak béta): „Sóvárgok most” – a Segítő a saját WebView-ban nyílik
        binding.buttonSegito.visibility = if (Segito.enabled) android.view.View.VISIBLE else android.view.View.GONE
        binding.buttonSegito.setOnClickListener { Segito.open(this, "m=sovargok") }

        binding.buttonGoHome.setOnClickListener {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(homeIntent)
            finish()
        }
    }

    // A képernyő singleTask: ha már nyitva van, egy újabb tiltott app indításakor ide jön az új kérés,
    // ezért az ikont és a nevet is frissíteni kell (különben a korábbi app látszana).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showBlockedApp(intent)
    }

    private fun showBlockedApp(intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_BLOCKED_PACKAGE) ?: ""
        val pm = packageManager
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        try {
            // A gyári app ikon háttér és keret nélkül; ha az előtér szinte csak fehér (pl. Facebook), a teljes gyári ikon.
            binding.imageBlockedApp.setImageDrawable(iconWithoutBackground(pm.getApplicationIcon(pkg)))
            binding.imageBlockedApp.visibility = View.VISIBLE
        } catch (e: Exception) {
            binding.imageBlockedApp.visibility = View.GONE
        }
        val rule = intent.getStringExtra(EXTRA_RULE_ID)?.let { id -> Rules.all(this).firstOrNull { it.id == id } }
        binding.textBlockedApp.text = if (rule != null)
            "${article(label)} $label most tiltva van.\nSzabály: ${rule.name} · ${rule.describe()}"
        else getString(R.string.blocked_message, article(label), label, currentWindowText())
    }

    override fun onResume() {
        super.onResume()

        // Ha közben sikeresen feloldottak, a blokkoló képernyő eltűnik,
        // és visszakerülünk az alatta lévő apphoz.
        if (ScheduleManager.isTemporarilyUnlocked(this)) {
            finish()
            return
        }

        val remaining = (ScheduleManager.MAX_UNLOCKS_PER_WEEK - ScheduleManager.unlocksUsedThisWeek(this)).coerceAtLeast(0)
        // A „3 feloldási” rész nagyobb, félkövér és fehér.
        val full = getString(R.string.unlocks_remaining, remaining)
        val key = "$remaining feloldási"
        val span = SpannableString(full)
        val start = full.indexOf(key)
        if (start >= 0) {
            val end = start + key.length
            span.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(RelativeSizeSpan(1.15f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(ForegroundColorSpan(Color.parseColor("#111827")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        binding.textUnlocksRemaining.text = span
        // Segítő nélkül nincs feloldás; folyamatban lévő kérésnél a gomb a kérés képernyőjére visz.
        val inProgress = ScheduleManager.flowState(this) != ScheduleManager.STATE_NONE
        val hasHelper = ScheduleManager.hasHelper(this)
        binding.buttonRequestUnlock.text = when {
            !hasHelper -> getString(R.string.unlock_need_helper)
            inProgress -> getString(R.string.unlock_in_progress)
            else -> getString(R.string.request_unlock)
        }
        binding.buttonRequestUnlock.isEnabled = hasHelper && (inProgress || ScheduleManager.canRequestUnlock(this))
        // Segítő nélkül nincs feloldás, ezért a heti keretet sem mutatjuk.
        binding.textUnlocksRemaining.visibility = if (hasHelper) android.view.View.VISIBLE else android.view.View.GONE
        if (!ScheduleManager.UNLOCK_ENABLED) {
            binding.buttonRequestUnlock.visibility = android.view.View.GONE
            binding.textUnlocksRemaining.visibility = android.view.View.GONE
        }
    }


    /**
     * Adaptív ikonnál csak az előtér-réteget használjuk (a háttér, pl. fehér lap, elmarad),
     * és levágjuk körülötte az átlátszó szélt, hogy az ikon kitöltse a helyét.
     */
    private fun iconWithoutBackground(icon: android.graphics.drawable.Drawable): android.graphics.drawable.Drawable {
        if (android.os.Build.VERSION.SDK_INT < 26 || icon !is android.graphics.drawable.AdaptiveIconDrawable) return icon
        val fg = icon.foreground ?: return icon
        // Csak a fehér/világos hátterű ikonoknál (pl. Messenger, Gmail) hagyjuk el a hátteret;
        // a színes hátterűek (Facebook, Instagram, TikTok) ugyanúgy jelennek meg, mint a listában.
        if (!hasLightBackground(icon)) return icon
        return try {
            val size = 432
            val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            fg.setBounds(0, 0, size, size)
            fg.draw(canvas)
            var minX = size; var minY = size; var maxX = -1; var maxY = -1
            val px = IntArray(size * size)
            bmp.getPixels(px, 0, size, 0, 0, size, size)
            var lumSum = 0.0; var opaque = 0
            for (y in 0 until size) for (x in 0 until size) {
                val c = px[y * size + x]
                if ((c ushr 24) > 16) {
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                    if ((c ushr 24) > 200) {
                        lumSum += (0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)) / 255.0
                        opaque++
                    }
                }
            }
            if (maxX < 0) return icon
            // Ha az előtér szinte csak fehér (pl. Facebook „f”), a világos háttéren nem látszana: marad a teljes gyári ikon.

            val w = maxX - minX + 1; val h = maxY - minY + 1; val side = maxOf(w, h)
            val out = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(out).drawBitmap(bmp,
                android.graphics.Rect(minX, minY, maxX + 1, maxY + 1),
                android.graphics.Rect((side - w) / 2, (side - h) / 2, (side - w) / 2 + w, (side - h) / 2 + h), null)
            android.graphics.drawable.BitmapDrawable(resources, out)
        } catch (e: Exception) { icon }
    }

    /** Igaz, ha az adaptív ikon háttérrétege szinte fehér (átlagos világosság > 0,9). */
    private fun hasLightBackground(icon: android.graphics.drawable.AdaptiveIconDrawable): Boolean {
        val bg = icon.background ?: return true
        return try {
            val size = 108
            val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            bg.setBounds(0, 0, size, size); bg.draw(android.graphics.Canvas(bmp))
            val px = IntArray(size * size); bmp.getPixels(px, 0, size, 0, 0, size, size)
            var sum = 0.0; var n = 0
            for (c in px) if ((c ushr 24) > 200) {
                sum += (0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)) / 255.0; n++
            }
            n == 0 || sum / n > 0.9
        } catch (e: Exception) { false }
    }

    /** A teljes adaptív ikon (háttér + előtér) szabályos körbe vágva, a látható 72/108-as terület szerint. */
    private fun circleIcon(icon: android.graphics.drawable.AdaptiveIconDrawable): android.graphics.drawable.Drawable {
        val size = 432
        val full = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(full)
        icon.background?.let { it.setBounds(0, 0, size, size); it.draw(c) }
        icon.foreground?.let { it.setBounds(0, 0, size, size); it.draw(c) }
        val d = size * 72 / 108
        val out = android.graphics.Bitmap.createBitmap(d, d, android.graphics.Bitmap.Config.ARGB_8888)
        val oc = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        oc.drawCircle(d / 2f, d / 2f, d / 2f, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        val off = (size - d) / 2
        oc.drawBitmap(full, android.graphics.Rect(off, off, off + d, off + d), android.graphics.Rect(0, 0, d, d), paint)
        return android.graphics.drawable.BitmapDrawable(resources, out)
    }

    /** Az éppen érvényes (vagy ha egyik sem, az első) beállított idősáv, pl. „18:00–02:30”. */
    private fun currentWindowText(): String {
        val windows = ScheduleManager.getWindows(this)
        if (windows.isEmpty()) return "–"
        val now = Calendar.getInstance()
        val day = now.get(Calendar.DAY_OF_WEEK)
        val prevDay = if (day == Calendar.SUNDAY) Calendar.SATURDAY else day - 1
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val active = windows.firstOrNull { w ->
            val start = w.startHour * 60 + w.startMinute
            val end = w.endHour * 60 + w.endMinute
            if (start <= end) day in w.daysOfWeek && nowMin in start until end
            else (day in w.daysOfWeek && nowMin >= start) || (prevDay in w.daysOfWeek && nowMin < end)
        } ?: windows.first()
        return String.format(
            Locale.ROOT, "%02d:%02d–%02d:%02d",
            active.startHour, active.startMinute, active.endHour, active.endMinute
        )
    }

    /** Magyar névelő az app neve elé: „A Messenger”, „Az X”, „Az Instagram”. */
    private fun article(name: String): String {
        val first = name.trim().firstOrNull() ?: return "A"
        val c = first.lowercaseChar()
        if (c in "aáeéiíoóöőuúüű") return "Az"
        // Betűszó vagy egyetlen betű: a betű neve magánhangzóval kezdődik (ef, el, em, en, er, es, iksz)
        val word = name.trim().takeWhile { !it.isWhitespace() }
        val isAcronym = word.length == 1 || (word.length <= 4 && word == word.uppercase())
        if (isAcronym && first.uppercaseChar() in "FLMNRSX") return "Az"
        if (first == '1' || first == '5') return "Az"
        return "A"
    }
}
