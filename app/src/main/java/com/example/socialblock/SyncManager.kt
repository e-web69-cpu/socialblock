package com.example.socialblock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * v1.6: opcionális szinkron a sb.trendz.hu szerverrel.
 * Csak az állapot megy fel: idősáv, tiltott appok csomagnevei, AKTÍV/INAKTÍV (enabled).
 * A segítő száma és a feloldási események NEM kerülnek fel. Kulcs nélkül az app semmit nem küld.
 * Offline vagy hiba esetén a helyi szabályok érvényben maradnak (fail-closed).
 */
object SyncManager {
    private const val PREFS = "socialblock_sync"
    private const val BASE_LEGACY = "https://sb.trendz.hu/api.php"
    private const val BASE_V2 = "https://app.socialock.hu/v2.php"
    private const val K_BASE = "base"
    private const val K_KEY = "master_key"
    private const val K_HASH = "last_hash"
    private const val K_OK_AT = "last_ok_at"
    private const val K_TRY_AT = "last_try_at"
    private const val K_ERR = "last_err"
    private const val RETRY_MS = 5 * 60_000L
    private const val REFRESH_MS = 25 * 60_000L // v1.13.3: életjel legalább 25 percenként (a szerver 90 perc után nem tilt a gépen)
    private const val K_PC_SEEN = "pc_seen"
    private const val K_SRV_STATUS = "srv_status"
    private const val K_SRV_WIN = "srv_win"
    private const val MIN_GAP_MS = 2_000L

    @Volatile private var busy = false

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** v1.10: saját (névtelen) fiók a v2 szerveren; a régi, kézzel beírt kulcs a tulajdonosi api.php-t használja. */
    fun isV2(ctx: Context): Boolean = p(ctx).getString(K_BASE, "") == "v2"
    private fun base(ctx: Context) = if (isV2(ctx)) BASE_V2 else BASE_LEGACY

    private fun post(url: String, key: String?, body: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 8000; c.doOutput = true
        if (key != null) c.setRequestProperty("X-Key", key)
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val text = try { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: "" } catch (e: Exception) { "" }
        c.disconnect()
        return code to text
    }

    private fun ui(ctx: Context, r: Runnable) { android.os.Handler(ctx.mainLooper).post(r) }

    /** Névtelen fiók létrehozása (nincs bejelentkezés): a szerver master kulcsot ad, csak a telefonon tárolódik. */
    fun registerAsync(ctx: Context, done: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        thread(name = "socialock-register") {
            val ok = try {
                val (code, text) = post("$BASE_V2?r=register", null, "{}")
                if (code == 200) {
                    val m = JSONObject(text).getString("master")
                    p(app).edit().putString(K_KEY, m).putString(K_BASE, "v2").remove(K_HASH).remove(K_ERR).putLong(K_TRY_AT, 0L).apply()
                    true
                } else false
            } catch (e: Exception) { false }
            ui(app) { done(ok) }
        }
    }

    /** Rövid, 10 percig érvényes párosítókód a számítógépes modulhoz. */
    fun requestPairCode(ctx: Context, done: (String?) -> Unit) {
        val key = p(ctx).getString(K_KEY, null)
        val app = ctx.applicationContext
        if (key.isNullOrBlank() || !isV2(ctx)) { done(null); return }
        thread(name = "socialock-pair") {
            val code = try {
                val (c, text) = post("$BASE_V2?r=pair", key, "{}")
                if (c == 200) JSONObject(text).getString("code") else null
            } catch (e: Exception) { null }
            ui(app) { done(code) }
        }
    }

    /** v1.14: a gépen (socialock.hu/gep) mutatott 6 jegyű kód hozzákötése ehhez a fiókhoz. Eredmény: HTTP-kód (0 = nincs kapcsolat). */
    fun linkPcAsync(ctx: Context, code: String, done: (Int) -> Unit) {
        val key = p(ctx).getString(K_KEY, null)
        val app = ctx.applicationContext
        if (key.isNullOrBlank() || !isV2(ctx)) { done(401); return }
        thread(name = "socialock-pclink") {
            val res = try { post("$BASE_V2?r=pclink", key, JSONObject().put("code", code).toString()).first } catch (e: Exception) { 0 }
            if (res == 200) syncBlocking(app)
            ui(app) { done(res) }
        }
    }

