package com.example.socialblock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * v1.17: testreszabható tiltási szabályok (ingyenes, korlátlan).
 * Egy szabály = mit (appok, oldalak) + mikor (napok + idősávok, vagy minta: páros/páratlan óra, ciklus).
 * Az alap idősáv és applista (ScheduleManager) változatlanul él mellette; egy app akkor tiltott,
 * ha az alap VAGY bármelyik rá vonatkozó szabály most aktív.
 * Lazítás (törlés, kikapcsolás, szűkítés) csak akkor, ha az adott szabály most nem aktív; szigorítani mindig lehet.
 */
data class Slot(val start: Int, val end: Int) { // percek éjfél óta; end < start = éjfélen átnyúló
    fun contains(min: Int) = if (start <= end) min in start until end else (min >= start || min < end)
    fun text() = String.format(Locale.ROOT, "%02d:%02d–%02d:%02d", start / 60, start % 60, end / 60, end % 60)
}

data class Rule(
    val id: String,
    val name: String,
    val apps: Set<String>,
    val sites: List<String>,
    val days: Set<Int>,           // Calendar.SUNDAY(1)..SATURDAY(7)
    val mode: String,             // windows | even | odd | cycle
    val slots: List<Slot>,        // windows: a tiltás sávjai; mintáknál: a minta érvényességi sávja (üres = egész nap)
    val onMin: Int = 45, val offMin: Int = 15,
    val enabled: Boolean = true
) {
    fun isActiveAt(cal: Calendar): Boolean {
        if (!enabled) return false
        val day = cal.get(Calendar.DAY_OF_WEEK)
        val prev = if (day == Calendar.SUNDAY) Calendar.SATURDAY else day - 1
        val min = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        // melyik sáv tartalmazza most (éjfélen átnyúlónál az előző nap is számít)
        fun slotNow(): Slot? = slots.firstOrNull { s ->
            if (s.start <= s.end) day in days && s.contains(min)
            else (day in days && min >= s.start) || (prev in days && min < s.end)
        }
        return when (mode) {
            "windows" -> slotNow() != null
            "even", "odd" -> {
                val inRange = if (slots.isEmpty()) day in days else slotNow() != null
                inRange && (cal.get(Calendar.HOUR_OF_DAY) % 2 == (if (mode == "even") 0 else 1))
            }
            "cycle" -> {
                val period = (onMin + offMin).coerceAtLeast(2)
                val s = if (slots.isEmpty()) (if (day in days) Slot(0, 0) else null) else slotNow()
                if (s == null) false else {
                    val since = (min - s.start + 1440) % 1440
                    since % period < onMin
                }
            }
            else -> false
        }
    }

    fun describe(): String {
        val d = if (days.size == 7) "minden nap" else Rules.DAY_ORDER.filter { it in days }.joinToString(", ") { Rules.DAY_SHORT[it] ?: "" }
        val range = if (slots.isEmpty()) "egész nap" else slots.joinToString(", ") { it.text() }
        return when (mode) {
            "even" -> "páros órákban · $range · $d"
            "odd" -> "páratlan órákban · $range · $d"
            "cycle" -> "$onMin perc tiltás / $offMin perc szabad · $range · $d"
            else -> "$range · $d"
        }
    }
}

