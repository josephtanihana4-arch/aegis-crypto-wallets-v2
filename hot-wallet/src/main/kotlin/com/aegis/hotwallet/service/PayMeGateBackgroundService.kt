package com.aegis.hotwallet.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.aegis.hotwallet.data.HotWalletRepository
import com.aegis.hotwallet.data.PaymentSqlDatabase
import com.aegis.hotwallet.data.PaymentSqlSummary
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
    val transportMode: String = "UNCONFIGURED", // "SQL_CLOUD_SERVICE", "DIRECT_LIVE_BACKGROUND", "UNCONFIGURED"
    val healthy: Boolean? = null,
    val methods: List<PayMeGatePaymentMethod> = emptyList(),
    val wallet: PayMeGateWalletConfig? = null,
    val pages: List<PayMeGateProductPage> = emptyList(),
    val orders: List<PayMeGateOrderRecord> = emptyList(),
    val sqlSummary: PaymentSqlSummary = PaymentSqlSummary(),
    val lastSyncEpochSec: Long = 0L,
    val lastError: String? = null
)

/**
 * Android Background Payment Service (zero Google Cloud dependencies).
 * Continuously synchronizes live PayMeGate payment methods, payout wallet config,
 * hosted BTC/SOL pages, and pending On-Ramp / Off-Ramp order statuses into the local
 * SQLite SQL database (PaymentSqlDatabase), routing through either the user's SQL Cloud
 * Payment Service or direct background PayMeGate authentication without ever asking
 * end users to enter an API key.
 */
class PayMeGateBackgroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null

    private lateinit var repo: HotWalletRepository
    private lateinit var sqlDb: PaymentSqlDatabase
    private val api = PayMeGateApi()

    override fun onCreate() {
        super.onCreate()
        repo = HotWalletRepository(applicationContext)
        sqlDb = PaymentSqlDatabase(applicationContext)
        emitSqlCache()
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

    private fun emitSqlCache() {
        val methods = sqlDb.listPaymentMethods()
        val orders = sqlDb.listOrders(40)
        val pages = sqlDb.listHostedPages()
        val summary = sqlDb.getSummary()
        _snapshot.value = _snapshot.value.copy(
            running = true,
            methods = methods.ifEmpty { _snapshot.value.methods },
            orders = orders.ifEmpty { _snapshot.value.orders },
            pages = pages.ifEmpty { _snapshot.value.pages },
            sqlSummary = summary
        )
    }

    private suspend fun runLiveSyncCycle(forceFetchMethods: Boolean) {
        val auth = repo.resolvePaymentAuth()
        if (!auth.isReady) {
            _snapshot.value = _snapshot.value.copy(
                running = true,
                transportMode = "UNCONFIGURED",
                healthy = null,
                sqlSummary = sqlDb.getSummary()
            )
            return
        }

        val modeLabel = if (auth.usesCloudService) "SQL_CLOUD_SERVICE" else "DIRECT_LIVE_BACKGROUND"
        var healthy = false
        var syncedMethodsCount = 0
        var refreshedOrders = 0
        var errMsg: String? = null

        try {
            healthy = runCatching { api.checkHealth(auth) }.getOrDefault(false)
            val methods = runCatching { api.listPaymentMethods(auth, forceFetchMethods) }.getOrElse {
                errMsg = it.message
                emptyList()
            }
            if (methods.isNotEmpty()) {
                sqlDb.replacePaymentMethods(methods)
                syncedMethodsCount = methods.size
            }

            val wallet = runCatching { api.getWalletConfig(auth) }.getOrNull()
            val pages = runCatching { api.listProductPages(auth) }.getOrNull()
            if (pages != null) {
                sqlDb.replaceHostedPages(pages)
            }

            // Refresh all non-terminal On-Ramp & Off-Ramp orders in background
            val pending = sqlDb.listPendingOrders(15)
            for (ord in pending) {
                runCatching {
                    api.getOrder(auth, ord.orderUUID, ord.targetAsset, ord.targetAddress)
                }.onSuccess { updated ->
                    sqlDb.upsertOrder(updated)
                    refreshedOrders += 1
                }
            }

            val nowSec = System.currentTimeMillis() / 1000L
            sqlDb.recordSync(
                healthOk = healthy,
                methodsCount = syncedMethodsCount,
                ordersRefreshed = refreshedOrders,
                mode = modeLabel,
                error = errMsg.orEmpty()
            )

            _snapshot.value = BackgroundPaymentSnapshot(
                running = true,
                transportMode = modeLabel,
                healthy = healthy,
                methods = sqlDb.listPaymentMethods(),
                wallet = wallet ?: _snapshot.value.wallet,
                pages = sqlDb.listHostedPages(),
                orders = sqlDb.listOrders(40),
                sqlSummary = sqlDb.getSummary(),
                lastSyncEpochSec = nowSec,
                lastError = errMsg
            )
        } catch (t: Throwable) {
            val msg = t.message ?: "Background payment sync failed"
            sqlDb.recordSync(false, syncedMethodsCount, refreshedOrders, modeLabel, msg)
            _snapshot.value = _snapshot.value.copy(
                running = true,
                transportMode = modeLabel,
                healthy = false,
                sqlSummary = sqlDb.getSummary(),
                lastError = msg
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