    /** v1.13: a gépen megnyitható link, amely a kóddal kitöltött Windows-telepítőt tölti le (a kódot nem használja fel). */
    fun installerLink(code: String): String = "$BASE_V2?r=win&c=$code"

    /** v1.13.1: tiltási időn kívül a védelem kikapcsolásakor (az app törlése előtt) a fiók azonnal törlődik a szerverről. */
    fun deleteAccountBlocking(ctx: Context) {
        val key = p(ctx).getString(K_KEY, null)
        if (key.isNullOrBlank() || !isV2(ctx)) return
        try { if (post("$BASE_V2?r=delete", key, "{}").first == 200) clearKey(ctx.applicationContext) } catch (_: Exception) {}
    }

    /** Fiók törlése a szerverről (v2), majd helyi kikapcsolás. */
    fun deleteAccountAsync(ctx: Context, done: (Boolean) -> Unit) {
        val key = p(ctx).getString(K_KEY, null)
        val app = ctx.applicationContext
        if (key.isNullOrBlank() || !isV2(ctx)) { clearKey(app); done(true); return }
        thread(name = "socialock-delete") {
            val ok = try { post("$BASE_V2?r=delete", key, "{}").first == 200 } catch (e: Exception) { false }
            ui(app) { if (ok) clearKey(app); done(ok) }
        }
    }

    fun hasKey(ctx: Context): Boolean = !p(ctx).getString(K_KEY, null).isNullOrBlank()

    fun setKey(ctx: Context, key: String) {
        p(ctx).edit().putString(K_KEY, key.trim()).remove(K_BASE).remove(K_HASH).remove(K_ERR).putLong(K_TRY_AT, 0L).apply()
    }

    fun hasConsent(ctx: Context): Boolean = p(ctx).getBoolean("consent", false)
    fun setConsent(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("consent", v).apply() }
    fun getReadKey(ctx: Context): String = p(ctx).getString("read_key", "") ?: ""
    fun setReadKey(ctx: Context, k: String) { p(ctx).edit().putString("read_key", k.trim()).apply() }

    fun clearKey(ctx: Context) {
        val rk = getReadKey(ctx); p(ctx).edit().clear().putString("read_key", rk).putBoolean("consent", false).apply()
    }

    // A szerver szigorúan HH:MM formátumot vár (két számjegyű óra).
    private fun fmt(h: Int, m: Int) = String.format(Locale.ROOT, "%02d:%02d", h, m)

    private fun buildBody(ctx: Context): String {
        val o = JSONObject()
        // v1.13.3: sáv nélkül nincs tiltás – a szerver (és a gép) is kikapcsoltnak lássa
        val w0 = ScheduleManager.getWindows(ctx).firstOrNull()
        o.put("enabled", ScheduleManager.isSimpleBlockingEnabled(ctx) && w0 != null)
        val windows = JSONArray()
        val w = ScheduleManager.getWindows(ctx).firstOrNull()
        if (w != null) {
            val days = JSONArray()
            for (d in 1..7) days.put(d) // 1 = vasárnap … 7 = szombat, minden nap
            val wo = JSONObject()
            wo.put("days", days)
            wo.put("start", fmt(w.startHour, w.startMinute))
            wo.put("end", fmt(w.endHour, w.endMinute))
            windows.put(wo)
        }
        o.put("windows", windows)
        val apps = JSONArray()
        ScheduleManager.getBlockedPackages(ctx).sorted().forEach { apps.put(it) }
        o.put("apps", apps)
        val sites = JSONArray()
        ScheduleManager.getEffectiveSites(ctx).forEach { sites.put(it) }
        o.put("sites", sites)
        // v1.17: szabályok (a Windows-modul és a böngésző a frissítésük után használja)
        val rules = JSONArray(); Rules.all(ctx).forEach { rules.put(Rules.toSyncJson(it)) }
        o.put("rules", rules)
        return o.toString()
    }

