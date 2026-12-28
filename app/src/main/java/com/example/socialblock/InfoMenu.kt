package com.example.socialblock

import android.app.Activity
import android.content.Intent
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView

/** A létramenü (útmutató, működés, protokoll, adatvédelem, Kisegítő lehetőség) – fő- és tiltó képernyőn is. */
object InfoMenu {
    private val items = listOfNotNull(
        R.string.info_install_title to R.string.info_install_body,
        R.string.info_howto_title to R.string.info_howto_body,
        if (ScheduleManager.UNLOCK_ENABLED) R.string.info_protocol_title to R.string.info_protocol_body else null,
        R.string.info_privacy_title to R.string.info_privacy_body,
        R.string.info_a11y_title to R.string.info_a11y_body,
        R.string.info_tester_title to R.string.info_tester_body
    )

    fun show(activity: Activity, anchor: View) {
        val popup = PopupMenu(activity, anchor)
        items.forEachIndexed { i, (title, _) -> popup.menu.add(0, i, i, title) }
        // v1.15.3: a szinkron beállításai a „Saját gép szinkron” alatt vannak; külön menüpont csak akkor,
        // ha az éles (szinkron nélküli) buildben egy korábbi bétából bekapcsolva maradt (kikapcsolás/adattörlés).
        if (!BuildConfig.PC_SYNC && SyncManager.hasConsent(activity)) popup.menu.add(0, items.size, items.size, R.string.sync_menu_title)
        popup.menu.add(0, items.size + 1, items.size + 1, R.string.sites_menu_title)
        popup.menu.add(0, items.size + 2, items.size + 2, if (BuildConfig.PC_SYNC) R.string.pc_menu_title else R.string.pc_soon_menu)
        popup.menu.add(0, items.size + 3, items.size + 3, R.string.website_menu_title)
        popup.menu.add(0, items.size + 4, items.size + 4, R.string.update_menu_title)
        // v1.16 (csak béta): Segítő
        if (Segito.enabled) popup.menu.add(0, items.size + 5, items.size + 5, R.string.segito_menu_title)
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == items.size + 5) { Segito.showDialog(activity); return@setOnMenuItemClickListener true }
            if (item.itemId == items.size + 4) {
                // v1.14: a Play Áruház SociaLock-oldala, ott a „Frissítés” gomb
                val pkg = activity.packageName
                try { activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pkg")).setPackage("com.android.vending")) }
                catch (_: Exception) { try { activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))) } catch (_: Exception) {} }
                return@setOnMenuItemClickListener true
            }
            if (item.itemId == items.size + 3) {
                try { activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(WEBSITE))) } catch (_: Exception) {}
                return@setOnMenuItemClickListener true
            }
            if (item.itemId == items.size + 2) { showPcDialog(activity); return@setOnMenuItemClickListener true }
            if (item.itemId == items.size + 1) { showSitesDialog(activity); return@setOnMenuItemClickListener true }
            if (item.itemId == items.size) { showSyncDialog(activity); return@setOnMenuItemClickListener true }
            val (title, body) = items[item.itemId]
            activity.startActivity(Intent(activity, InfoActivity::class.java)
                .putExtra(InfoActivity.EXTRA_TITLE, title)
                .putExtra(InfoActivity.EXTRA_BODY, body))
            true
        }
        popup.show()
    }


    /** Biztosan megjelenik a billentyűzet, és van "Beillesztés" gomb a vágólapról. */
    private fun addPasteButton(activity: Activity, box: LinearLayout, input: EditText) {
        val b = android.widget.Button(activity).apply {
            setText(R.string.paste_clipboard)
            setOnClickListener {
                val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) input.setText(t) else android.widget.Toast.makeText(activity, R.string.paste_empty, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        box.addView(b)
    }

    private fun showKeyboard(dialog: AlertDialog, input: EditText) {
        dialog.window?.apply {
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        input.isFocusable = true; input.isFocusableInTouchMode = true; input.isEnabled = true
        input.setOnClickListener {
            input.requestFocus()
            (dialog.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private const val WEBSITE = "https://socialock.hu"
    private const val PC_LINK = "https://raw.githubusercontent.com/e-web69-cpu/socialblock/main/dist/SociaLock_windows_modul.zip"

    private const val TESTER_GROUP = "https://groups.google.com/g/socialock-tesztelok/about"
    private const val BETA_OPTIN = "https://play.google.com/apps/testing/hu.socialock.app"

    /** Éles változat: a gépes szinkron még nincs benne – leírás + csatlakozás a béta teszthez. */
    private fun showPcSoon(activity: Activity) {
        fun open(u: String) { try { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } catch (_: Exception) {} }
        AlertDialog.Builder(activity)
            .setTitle(R.string.pc_soon_title)
            .setMessage(R.string.pc_soon_body)
            .setPositiveButton(R.string.pc_soon_group) { _, _ -> open(TESTER_GROUP) }
            .setNeutralButton(R.string.pc_soon_optin) { _, _ -> open(BETA_OPTIN) }
            .setNegativeButton(R.string.pc_soon_close, null)
            .show()
    }

    fun showPcDialog(activity: Activity) {
        if (!BuildConfig.PC_SYNC) { showPcSoon(activity); return }
        if (SyncManager.isV2(activity) || !SyncManager.hasKey(activity)) { showPcDialogV3(activity); return }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.pc_steps) })
        val input = EditText(activity).apply {
            setHint(R.string.pc_key_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setText(SyncManager.getReadKey(activity))
        }
        box.addView(input)
        addPasteButton(activity, box, input)
        fun save() { SyncManager.setReadKey(activity, input.text.toString()) }
        val scroll = android.widget.ScrollView(activity).apply { addView(box) }
        val pcDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.pc_menu_title)
            .setView(scroll)
            .setPositiveButton(R.string.pc_share_link) { _, _ ->
                save()
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, PC_LINK)
                }, activity.getString(R.string.pc_share_link)))
            }
            .setNeutralButton(R.string.pc_copy_key) { _, _ ->
                save()
                val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("SociaLock", input.text.toString().trim()))
                android.widget.Toast.makeText(activity, R.string.pc_key_copied, android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.sync_save) { _, _ -> save() }
            .create()
        pcDialog.show(); showKeyboard(pcDialog, input)
    }

    /**
     * v1.14: fordított összekötés. A gépen a socialock.hu/gep oldal mutat egy QR-kódot és egy 6 jegyű kódot,
     * a telefon ezt beolvassa vagy bekéri, és a fiókjához köti. Linkmegosztás nincs.
     */
    private fun showPcDialogV3(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.pc_v14_lead); textSize = 17f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        box.addView(TextView(activity).apply { setText(R.string.pc_v14_steps); setPadding(0, pad / 2, 0, 0) })
        SyncManager.pcStatusText(activity)?.let { st -> box.addView(TextView(activity).apply { text = st; setPadding(0, pad / 2, 0, 0); alpha = 0.75f }) }
        // v1.15.3: a régi „Szinkron (szerver)” menüpont helyett innen érhető el a kikapcsolás és az adattörlés.
        val settingsLink = if (SyncManager.hasConsent(activity)) TextView(activity).apply {
            setText(R.string.pc_sync_settings_link)
            setTextColor(0xFF2D65F8.toInt())
            setPadding(0, pad, 0, pad / 2)
            box.addView(this)
        } else null
        val dlg = AlertDialog.Builder(activity)
            .setTitle(R.string.pc_menu_title)
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setPositiveButton(R.string.pc_v14_scan) { _, _ -> ensureSync(activity) { scanPcCode(activity) } }
            .setNeutralButton(R.string.pc_v14_type) { _, _ -> ensureSync(activity) { typePcCode(activity) } }
            .setNegativeButton(R.string.sync_cancel, null)
            .create()
        settingsLink?.setOnClickListener { dlg.dismiss(); showSyncDialog(activity) }
        dlg.show()
    }

    /** Ha még nincs szinkron, egy elfogadással bekapcsolja (névtelen fiók), majd folytatja. */
    private fun ensureSync(activity: Activity, then: () -> Unit) {
        if (SyncManager.hasKey(activity) && SyncManager.isV2(activity) && SyncManager.hasConsent(activity)) { then(); return }
        AlertDialog.Builder(activity)
            .setTitle(R.string.sync_dialog_title)
            .setMessage(R.string.sync_consent)
            .setPositiveButton(R.string.pc_v14_accept) { _, _ ->
                SyncManager.setConsent(activity, true)
                if (SyncManager.hasKey(activity) && SyncManager.isV2(activity)) { SyncManager.syncIfNeeded(activity, force = true); then() }
                else SyncManager.registerAsync(activity) { ok ->
                    if (ok) { SyncManager.syncIfNeeded(activity, force = true); then() }
                    else android.widget.Toast.makeText(activity, R.string.sync_register_failed, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.sync_cancel, null)
            .show()
    }

    private fun scanPcCode(activity: Activity) {
        try {
            val opts = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE).build()
            com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(activity, opts).startScan()
                .addOnSuccessListener { bc ->
                    val code = Regex("(\\d{6})(?!.*\\d)").find(bc.rawValue ?: "")?.groupValues?.get(1)
                    if (code == null) android.widget.Toast.makeText(activity, R.string.pc_v14_bad_qr, android.widget.Toast.LENGTH_LONG).show()
                    else linkPc(activity, code)
                }
                .addOnFailureListener { typePcCode(activity) }
        } catch (_: Throwable) { typePcCode(activity) }
    }

    private fun typePcCode(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
            textSize = 30f; letterSpacing = 0.3f; gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.MONOSPACE
            setHint("000000")
        }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0); addView(input) }
        val d = AlertDialog.Builder(activity)
            .setTitle(R.string.pc_v14_type_title)
            .setMessage(R.string.pc_v14_type_msg)
            .setView(box)
            .setPositiveButton(R.string.pc_v14_link) { _, _ ->
                val c = input.text.toString().filter { it.isDigit() }
                if (c.length == 6) linkPc(activity, c)
                else android.widget.Toast.makeText(activity, R.string.pc_v14_six_digits, android.widget.Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.sync_cancel, null)
            .create()
        d.show(); showKeyboard(d, input)
    }

    private fun linkPc(activity: Activity, code: String) {
        SyncManager.linkPcAsync(activity, code) { res ->
            val msg = when (res) {
                200 -> R.string.pc_v14_ok
                404 -> R.string.pc_v14_unknown
                429 -> R.string.pc_v14_too_many
                else -> R.string.pc_v14_failed
            }
            if (res == 200) AlertDialog.Builder(activity).setTitle(R.string.pc_menu_title).setMessage(msg).setPositiveButton(android.R.string.ok, null).show()
            else android.widget.Toast.makeText(activity, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** A kód nagy, fix szélességű betűkkel, 4+4 tagolással – könnyen olvasható és begépelhető. */
    private fun showCode(activity: Activity, code: String) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, 0) }
        box.addView(TextView(activity).apply {
            text = code.substring(0, 4) + " " + code.substring(4)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 34f
            letterSpacing = 0.12f
            gravity = android.view.Gravity.CENTER
            setTextIsSelectable(true)
        })
        box.addView(TextView(activity).apply {
            setText(R.string.pc_code_message_v3)
            setPadding(0, pad / 2, 0, 0)
        })
        AlertDialog.Builder(activity)
            .setTitle(R.string.pc_code_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.pc_share_link) { _, _ ->
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, PC_LINK)
                }, activity.getString(R.string.pc_share_link)))
            }
            .show()
    }

    private fun showSitesDialog(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.sites_info) })
        val input = EditText(activity).apply {
            setHint(R.string.sites_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 5
            gravity = android.view.Gravity.TOP
            setText(ScheduleManager.getBlockedSites(activity).joinToString("\n"))
        }
        box.addView(input)
        AlertDialog.Builder(activity)
            .setTitle(R.string.sites_menu_title)
            .setView(box)
            .setPositiveButton(R.string.sync_save) { _, _ ->
                ScheduleManager.setBlockedSites(activity, ScheduleManager.parseSites(input.text.toString()))
                SyncManager.syncIfNeeded(activity)
            }
            .setNegativeButton(R.string.sync_cancel, null)
            .show()
    }

    private fun showSyncDialog(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.sync_info) })
        val status = TextView(activity).apply { text = SyncManager.statusText(activity); setPadding(0, pad / 2, 0, pad / 2) }
        box.addView(status)
        val input = EditText(activity).apply {
            setHint(R.string.sync_key_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        box.addView(input)
        addPasteButton(activity, box, input)
        val consent = android.widget.CheckBox(activity).apply {
            setText(R.string.sync_consent)
            isChecked = SyncManager.hasConsent(activity)
        }
        box.addView(consent)
        val syncDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.sync_dialog_title)
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setPositiveButton(R.string.sync_save) { _, _ -> try {
                val k = input.text.toString().trim()
                SyncManager.setConsent(activity, consent.isChecked)
                when {
                    !consent.isChecked -> android.widget.Toast.makeText(activity, R.string.sync_consent_needed, android.widget.Toast.LENGTH_LONG).show()
                    k.isNotEmpty() -> { SyncManager.setKey(activity, k); SyncManager.syncIfNeeded(activity) }
                    !SyncManager.hasKey(activity) -> SyncManager.registerAsync(activity) { ok ->
                        android.widget.Toast.makeText(activity, if (ok) R.string.sync_registered else R.string.sync_register_failed, android.widget.Toast.LENGTH_LONG).show()
                        if (ok) SyncManager.syncIfNeeded(activity)
                    }
                    else -> SyncManager.syncIfNeeded(activity)
                }
            } catch (e: Throwable) {
                android.widget.Toast.makeText(activity, "Hiba: " + e.javaClass.simpleName + " " + (e.message ?: ""), android.widget.Toast.LENGTH_LONG).show()
            } }
            .setNeutralButton(R.string.sync_clear) { _, _ ->
                SyncManager.deleteAccountAsync(activity) { ok ->
                    android.widget.Toast.makeText(activity, if (ok) R.string.sync_deleted else R.string.sync_delete_failed, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.sync_cancel, null)
            .create()
        syncDialog.show(); showKeyboard(syncDialog, input)
    }
}
