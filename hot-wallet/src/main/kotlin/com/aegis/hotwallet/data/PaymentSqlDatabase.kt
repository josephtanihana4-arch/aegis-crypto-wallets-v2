package com.aegis.hotwallet.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.aegis.hotwallet.network.PayMeGateOrderRecord
import com.aegis.hotwallet.network.PayMeGatePaymentMethod
import com.aegis.hotwallet.network.PayMeGateProductPage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PaymentSqlSummary(
    val methodsCount: Int = 0,
    val onRampOrdersCount: Int = 0,
    val offRampOrdersCount: Int = 0,
    val hostedPagesCount: Int = 0,
    val lastSyncEpochSec: Long = 0L,
    val lastSyncHealthy: Boolean = false
)

/**
 * On-device SQLite SQL database for the Aegis Background Payment Service.
 * Mirrors the SQL Cloud Payment Service schema (payment_methods, payment_orders,
 * hosted_pages, background_sync_log) so On-Ramp and Off-Ramp state stays durable offline
 * and syncs seamlessly in the background.
 */
class PaymentSqlDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    private val json = Json { ignoreUnknownKeys = true }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS payment_methods (
                method_key TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                minimum_amount TEXT NOT NULL,
                minimum_currency TEXT NOT NULL,
                fees TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'AVAILABLE',
                is_crypto INTEGER NOT NULL DEFAULT 0,
                synced_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS payment_orders (
                order_uuid TEXT PRIMARY KEY,
                flow_type TEXT NOT NULL DEFAULT 'ONRAMP',
                external_id TEXT NOT NULL DEFAULT '',
                amount TEXT NOT NULL,
                currency TEXT NOT NULL,
                status TEXT NOT NULL,
                provisioning_status TEXT NOT NULL DEFAULT '',
                checkout_url TEXT NOT NULL DEFAULT '',
                direct_payment_link TEXT NOT NULL DEFAULT '',
                payment_methods_json TEXT NOT NULL DEFAULT '[]',
                description TEXT NOT NULL DEFAULT '',
                fee_percent TEXT NOT NULL DEFAULT '',
                platform_fee_amount TEXT NOT NULL DEFAULT '',
                net_amount TEXT NOT NULL DEFAULT '',
                transaction_ref TEXT NOT NULL DEFAULT '',
                customer_email TEXT NOT NULL DEFAULT '',
                target_asset TEXT NOT NULL DEFAULT '',
                target_address TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL DEFAULT '',
                expires_at TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hosted_pages (
                product_uuid TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                checkout_url TEXT NOT NULL DEFAULT '',
                active INTEGER NOT NULL DEFAULT 1,
                allow_price_override INTEGER NOT NULL DEFAULT 1,
                amount TEXT NOT NULL,
                currency TEXT NOT NULL,
                payment_methods_json TEXT NOT NULL DEFAULT '[]',
                accepted_networks TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL DEFAULT '',
                updated_at TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS background_sync_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                synced_at INTEGER NOT NULL,
                health_ok INTEGER NOT NULL DEFAULT 0,
                methods_count INTEGER NOT NULL DEFAULT 0,
                orders_refreshed INTEGER NOT NULL DEFAULT 0,
                mode TEXT NOT NULL DEFAULT '',
                error_message TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_orders_updated ON payment_orders(updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    @Synchronized
    fun replacePaymentMethods(methods: List<PayMeGatePaymentMethod>) {
        if (methods.isEmpty()) return
        val now = System.currentTimeMillis() / 1000L
        val db = writableDatabase
        db.beginTransaction()
        try {
            methods.forEach { m ->
                val cv = ContentValues().apply {
                    put("method_key", m.key)
                    put("display_name", m.displayName)
                    put("minimum_amount", m.minimumAmount)
                    put("minimum_currency", m.minimumCurrency)
                    put("fees", m.fees)
                    put("status", m.status)
                    put("is_crypto", if (m.isCrypto) 1 else 0)
                    put("synced_at", now)
                }
                db.insertWithOnConflict("payment_methods", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun listPaymentMethods(): List<PayMeGatePaymentMethod> {
        val out = mutableListOf<PayMeGatePaymentMethod>()
        readableDatabase.rawQuery(
            "SELECT method_key, display_name, minimum_amount, minimum_currency, fees, status FROM payment_methods ORDER BY is_crypto DESC, method_key ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += PayMeGatePaymentMethod(
                    key = c.getString(0),
                    displayName = c.getString(1),
                    minimumAmount = c.getString(2),
                    minimumCurrency = c.getString(3),
                    fees = c.getString(4),
                    status = c.getString(5)
                )
            }
        }
        return out
    }

    @Synchronized
    fun upsertOrder(order: PayMeGateOrderRecord, explicitFlowType: String? = null): List<PayMeGateOrderRecord> {
        val now = System.currentTimeMillis() / 1000L
        val flowType = explicitFlowType?.uppercase()?.takeIf { it == "ONRAMP" || it == "OFFRAMP" }
            ?: if (order.description.contains("Sell", ignoreCase = true) || order.description.contains("Off-Ramp", ignoreCase = true)) {
                "OFFRAMP"
            } else {
                "ONRAMP"
            }
        val cv = ContentValues().apply {
            put("order_uuid", order.orderUUID)
            put("flow_type", flowType)
            put("external_id", order.externalId)
            put("amount", order.amount)
            put("currency", order.currency)
            put("status", order.status)
            put("provisioning_status", order.provisioningStatus)
            put("checkout_url", order.checkoutUrl)
            put("direct_payment_link", order.directPaymentLink)
            put("payment_methods_json", json.encodeToString(order.paymentMethodsKeys))
            put("description", order.description)
            put("fee_percent", order.feePercent)
            put("platform_fee_amount", order.platformFeeAmount)
            put("net_amount", order.netAmount)
            put("transaction_ref", order.transactionRef)
            put("customer_email", order.customerEmail)
            put("target_asset", order.targetAsset)
            put("target_address", order.targetAddress)
            put("created_at", order.createdAt)
            put("expires_at", order.expiresAt)
            put("updated_at", now)
        }
        writableDatabase.insertWithOnConflict("payment_orders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return listOrders(40)
    }

    @Synchronized
    fun listOrders(limit: Int = 40): List<PayMeGateOrderRecord> {
        val out = mutableListOf<PayMeGateOrderRecord>()
        readableDatabase.rawQuery(
            """
            SELECT order_uuid, external_id, amount, currency, status, provisioning_status,
                   checkout_url, direct_payment_link, payment_methods_json, description,
                   fee_percent, platform_fee_amount, net_amount, transaction_ref,
                   customer_email, target_asset, target_address, created_at, expires_at
            FROM payment_orders
            ORDER BY updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.coerceIn(1, 100).toString())
        ).use { c ->
            while (c.moveToNext()) {
                val keys = runCatching {
                    json.decodeFromString<List<String>>(c.getString(8))
                }.getOrDefault(emptyList())
                out += PayMeGateOrderRecord(
                    orderUUID = c.getString(0),
                    externalId = c.getString(1),
                    amount = c.getString(2),
                    currency = c.getString(3),
                    status = c.getString(4),
                    provisioningStatus = c.getString(5),
                    checkoutUrl = c.getString(6),
                    directPaymentLink = c.getString(7),
                    paymentMethodsKeys = keys,
                    description = c.getString(9),
                    feePercent = c.getString(10),
                    platformFeeAmount = c.getString(11),
                    netAmount = c.getString(12),
                    transactionRef = c.getString(13),
                    customerEmail = c.getString(14),
                    targetAsset = c.getString(15),
                    targetAddress = c.getString(16),
                    createdAt = c.getString(17),
                    expiresAt = c.getString(18)
                )
            }
        }
        return out
    }

    @Synchronized
    fun listPendingOrders(limit: Int = 15): List<PayMeGateOrderRecord> {
        val terminal = setOf("COMPLETED", "PAID", "SETTLED", "CANCELLED", "CANCELED", "EXPIRED", "FAILED", "REFUNDED")
        return listOrders(50).filterNot { it.status.uppercase() in terminal }.take(limit)
    }

    @Synchronized
    fun replaceHostedPages(pages: List<PayMeGateProductPage>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("hosted_pages", null, null)
            pages.forEach { p ->
                val cv = ContentValues().apply {
                    put("product_uuid", p.productUUID)
                    put("name", p.name)
                    put("description", p.description)
                    put("checkout_url", p.checkoutUrl)
                    put("active", if (p.active) 1 else 0)
                    put("allow_price_override", if (p.allowPriceOverride) 1 else 0)
                    put("amount", p.amount)
                    put("currency", p.currency)
                    put("payment_methods_json", json.encodeToString(p.paymentMethodsKeys))
                    put("accepted_networks", p.acceptedNetworks)
                    put("created_at", p.createdAt)
                    put("updated_at", p.updatedAt)
                }
                db.insertWithOnConflict("hosted_pages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun listHostedPages(): List<PayMeGateProductPage> {
        val out = mutableListOf<PayMeGateProductPage>()
        readableDatabase.rawQuery(
            """
            SELECT product_uuid, name, description, checkout_url, active, allow_price_override,
                   amount, currency, payment_methods_json, accepted_networks, created_at, updated_at
            FROM hosted_pages
            ORDER BY updated_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val keys = runCatching {
                    json.decodeFromString<List<String>>(c.getString(8))
                }.getOrDefault(emptyList())
                out += PayMeGateProductPage(
                    productUUID = c.getString(0),
                    name = c.getString(1),
                    description = c.getString(2),
                    checkoutUrl = c.getString(3),
                    active = c.getInt(4) != 0,
                    allowPriceOverride = c.getInt(5) != 0,
                    amount = c.getString(6),
                    currency = c.getString(7),
                    paymentMethodsKeys = keys,
                    acceptedNetworks = c.getString(9),
                    createdAt = c.getString(10),
                    updatedAt = c.getString(11)
                )
            }
        }
        return out
    }

    @Synchronized
    fun recordSync(healthOk: Boolean, methodsCount: Int, ordersRefreshed: Int, mode: String, error: String) {
        val cv = ContentValues().apply {
            put("synced_at", System.currentTimeMillis() / 1000L)
            put("health_ok", if (healthOk) 1 else 0)
            put("methods_count", methodsCount)
            put("orders_refreshed", ordersRefreshed)
            put("mode", mode)
            put("error_message", error.take(240))
        }
        writableDatabase.insert("background_sync_log", null, cv)
        writableDatabase.execSQL(
            "DELETE FROM background_sync_log WHERE id NOT IN (SELECT id FROM background_sync_log ORDER BY id DESC LIMIT 50)"
        )
    }

    @Synchronized
    fun getSummary(): PaymentSqlSummary {
        val db = readableDatabase
        fun countQuery(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        var lastSync = 0L
        var lastHealthy = false
        db.rawQuery("SELECT synced_at, health_ok FROM background_sync_log ORDER BY id DESC LIMIT 1", null).use { c ->
            if (c.moveToFirst()) {
                lastSync = c.getLong(0)
                lastHealthy = c.getInt(1) != 0
            }
        }
        return PaymentSqlSummary(
            methodsCount = countQuery("SELECT COUNT(*) FROM payment_methods"),
            onRampOrdersCount = countQuery("SELECT COUNT(*) FROM payment_orders WHERE flow_type = 'ONRAMP'"),
            offRampOrdersCount = countQuery("SELECT COUNT(*) FROM payment_orders WHERE flow_type = 'OFFRAMP'"),
            hostedPagesCount = countQuery("SELECT COUNT(*) FROM hosted_pages"),
            lastSyncEpochSec = lastSync,
            lastSyncHealthy = lastHealthy
        )
    }

    companion object {
        private const val DB_NAME = "aegis_payment_service.db"
        private const val DB_VERSION = 1
    }
}
