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
        popup.menu.add(0, items.size, items.size, R.string.sync_menu_title)
        popup.menu.add(0, items.size + 1, items.size + 1, R.string.sites_menu_title)
        popup.menu.add(0, items.size + 2, items.size + 2, R.string.pc_menu_title)
        popup.menu.add(0, items.size + 3, items.size + 3, R.string.website_menu_title)
        popup.setOnMenuItemClickListener { item ->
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

    private fun showPcDialog(activity: Activity) {
        if (SyncManager.isV2(activity)) { showPcDialogV2(activity); return }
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
     * v1.13: egylépéses párosítás. A „Gép összekötése” gomb linket küld; a gépen megnyitva olyan telepítő
     * töltődik le, amelybe a kód már bele van írva. A „Csak kód” a régi, begépeléses út (weboldalas letöltéshez).
     */
    private fun showPcDialogV2(activity: Activity) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(activity).apply { setText(R.string.pc_steps_v3) })
        AlertDialog.Builder(activity)
            .setTitle(R.string.pc_menu_title)
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setPositiveButton(R.string.pc_connect) { _, _ ->
                SyncManager.requestPairCode(activity) { code ->
                    if (code == null) {
                        android.widget.Toast.makeText(activity, R.string.pc_code_failed, android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        val link = SyncManager.installerLink(code)
                        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.pc_link_subject))
                            putExtra(Intent.EXTRA_TEXT, activity.getString(R.string.pc_link_text, link))
                        }, activity.getString(R.string.pc_connect)))
                    }
                }
            }
            .setNeutralButton(R.string.pc_code_only) { _, _ ->
                SyncManager.requestPairCode(activity) { code ->
                    if (code == null) {
                        android.widget.Toast.makeText(activity, R.string.pc_code_failed, android.widget.Toast.LENGTH_LONG).show()
                    } else showCode(activity, code)
                }
            }
            .setNegativeButton(R.string.sync_cancel, null)
            .show()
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
