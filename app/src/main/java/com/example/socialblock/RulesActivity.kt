package com.example.socialblock

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.util.Calendar

/** v1.17: tiltási szabályok listája és szerkesztője (ingyenes, korlátlan). */
class RulesActivity : AppCompatActivity() {

    private val blue = Color.parseColor("#2D65F8")
    private val green = Color.parseColor("#10B981")
    private val dark = Color.parseColor("#111827")
    private val gray = Color.parseColor("#6B7280")
    private lateinit var list: LinearLayout

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun round(fill: Int, stroke: Int = 0, r: Int = 14) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(fill); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun text(s: String, size: Float = 15f, color: Int = dark, bold: Boolean = false) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(24), dp(18), dp(24)); setBackgroundColor(Color.parseColor("#F5F7FF")) }
        root.addView(text("Szabályok", 22f, dark, true))
        root.addView(text("Külön tiltás appokra és oldalakra. Egy app akkor tiltott, ha az Alap idősáv vagy bármelyik szabálya most tilt. Aktív szabályt csak szigorítani lehet.", 14f, gray).apply { layoutParams = lp(6) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = lp(14) }
        root.addView(list)
        root.addView(Button(this).apply {
            text = "+  Új szabály"; isAllCaps = false; setTextColor(Color.WHITE); textSize = 16f; background = round(blue)
            layoutParams = lp(10); setOnClickListener { edit(null) }
        })
        root.addView(Button(this).apply {
            text = "Vissza"; isAllCaps = false; setTextColor(blue); background = round(Color.WHITE, blue)
            layoutParams = lp(8); setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() { super.onResume(); draw() }

    private fun draw() {
        list.removeAllViews()
        val base = ScheduleManager.getWindows(this).firstOrNull()
        list.addView(card("Alap", (base?.let { String.format("%02d:%02d–%02d:%02d", it.startHour, it.startMinute, it.endHour, it.endMinute) } ?: "nincs idősáv") +
            " · ${ScheduleManager.getBlockedPackages(this).size} app (a főképernyőn állítható)", ScheduleManager.isBlockingActiveNow(this)) { finish() })
        Rules.all(this).forEach { r -> list.addView(card(r.name, r.describe() + " · " + appsText(r), Rules.isActive(this, r), !r.enabled) { edit(r) }) }
    }

    private fun appsText(r: Rule): String {
        val names = r.apps.map { label(it) } + r.sites
        return if (names.isEmpty()) "nincs app" else names.take(3).joinToString(", ") + if (names.size > 3) " +${names.size - 3}" else ""
    }

    private fun label(pkg: String) = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }

    private fun card(title: String, sub: String, active: Boolean, off: Boolean = false, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); background = round(Color.WHITE, Color.parseColor("#D6DEFA"))
        layoutParams = lp(8); isClickable = true; setOnClickListener { onClick() }
        addView(LinearLayout(this@RulesActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(title, 16f, if (off) gray else dark, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (active) addView(text("  most tilt  ", 12f, Color.parseColor("#791F1F")).apply { background = round(Color.parseColor("#FCEBEB"), 0, 8) })
            if (off) addView(text("  kikapcsolva  ", 12f, gray).apply { background = round(Color.parseColor("#EEF0F4"), 0, 8) })
        })
        addView(text(sub, 13f, gray).apply { layoutParams = lp(4) })
    }

    // ---- Szerkesztő ----
    private fun edit(orig: Rule?) {
        val active = orig != null && Rules.isActive(this, orig)
        val apps = (orig?.apps ?: emptySet()).toMutableSet()
        val days = (orig?.days ?: (1..7).toSet()).toMutableSet()
        val slots = (orig?.slots ?: emptyList()).toMutableList()
        var mode = orig?.mode ?: "windows"

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        if (active) box.addView(text("Ez a szabály most tilt. Csak szigorítani lehet: appot vagy oldalt hozzáadni.", 13f, Color.parseColor("#854F0B")).apply {
            background = round(Color.parseColor("#FAEEDA"), 0, 8); setPadding(dp(10), dp(8), dp(10), dp(8)) })
        fun label2(s: String) = box.addView(text(s, 12f, gray).apply { layoutParams = lp(12) })

        label2("Név")
        val name = EditText(this).apply { setText(orig?.name ?: ""); hint = "pl. Instagram páros órákban"; isEnabled = !active }
        box.addView(name)

        label2("Mit tilt – appok")
        val appsTv = text("", 14f, dark)
        fun refreshApps() { appsTv.text = if (apps.isEmpty()) "nincs kiválasztva" else apps.map { label(it) }.sorted().joinToString(", ") }
        refreshApps(); box.addView(appsTv)
        box.addView(Button(this).apply { text = "Appok kiválasztása"; isAllCaps = false; setOnClickListener { pickApps(apps, if (active) orig!!.apps else emptySet()) { refreshApps() } } })

        label2("Weboldalak (vesszővel; az ismert appok oldala magától jön)")
        val sites = EditText(this).apply { setText((orig?.sites ?: emptyList()).joinToString(", ")); hint = "pl. youtube.com"; inputType = InputType.TYPE_TEXT_VARIATION_URI }
        box.addView(sites)

        label2("Mikor")
        val modes = listOf("windows" to "Idősávok", "even" to "Páros órákban", "odd" to "Páratlan órákban", "cycle" to "Ciklus (X perc tilt, Y szabad)")
        val rg = RadioGroup(this)
        modes.forEachIndexed { i, (k, t) -> rg.addView(RadioButton(this).apply { id = 100 + i; text = t; isChecked = k == mode; isEnabled = !active }) }
        box.addView(rg)

        val cycleRow = LinearLayout(this).apply { layoutParams = lp(4) }
        val onEt = EditText(this).apply { setText((orig?.onMin ?: 45).toString()); inputType = InputType.TYPE_CLASS_NUMBER; hint = "tilt (perc)"; isEnabled = !active }
        val offEt = EditText(this).apply { setText((orig?.offMin ?: 15).toString()); inputType = InputType.TYPE_CLASS_NUMBER; hint = "szabad (perc)"; isEnabled = !active }
        cycleRow.addView(text("Tilt ", 14f)); cycleRow.addView(onEt, LinearLayout.LayoutParams(0, -2, 1f))
        cycleRow.addView(text("  szabad ", 14f)); cycleRow.addView(offEt, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(cycleRow)

        label2("Napok")
        val dayRow = LinearLayout(this)
        Rules.DAY_ORDER.forEach { d ->
            dayRow.addView(CheckBox(this).apply { text = Rules.DAY_SHORT[d]; isChecked = d in days; isEnabled = !active
                setOnCheckedChangeListener { _, c -> if (c) days.add(d) else days.remove(d) } }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(2) })
        }
        box.addView(HorizontalScrollView(this).apply { addView(dayRow) })

        val slotLabel = text("", 12f, gray).apply { layoutParams = lp(12) }
        box.addView(slotLabel)
        val slotBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(slotBox)
        fun drawSlots() {
            slotLabel.text = if (mode == "windows") "Idősávok (ekkor tilt)" else "Ebben a sávban érvényes (üres = egész nap)"
            cycleRow.visibility = if (mode == "cycle") View.VISIBLE else View.GONE
            slotBox.removeAllViews()
            slots.forEachIndexed { i, s ->
                slotBox.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(s.text(), 15f), LinearLayout.LayoutParams(0, -2, 1f))
                    if (!active) addView(Button(this@RulesActivity).apply { text = "Törlés"; isAllCaps = false; setOnClickListener { slots.removeAt(i); drawSlots() } })
                })
            }
        }
        rg.setOnCheckedChangeListener { _, id -> mode = modes[id - 100].first; drawSlots() }
        drawSlots()
        if (!active) box.addView(Button(this).apply { text = "+ Idősáv"; isAllCaps = false; setOnClickListener {
            TimePickerDialog(this@RulesActivity, { _, h1, m1 ->
                TimePickerDialog(this@RulesActivity, { _, h2, m2 ->
                    val s = Slot(h1 * 60 + m1, h2 * 60 + m2)
                    if (s.start == s.end) toast("A kezdés és a vég nem lehet ugyanaz.") else { slots.add(s); drawSlots() }
                }, (h1 + 1) % 24, m1, true).apply { setTitle("Vége") }.show()
            }, 8, 0, true).apply { setTitle("Kezdete") }.show()
        } })

        val dlg = AlertDialog.Builder(this)
            .setTitle(if (orig == null) "Új szabály" else "Szabály szerkesztése")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Mentés", null)
            .setNegativeButton("Mégse", null)
        if (orig != null && !active) dlg.setNeutralButton("Törlés") { _, _ ->
            AlertDialog.Builder(this).setMessage("Biztosan törlöd: ${orig.name}?").setPositiveButton("Törlés") { _, _ ->
                if (!Rules.delete(this, orig.id)) toast("Most tilt, ezért nem törölhető.") else { SyncManager.syncIfNeeded(this, true); draw() }
            }.setNegativeButton("Mégse", null).show()
        }
        val d = dlg.create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val siteList = ScheduleManager.parseSites(sites.text.toString())
                val on = onEt.text.toString().toIntOrNull() ?: 0; val off = offEt.text.toString().toIntOrNull() ?: 0
                val err = when {
                    apps.isEmpty() && siteList.isEmpty() -> "Válassz legalább egy appot vagy oldalt."
                    days.isEmpty() -> "Jelölj be legalább egy napot."
                    mode == "windows" && slots.isEmpty() -> "Adj meg legalább egy idősávot."
                    mode == "cycle" && (on < 1 || off < 1 || on + off > 720) -> "A ciklus: tiltás és szabad idő legalább 1 perc, együtt legfeljebb 720."
                    else -> null
                }
                if (err != null) { toast(err); return@setOnClickListener }
                val nm = name.text.toString().trim().ifEmpty { apps.map { label(it) }.firstOrNull() ?: siteList.firstOrNull() ?: "Szabály" }
                val r = Rule(orig?.id ?: Rules.newId(), nm, apps.filter { !NeverBlock.isProtected(this, it) }.toSet(), siteList, days.toSet(), mode, slots.toList(), on, off, true)
                if (!Rules.save(this, r)) { toast("Ez a szabály most tilt: csak appot vagy oldalt adhatsz hozzá."); return@setOnClickListener }
                SyncManager.syncIfNeeded(this, true)
                d.dismiss(); draw()
            }
        }
        d.show()
    }

    /** App-választó kereséssel; a „locked” appok (aktív szabályban már bent vannak) nem vehetők ki. */
    private fun pickApps(sel: MutableSet<String>, locked: Set<String>, done: () -> Unit) {
        val all = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.filter { it != packageName && !NeverBlock.isProtected(this, it) }.distinct()
            .sortedWith(compareBy({ it !in sel }, { label(it).lowercase() }))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val search = EditText(this).apply { hint = "Keresés" }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill(q: String) {
            inner.removeAllViews()
            all.filter { q.isBlank() || label(it).contains(q, true) }.forEach { p ->
                inner.addView(CheckBox(this).apply { text = label(p); isChecked = p in sel
                    setOnCheckedChangeListener { b, c ->
                        if (!c && p in locked) { b.isChecked = true; toast("A szabály most tilt, ez az app nem vehető ki.") }
                        else if (c) sel.add(p) else sel.remove(p) } })
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { fill(s.toString()) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        fill(""); box.addView(search); box.addView(ScrollView(this).apply { addView(inner) }, LinearLayout.LayoutParams(-1, dp(380)))
        AlertDialog.Builder(this).setTitle("Appok").setView(box).setPositiveButton("Kész") { _, _ -> done() }.setOnDismissListener { done() }.show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