    /** Ha van kulcs és változott az állapot (vagy lejárt a frissítés), feltölti. Bármikor hívható, gyorsan visszatér. */
    fun syncIfNeeded(ctx: Context, force: Boolean = false) {
        val key = p(ctx).getString(K_KEY, null)
        if (key.isNullOrBlank() || busy || !hasConsent(ctx)) return
        val body = buildBody(ctx)
        val now = System.currentTimeMillis()
        val pr = p(ctx)
        val changed = body != pr.getString(K_HASH, null)
        val sinceTry = now - pr.getLong(K_TRY_AT, 0L)
        val failedBefore = !pr.getString(K_ERR, null).isNullOrEmpty()
        if (!force) {
            if (!changed && sinceTry < REFRESH_MS) return
            if (changed && sinceTry < MIN_GAP_MS) return
            if (changed && failedBefore && sinceTry < RETRY_MS) return
        }
        busy = true
        pr.edit().putLong(K_TRY_AT, now).apply()
        val app = ctx.applicationContext
        thread(name = "socialock-sync") { doPost(app, key, body) }
    }

    /** v1.13.3: szinkron feltöltés a hívó szálon (háttérfeladatból, riasztásból). */
    fun syncBlocking(ctx: Context) {
        val key = p(ctx).getString(K_KEY, null)
        if (key.isNullOrBlank() || busy || !hasConsent(ctx)) return
        busy = true
        p(ctx).edit().putLong(K_TRY_AT, System.currentTimeMillis()).apply()
        doPost(ctx.applicationContext, key, buildBody(ctx))
    }

    private fun doPost(app: Context, key: String, body: String) {
            try {
                val (code, text) = post(base(app) + "?r=rules", key, body)
                val e = p(app).edit()
                if (code == 200) try {
                    val j = JSONObject(text)
                    if (j.has("pc_seen")) e.putLong(K_PC_SEEN, j.optLong("pc_seen", 0L) * 1000L)
                    if (j.has("status")) e.putString(K_SRV_STATUS, j.optString("status", ""))
                    if (j.has("window_text")) e.putString(K_SRV_WIN, j.optString("window_text", ""))
                } catch (_: Exception) {}
                when (code) {
                    200 -> e.putString(K_HASH, body).putLong(K_OK_AT, System.currentTimeMillis()).remove(K_ERR)
                    401 -> e.putString(K_ERR, "Hibás kulcs (401)")
                    403 -> e.putString(K_ERR, "A kulcs nem módosíthat (403)")
                    423, 409 -> e.putString(K_ERR, "A szerver tiltási időben zárolva van ($code)")
                    400 -> e.putString(K_ERR, "A szerver elutasította az adatot (400)")
                    else -> e.putString(K_ERR, "Szerverhiba ($code)")
                }
                e.apply()
            } catch (ex: Exception) {
                p(app).edit().putString(K_ERR, "Nincs kapcsolat").apply()
            } finally {
                busy = false
            }
    }

    /** v1.13.3: mit lát a gép – a szerver állapota és a gép utolsó jelentkezése. Null, ha nincs összekötött gép. */
    fun pcStatusText(ctx: Context): String? {
        val pr = p(ctx)
        val seen = pr.getLong(K_PC_SEEN, 0L)
        if (!hasKey(ctx) || seen <= 0L) return null
        val st = if (pr.getString(K_SRV_STATUS, "") == "AKTIV") ctx.getString(R.string.status_active_word) else ctx.getString(R.string.status_inactive_word)
        val win = pr.getString(K_SRV_WIN, "") ?: ""
        val t = SimpleDateFormat("MM.dd. HH:mm", Locale.ROOT).format(Date(seen))
        return ctx.getString(R.string.pc_status_line, t, st, if (win.isEmpty()) "–" else win)
    }

    fun statusText(ctx: Context): String {
        if (!hasKey(ctx)) return ctx.getString(R.string.sync_status_off)
        val pr = p(ctx)
        val err = pr.getString(K_ERR, null)
        val ok = pr.getLong(K_OK_AT, 0L)
        val okText = if (ok > 0) SimpleDateFormat("yyyy.MM.dd. HH:mm", Locale.ROOT).format(Date(ok)) else null
        return when {
            !err.isNullOrEmpty() && okText != null -> ctx.getString(R.string.sync_status_err_ok, err, okText)
            !err.isNullOrEmpty() -> ctx.getString(R.string.sync_status_err, err)
            okText != null -> ctx.getString(R.string.sync_status_ok, okText)
            else -> ctx.getString(R.string.sync_status_wait)
        }
    }
}
