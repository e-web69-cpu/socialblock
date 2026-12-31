package com.example.socialblock

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * A Device Admin jogosultság önmagában nem tudja letiltani más appok indítását,
 * de megnehezíti (megerősítő dialógushoz köti) az app eltávolítását és
 * bizonyos rendszerbeállítások módosítását. Kombinálva az Accessibility
 * Service-szel ez egy plusz súrlódási réteg.
 */
class BlockDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
    }

    /** v1.13.1: a védelem kikapcsolása (az eltávolítás előtti lépés) tiltási időn kívül a szerveres fiókot is törli,
     *  így a számítógép azonnal felenged. Tiltási időben nem, különben ez lenne a kiskapu (ott a 24 órás életjel dönt). */
    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        if (ScheduleManager.isBlockingActiveNow(context) || Rules.anyActive(context)) return
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try { SyncManager.deleteAccountBlocking(app) } finally { pending.finish() }
        }.start()
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return context.getString(R.string.device_admin_disable_warning)
    }
}