object Rules {
    private const val PREFS = "socialblock_prefs"
    private const val KEY = "rules_v1"
    val DAY_ORDER = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)
    val DAY_SHORT = mapOf(Calendar.MONDAY to "H", Calendar.TUESDAY to "K", Calendar.WEDNESDAY to "Sze", Calendar.THURSDAY to "Cs",
        Calendar.FRIDAY to "P", Calendar.SATURDAY to "Szo", Calendar.SUNDAY to "V")

    fun all(ctx: Context): List<Rule> {
        val arr = try { JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { i -> try { fromJson(arr.getJSONObject(i)) } catch (_: Exception) { null } }
    }

    private fun saveAll(ctx: Context, list: List<Rule>) {
        val arr = JSONArray(); list.forEach { arr.put(toJson(it)) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun isActive(ctx: Context, r: Rule): Boolean =
        ScheduleManager.isSimpleBlockingEnabled(ctx) && r.isActiveAt(Calendar.getInstance()) && !ScheduleManager.isTemporarilyUnlocked(ctx)

    fun anyActive(ctx: Context): Boolean = all(ctx).any { isActive(ctx, it) }

    /** A csomagot most tiltja-e valamelyik szabály; a szabály nevét adja vissza (vagy null). */
    fun blockingRule(ctx: Context, pkg: String): Rule? = all(ctx).firstOrNull { pkg in it.apps && isActive(ctx, it) }

    /** Az összes most aktív szabály oldalai (a szinkronhoz / böngészőhöz). */
    fun activeSites(ctx: Context): List<String> = all(ctx).filter { isActive(ctx, it) }
        .flatMap { r -> r.sites + r.apps.flatMap { ScheduleManager.APP_SITES[it] ?: emptyList() } }.distinct()

    /**
     * Mentés védelemmel: új szabály mindig mehet. Meglévő aktív szabályt csak szigorítani lehet
     * (appot/oldalt hozzáadni); bármi más változtatás aktív szabályon elutasítva → false.
     */
    fun save(ctx: Context, r: Rule): Boolean {
        val list = all(ctx).toMutableList()
        val i = list.indexOfFirst { it.id == r.id }
        if (i >= 0) {
            val old = list[i]
            if (isActive(ctx, old)) {
                val onlyStricter = r.apps.containsAll(old.apps) && r.sites.containsAll(old.sites) &&
                    r.days == old.days && r.mode == old.mode && r.slots == old.slots &&
                    r.onMin == old.onMin && r.offMin == old.offMin && r.enabled
                if (!onlyStricter) return false
            }
            list[i] = r
        } else list.add(r)
        saveAll(ctx, list)
        return true
    }

    fun delete(ctx: Context, id: String): Boolean {
        val list = all(ctx).toMutableList()
        val r = list.firstOrNull { it.id == id } ?: return true
        if (isActive(ctx, r)) return false
        list.remove(r); saveAll(ctx, list); return true
    }

    fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36)

    fun toJson(r: Rule): JSONObject = JSONObject().apply {
        put("id", r.id); put("name", r.name)
        put("apps", JSONArray(r.apps.sorted())); put("sites", JSONArray(r.sites))
        put("days", JSONArray(r.days.sorted())); put("mode", r.mode)
        put("slots", JSONArray().also { a -> r.slots.forEach { a.put(JSONObject().put("s", it.start).put("e", it.end)) } })
        put("on", r.onMin); put("off", r.offMin); put("enabled", r.enabled)
    }

    /** A szinkronhoz (Windows-modul, böngésző): olvasható időkkel. */
    fun toSyncJson(r: Rule): JSONObject = toJson(r).apply {
        put("slots", JSONArray().also { a -> r.slots.forEach { a.put(JSONObject().put("start", fmt(it.start)).put("end", fmt(it.end))) } })
        put("sites", JSONArray((r.sites + r.apps.flatMap { ScheduleManager.APP_SITES[it] ?: emptyList() }).distinct()))
    }

    private fun fmt(m: Int) = String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)

    private fun fromJson(o: JSONObject): Rule {
        fun strs(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val sl = o.optJSONArray("slots")?.let { a -> (0 until a.length()).map { val x = a.getJSONObject(it); Slot(x.getInt("s"), x.getInt("e")) } } ?: emptyList()
        val days = o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: (1..7).toSet()
        return Rule(o.getString("id"), o.optString("name", "Szabály"), strs("apps").toSet(), strs("sites"), days,
            o.optString("mode", "windows"), sl, o.optInt("on", 45), o.optInt("off", 15), o.optBoolean("enabled", true))
    }
}
