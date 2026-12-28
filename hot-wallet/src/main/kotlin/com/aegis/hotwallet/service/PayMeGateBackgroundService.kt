package com.aegis.hotwallet.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.aegis.hotwallet.data.HotWalletRepository
import com.aegis.hotwallet.network.PayMeGateApi
import com.aegis.hotwallet.network.PayMeGateOrderRecord
import com.aegis.hotwallet.network.PayMeGatePaymentMethod
import com.aegis.hotwallet.network.PayMeGateProductPage
import com.aegis.hotwallet.network.PayMeGateWalletConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class BackgroundPaymentSnapshot(
    val running: Boolean = false,
    val healthy: Boolean? = null,
    val methods: List<PayMeGatePaymentMethod> = emptyList(),
    val wallet: PayMeGateWalletConfig? = null,
    val pages: List<PayMeGateProductPage> = emptyList(),
    val orders: List<PayMeGateOrderRecord> = emptyList(),
    val lastSyncEpochSec: Long = 0L,
    val lastError: String? = null
)

/**
 * Direct Android Background Payment Service for PayMeGate (https://api.paymegate.com).
 * Zero Cloud SQL, zero external backend, zero simulation, zero user API key prompt.
 * Automatically syncs all 20 live PayMeGate On-Ramp & Off-Ramp methods, payout wallets,
 * hosted pages, and pending order statuses in the background.
 */
class PayMeGateBackgroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null

    private lateinit var repo: HotWalletRepository
    private val api = PayMeGateApi()

    override fun onCreate() {
        super.onCreate()
        repo = HotWalletRepository(applicationContext)
        _snapshot.value = _snapshot.value.copy(
            running = true,
            orders = repo.getPayMeGateOrders()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val force = intent?.getBooleanExtra(EXTRA_FORCE_SYNC, false) == true
        if (syncJob == null || !syncJob!!.isActive) {
            syncJob = serviceScope.launch {
                while (isActive) {
                    runLiveSyncCycle(forceFetchMethods = false)
                    delay(SYNC_INTERVAL_MS)
                }
            }
        } else if (force) {
            serviceScope.launch {
                runLiveSyncCycle(forceFetchMethods = true)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        syncJob?.cancel()
        serviceScope.cancel()
        _snapshot.value = _snapshot.value.copy(running = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun runLiveSyncCycle(forceFetchMethods: Boolean) {
        val apiKey = repo.getBackgroundPayMeGateApiKey()
        val relayUrl = repo.getBackgroundPayMeGateRelayUrl()
        if (apiKey.isEmpty() && relayUrl.isEmpty()) {
            _snapshot.value = _snapshot.value.copy(
                running = true,
                healthy = null
            )
            return
        }

        val terminal = setOf("COMPLETED", "PAID", "SETTLED", "CANCELLED", "CANCELED", "EXPIRED", "FAILED", "REFUNDED")
        var errMsg: String? = null
        try {
            val healthy = runCatching { api.checkHealth(relayUrl) }.getOrDefault(false)
            val methods = runCatching { api.listPaymentMethods(apiKey, forceFetchMethods, relayUrl) }.getOrElse {
                errMsg = it.message
                _snapshot.value.methods
            }
            val wallet = runCatching { api.getWalletConfig(apiKey, relayUrl) }.getOrNull() ?: _snapshot.value.wallet
            val pages = runCatching { api.listProductPages(apiKey, relayUrl) }.getOrNull() ?: _snapshot.value.pages

            var orders = repo.getPayMeGateOrders()
            val pending = orders.filterNot { it.status.uppercase() in terminal }.take(10)
            for (ord in pending) {
                runCatching {
                    api.getOrder(apiKey, ord.orderUUID, ord.targetAsset, ord.targetAddress, relayUrl)
                }.onSuccess { updated ->
                    orders = repo.upsertPayMeGateOrder(updated)
                }
            }

            _snapshot.value = BackgroundPaymentSnapshot(
                running = true,
                healthy = healthy,
                methods = methods,
                wallet = wallet,
                pages = pages,
                orders = orders,
                lastSyncEpochSec = System.currentTimeMillis() / 1000L,
                lastError = errMsg
            )
        } catch (t: Throwable) {
            _snapshot.value = _snapshot.value.copy(
                running = true,
                healthy = false,
                lastError = t.message ?: "Background PayMeGate sync failed"
            )
        }
    }

    companion object {
        private const val SYNC_INTERVAL_MS = 30_000L
        private const val EXTRA_FORCE_SYNC = "force_sync"

        private val _snapshot = MutableStateFlow(BackgroundPaymentSnapshot())
        val snapshot: StateFlow<BackgroundPaymentSnapshot> = _snapshot.asStateFlow()

        fun startOrSync(context: Context, forceSync: Boolean = false) {
            runCatching {
                val intent = Intent(context.applicationContext, PayMeGateBackgroundService::class.java).apply {
                    putExtra(EXTRA_FORCE_SYNC, forceSync)
                }
                context.applicationContext.startService(intent)
            }
        }
    }
}
