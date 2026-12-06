package com.example.socialblock

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.TelecomManager

/**
 * v1.13: tilthatatlan kivétellista. Ezek az appok a tiltási idősávban is mindig elérhetők:
 * telefon és segélyhívás, banki azonosítás, térkép és navigáció.
 * A felhasználó nem tudja bejelölni őket, és ha korábban be voltak jelölve, a tiltó szolgáltatás akkor sem tiltja.
 */
object NeverBlock {

    /** Telefon, hívás, segélyhívás (rendszer- és gyártói appok). */
    private val PHONE = setOf(
        "com.android.phone", "com.android.server.telecom", "com.android.dialer",
        "com.google.android.dialer", "com.samsung.android.dialer", "com.samsung.android.incallui",
        "com.android.incallui", "com.android.emergency", "com.google.android.apps.safetyhub",
        "com.samsung.android.emergency", "com.sec.android.emergencylauncher",
        "com.android.contacts", "com.google.android.contacts",
        "com.samsung.android.app.contacts", "com.oneplus.dialer", "com.huawei.contacts",
        "com.asus.contacts", "com.motorola.dialer", "com.sonymobile.android.dialer"
    )

    /** Magyar és nemzetközi banki, fizetési és azonosító appok. */
    private val BANK = setOf(
        "hu.otpbank.mobile", "hu.otpbank.otpsmartbank", "hu.otpbank.otpsmartbank.prod",
        "hu.khb", "hu.khbank.mobilbank", "com.kh.mobilbank", "com.kh.mobilebank",
        "hu.mkb.mobilbank", "hu.mbhbank.mobilbank", "hu.budapestbank.mobilbank",
        "at.erstebank.george", "hu.erstebank.george", "com.erstegroup.george.hu",
        "hu.raiffeisen.mobilbank", "hu.raiffeisen.myraiffeisen", "at.rbi.mobilebanking.hu",
        "hu.cib.mobilbank", "hu.cib.mobile", "eu.unicreditgroup.hu.mobilbank",
        "hu.granitbank.mobilbank", "hu.magnetbank.mobilbank", "hu.takarekbank.mobilbank",
        "com.revolut.revolut", "com.transferwise.android", "com.paypal.android.p2pmobile",
        "com.google.android.apps.walletnfcrel", "hu.gov.ugyfelkapu", "hu.dap.mobil", "hu.gov.dap"
    )

    /** Térkép, navigáció. */
    private val MAPS = setOf(
        "com.google.android.apps.maps", "com.waze", "com.here.app.maps",
        "net.osmand", "net.osmand.plus", "com.sygic.aura", "com.mapswithme.maps.pro",
        "app.organicmaps", "com.huawei.maps.app"
    )

    private val FIXED = PHONE + BANK + MAPS

    @Volatile private var dynamicCache: Set<String>? = null

    /** A készülék alapértelmezett tárcsázója és minden app, amely hívást tud kezdeményezni (tárcsázó). */
    private fun dynamic(ctx: Context): Set<String> {
        dynamicCache?.let { return it }
        val out = mutableSetOf<String>()
        try {
            (ctx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage?.let { out += it }
        } catch (_: Throwable) {}
        try {
            ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")), 0)
                .forEach { out += it.activityInfo.packageName }
        } catch (_: Throwable) {}
        dynamicCache = out
        return out
    }

    fun isNeverBlocked(ctx: Context, pkg: String): Boolean = pkg in FIXED || pkg in dynamic(ctx)

    fun all(ctx: Context): Set<String> = FIXED + dynamic(ctx)

    /** Banki appok felismerése név alapján is (a pontos csomagnév bankonként eltérhet). */
    fun looksLikeBank(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("mobilbank") || p.contains("otpbank") || p.contains("smartbank") ||
            p.contains(".george") || p.contains("banking")
    }

    fun isProtected(ctx: Context, pkg: String): Boolean = isNeverBlocked(ctx, pkg) || looksLikeBank(pkg)
}
