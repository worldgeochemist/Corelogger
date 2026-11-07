package com.coremag.logger.billing

import android.content.Context
import androidx.activity.ComponentActivity
import ir.cafebazaar.poolakey.Connection
import ir.cafebazaar.poolakey.Payment
import ir.cafebazaar.poolakey.config.PaymentConfiguration
import ir.cafebazaar.poolakey.config.SecurityCheck
import ir.cafebazaar.poolakey.entity.PurchaseInfo
import ir.cafebazaar.poolakey.entity.PurchaseState
import ir.cafebazaar.poolakey.request.PurchaseRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.ceil
import kotlin.math.max

/** Product and plan defined in the Cafe Bazaar developer panel (In-app payments → Products). */
object Plan {
    const val SKU = "coremag_pro_bimonthly"   // 60-day subscription
    const val TRIAL_DAYS = 14
    const val PERIOD_DAYS = 60
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** RSA public key of com.coremag.logger, from Bazaar panel → In-app payments → Settings. */
    const val RSA_KEY =
        "MIHNMA0GCSqGSIb3DQEBAQUAA4G7ADCBtwKBrwCNCQ5DJVWiGXm58DfTXOydI6b+y3Cl5/KJR9MsFDWUes37wfLU5szOTwxupbgICKID5yCM0d56fMyfmuk+dmRTt9nQ68hcnlbyQubnlSVhFEQ5hBwJXHNPLDqSRe41G5y+JKvhJrxTZ9I0HVtODnj9u1F0vJA0QK/i+rCQWj6hx10RCw1NHDqo1zHLcR+gR0XDkW0yJHS1eEWo1MteSwPlHYyC/WoYAmS0tZT2JoECAwEAAQ=="
}

enum class AccessState { TRIAL, SUBSCRIBED, EXPIRED }

data class Access(val state: AccessState, val daysLeft: Int) {
    val allowed get() = state != AccessState.EXPIRED
    /** FeO calibration is a paid feature only: the free trial does not unlock it. */
    val feo get() = state == AccessState.SUBSCRIBED
}

/** Messages shown to the user; the UI translates them by key. */
enum class BillingEvent { NONE, NO_BAZAAR, CONNECT_FAILED, PURCHASE_OK, PURCHASE_CANCELED, PURCHASE_FAILED, RESTORED, NOT_FOUND }

/**
 * Free 14-day trial from first launch, then the 60-day Bazaar subscription.
 * Subscription status comes from the Bazaar app (Poolakey); the last confirmed status is cached
 * so the app keeps working offline in the field.
 */
class Billing(context: Context) {
    private val prefs = context.getSharedPreferences("coremag_access", Context.MODE_PRIVATE)
    private val payment = Payment(
        context = context.applicationContext,
        config = PaymentConfiguration(localSecurityCheck = SecurityCheck.Enable(rsaPublicKey = Plan.RSA_KEY))
    )
    private var connection: Connection? = null
    @Volatile private var connected = false

    private val _access = MutableStateFlow(Access(AccessState.TRIAL, Plan.TRIAL_DAYS))
    val access: StateFlow<Access> = _access
    private val _event = MutableStateFlow(BillingEvent.NONE)
    val event: StateFlow<BillingEvent> = _event
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    init {
        if (!prefs.contains("trial_start")) prefs.edit().putLong("trial_start", System.currentTimeMillis()).apply()
        recompute()
    }

    fun clearEvent() { _event.value = BillingEvent.NONE }

    /** Current time that cannot be moved backwards by changing the phone clock. */
    private fun now(): Long {
        val t = System.currentTimeMillis()
        val last = prefs.getLong("last_seen", 0L)
        val eff = max(t, last)
        if (eff > last) prefs.edit().putLong("last_seen", eff).apply()
        return eff
    }

    private fun recompute() {
        val n = now()
        val paidUntil = prefs.getLong("paid_until", 0L)
        val trialEnd = prefs.getLong("trial_start", n) + Plan.TRIAL_DAYS * Plan.DAY_MS
        _access.value = when {
            paidUntil > n -> Access(AccessState.SUBSCRIBED, days(paidUntil - n))
            trialEnd > n -> Access(AccessState.TRIAL, days(trialEnd - n))
            else -> Access(AccessState.EXPIRED, 0)
        }
    }

    private fun days(ms: Long) = ceil(ms.toDouble() / Plan.DAY_MS).toInt()

    private fun grant(p: PurchaseInfo) {
        val n = now()
        // Bazaar confirmed an active subscription: valid for its period, at least one more week offline.
        val until = max(p.purchaseTime + Plan.PERIOD_DAYS * Plan.DAY_MS, n + 7 * Plan.DAY_MS)
        prefs.edit().putLong("paid_until", until).apply()
        recompute()
    }

    private fun revoke() {
        prefs.edit().putLong("paid_until", 0L).apply()
        recompute()
    }

    fun connect() {
        if (connected) { refresh(); return }
        connection = payment.connect {
            connectionSucceed { connected = true; refresh() }
            connectionFailed { t ->
                connected = false
                _event.value = if (t.javaClass.simpleName.contains("NotFound", true)) BillingEvent.NO_BAZAAR else BillingEvent.CONNECT_FAILED
                recompute()
            }
            disconnected { connected = false }
        }
    }

    /** Ask Bazaar which subscriptions this user owns. */
    fun refresh(userAsked: Boolean = false) {
        if (!connected) { if (userAsked) connect(); recompute(); return }
        _busy.value = true
        payment.getSubscribedProducts {
            querySucceed { list ->
                _busy.value = false
                val sub = list.filter { it.productId == Plan.SKU && it.purchaseState == PurchaseState.PURCHASED }
                    .maxByOrNull { it.purchaseTime }
                if (sub != null) { grant(sub); if (userAsked) _event.value = BillingEvent.RESTORED }
                else { revoke(); if (userAsked) _event.value = BillingEvent.NOT_FOUND }
            }
            queryFailed { _busy.value = false; recompute(); if (userAsked) _event.value = BillingEvent.CONNECT_FAILED }
        }
    }

    fun subscribe(activity: ComponentActivity) {
        if (!connected) { connect(); _event.value = BillingEvent.CONNECT_FAILED; return }
        _busy.value = true
        payment.subscribeProduct(
            registry = activity.activityResultRegistry,
            request = PurchaseRequest(productId = Plan.SKU, payload = "coremag")
        ) {
            purchaseFlowBegan { }
            failedToBeginFlow { _busy.value = false; _event.value = BillingEvent.PURCHASE_FAILED }
            purchaseSucceed { p -> _busy.value = false; grant(p); _event.value = BillingEvent.PURCHASE_OK }
            purchaseCanceled { _busy.value = false; _event.value = BillingEvent.PURCHASE_CANCELED }
            purchaseFailed { _busy.value = false; _event.value = BillingEvent.PURCHASE_FAILED }
        }
    }

    fun disconnect() {
        connection?.disconnect(); connected = false
    }
}
