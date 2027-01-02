package `in`.brokerbuddy.app

import android.content.Context
import android.util.Base64
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore

object SyncSecrets {
    private const val ALIAS = "broker_buddy_sync_token_key"
    private const val PREFS = "broker_sync_secure"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    fun saveToken(context: Context, token: String) {
        if (token.isBlank()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun readToken(context: Context): String {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val iv = Base64.decode(prefs.getString("iv", "").orEmpty(), Base64.NO_WRAP)
            val ciphertext = Base64.decode(prefs.getString("ciphertext", "").orEmpty(), Base64.NO_WRAP)
            if (iv.isEmpty() || ciphertext.isEmpty()) return ""
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }
}

object BrokerSyncScheduler {
    fun schedule(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = PeriodicWorkRequestBuilder<BrokerSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("broker-buddy-periodic-sync", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun runNow(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<BrokerSyncWorker>().setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniqueWork("broker-buddy-sync-now", ExistingWorkPolicy.KEEP, request)
    }
}

class BrokerSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS).build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences("broker_sync", Context.MODE_PRIVATE)
        val baseUrl = prefs.getString("server_url", "").orEmpty().trim().trimEnd('/')
        val token = SyncSecrets.readToken(applicationContext)
        if (baseUrl.isBlank() || token.isBlank()) return@withContext Result.success()
        if (!baseUrl.startsWith("https://", true)) return@withContext Result.failure()
        val deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_id", it).apply()
        }
        val db = BrokerDb.get(applicationContext)
        val business = db.businessDao()
        val dao = db.dao()
        try {
            val pending = business.pendingSyncEvents()
            if (pending.isNotEmpty()) {
                val events = JSONArray()
                pending.forEach { row ->
                    events.put(JSONObject()
                        .put("id", row.id)
                        .put("entity_type", row.entityType)
                        .put("entity_id", row.entityId)
                        .put("operation", row.operation)
                        .put("base_version", row.baseVersion)
                        .put("payload", JSONObject(row.payloadJson)))
                }
                val requestBody = JSONObject().put("device_id", deviceId).put("events", events).toString().toRequestBody(jsonType)
                val request = Request.Builder().url("$baseUrl/v1/sync/push").header("Authorization", "Bearer $token").post(requestBody).build()
                val responseText = client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Sync push HTTP ${response.code}")
                    response.body?.string() ?: throw IOException("Empty sync push response")
                }
                val response = JSONObject(responseText)
                val accepted = response.optJSONArray("accepted") ?: JSONArray()
                for (i in 0 until accepted.length()) {
                    val item = accepted.getJSONObject(i)
                    val eventId = item.optString("id")
                    business.deleteSyncEvent(eventId)
                    val row = pending.firstOrNull { it.id == eventId }
                    if (row != null) business.saveSyncState(SyncStateEntity("serverVersion:${row.entityType}:${row.entityId}", item.optLong("version").toString()))
                }
                val conflicts = response.optJSONArray("conflicts") ?: JSONArray()
                if (conflicts.length() > 0) business.saveSyncState(SyncStateEntity("conflicts", conflicts.toString()))
                val rejected = response.optJSONArray("rejected") ?: JSONArray()
                if (rejected.length() > 0) business.saveSyncState(SyncStateEntity("rejected", rejected.toString()))
            }

            for (message in business.pendingWhatsAppMessages()) {
                if (!message.optInRecorded) {
                    business.updateWhatsAppMessageStatus(message.id, "BLOCKED", "", "Customer opt-in is not recorded", System.currentTimeMillis())
                    continue
                }
                val parameterArray = JSONArray(message.parametersJson)
                val parameters = JSONArray()
                for (i in 0 until parameterArray.length()) parameters.put(JSONObject().put("type", "text").put("text", parameterArray.optString(i)))
                val body = JSONObject().put("recipient", message.recipientPhone).put("template_name", message.templateName)
                    .put("language_code", message.languageCode).put("parameters", parameters).put("opt_in_recorded", message.optInRecorded)
                    .put("message_id", message.id).toString().toRequestBody(jsonType)
                val send = Request.Builder().url("$baseUrl/v1/whatsapp/send").header("Authorization", "Bearer $token").post(body).build()
                val sent = client.newCall(send).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        business.updateWhatsAppMessageStatus(message.id, "FAILED", "", raw.ifBlank { "Meta send failed: " + response.code }, System.currentTimeMillis())
                        null
                    } else JSONObject(raw)
                }
                if (sent != null) business.updateWhatsAppMessageStatus(message.id, "SENT", sent.optString("provider_message_id"), "", System.currentTimeMillis())
            }

            val cursor = business.getSyncState("pull_cursor")?.value?.toLongOrNull() ?: 0L
            val pull = Request.Builder().url("$baseUrl/v1/sync/pull?cursor=$cursor&limit=200").header("Authorization", "Bearer $token").get().build()
            val pullText = client.newCall(pull).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Sync pull HTTP ${response.code}")
                response.body?.string() ?: throw IOException("Empty sync pull response")
            }
            val pulled = JSONObject(pullText)
            val remoteEvents = pulled.optJSONArray("events") ?: JSONArray()
            business.saveSyncState(SyncStateEntity("applying_remote", "1"))
            try {
                for (i in 0 until remoteEvents.length()) {
                    val event = remoteEvents.getJSONObject(i)
                    if (event.optString("device_id") == deviceId) continue
                    applyRemoteEvent(event, dao, business)
                }
            } finally {
                business.saveSyncState(SyncStateEntity("applying_remote", "0"))
            }
            business.saveSyncState(SyncStateEntity("pull_cursor", pulled.optLong("cursor", cursor).toString()))
            business.saveSyncState(SyncStateEntity("last_sync_success", System.currentTimeMillis().toString()))
            business.saveSyncState(SyncStateEntity("last_sync_error", ""))
            Result.success()
        } catch (error: IOException) {
            Result.retry()
        } catch (error: Exception) {
            business.saveSyncState(SyncStateEntity("last_sync_error", error.message ?: "Unknown sync error"))
            Result.retry()
        }
    }

    private suspend fun applyRemoteEvent(event: JSONObject, dao: BrokerDao, business: BusinessDao) {
        val type = event.optString("entity_type")
        val operation = event.optString("operation")
        val payload = event.optJSONObject("payload") ?: JSONObject()
        val id = event.optString("entity_id")
        if (operation == "DELETE") {
            when (type) {
                "order" -> dao.deleteOrderRemote(id.toLongOrNull() ?: return)
                "payment" -> dao.deletePaymentRemote(id.toLongOrNull() ?: return)
            }
            return
        }
        when (type) {
            "order" -> dao.upsertOrderRemote(OrderEntity(
                id = payload.optLong("id"), orderDate = payload.optString("orderDate"),
                customer = payload.optString("customer"), grain = payload.optString("grain"),
                brandMill = payload.optString("brandMill"), bags = payload.optInt("bags"),
                bagKg = payload.optDouble("bagKg", 30.0), ratePerKg = payload.optDouble("ratePerKg"),
                deliveryStatus = payload.optString("deliveryStatus", "Pending"), notes = payload.optString("notes"),
                lastUpdated = payload.optString("lastUpdated"), millName = payload.optString("millName"),
                brandName = payload.optString("brandName"), brandDetails = payload.optString("brandDetails")
            ))
            "payment" -> dao.upsertPaymentRemote(PaymentEntity(
                id = payload.optLong("id"), orderId = payload.optLong("orderId"),
                partyType = payload.optString("partyType"), partyName = payload.optString("partyName"),
                amount = payload.optDouble("amount"), paymentDate = payload.optString("paymentDate"),
                method = payload.optString("method"), note = payload.optString("note"),
                proofUri = payload.optString("proofUri"), lastUpdated = payload.optString("lastUpdated")
            ))
            "dispatch" -> {
                val dispatchId = payload.optLong("id")
                dao.upsertTruckDispatchRemote(TruckDispatchEntity(
                    id = dispatchId, truckPlate = payload.optString("truckPlate"),
                    driverPhone = payload.optString("driverPhone"), orderIds = payload.optString("orderIds", "[]"),
                    dispatchDate = payload.optString("dispatchDate"), lastUpdated = payload.optString("lastUpdated")
                ))
                val orderId = payload.optLong("orderId")
                val bags = payload.optInt("bags")
                if (dispatchId > 0 && orderId > 0 && bags > 0) business.saveDispatchAllocations(listOf(DispatchAllocationEntity(dispatchId, orderId, bags)))
            }
            "party" -> business.saveParty(BusinessPartyEntity(
                id = payload.optString("id"), name = payload.optString("name"), kind = payload.optString("kind"),
                phone = payload.optString("phone"), address = payload.optString("address"), gstin = payload.optString("gstin"),
                tags = payload.optString("tags"), paymentTermsDays = payload.optInt("paymentTermsDays"),
                creditLimitPaise = if (payload.isNull("creditLimitPaise")) null else payload.optLong("creditLimitPaise"),
                openingBalancePaise = payload.optLong("openingBalancePaise"), archived = payload.optBoolean("archived"),
                createdAt = payload.optLong("createdAt"), updatedAt = payload.optLong("updatedAt")
            ))
            "purchase_invoice" -> business.savePurchaseInvoice(PurchaseInvoiceEntity(
                id = payload.optString("id"), millName = payload.optString("millName"), orderId = payload.optLong("orderId").takeIf { it > 0 },
                invoiceNumber = payload.optString("invoiceNumber"), invoiceDate = payload.optString("invoiceDate"), dueDate = payload.optString("dueDate"),
                grain = payload.optString("grain"), brand = payload.optString("brand"), bags = payload.optInt("bags"),
                bagWeightKg = payload.optDouble("bagWeightKg", 30.0), ratePerKgPaise = payload.optLong("ratePerKgPaise"),
                amountPaise = payload.optLong("amountPaise"), notes = payload.optString("notes"), createdAt = payload.optLong("createdAt")
            ))
            "expense" -> business.saveExpense(BusinessExpenseEntity(
                id = payload.optString("id"), expenseDate = payload.optString("expenseDate"), category = payload.optString("category"),
                amountPaise = payload.optLong("amountPaise"), orderId = payload.optLong("orderId").takeIf { it > 0 },
                paidTo = payload.optString("paidTo"), paymentMethod = payload.optString("paymentMethod"),
                reference = payload.optString("reference"), note = payload.optString("note"), createdAt = payload.optLong("createdAt")
            ))
            "vehicle" -> business.saveVehicle(VehicleProfileEntity(
                id = payload.optString("id"), registration = payload.optString("registration"), vehicleType = payload.optString("vehicleType"),
                legalPayloadKg = payload.optDouble("legalPayloadKg"), driverName = payload.optString("driverName"),
                driverPhone = payload.optString("driverPhone"), usualFreightPaise = payload.optLong("usualFreightPaise"),
                active = payload.optBoolean("active", true), createdAt = payload.optLong("createdAt"), updatedAt = payload.optLong("updatedAt")
            ))
            "mill_rate" -> business.saveMillQuote(MillRateQuoteEntity(
                id = payload.optString("id"), millName = payload.optString("millName"), grain = payload.optString("grain"),
                brand = payload.optString("brand"), ratePaisePerKg = payload.optLong("ratePaisePerKg"),
                quotedOn = payload.optString("quotedOn"), validUntil = payload.optString("validUntil"),
                stockAvailable = if (payload.isNull("stockAvailable")) null else payload.optBoolean("stockAvailable"),
                minimumBags = payload.optInt("minimumBags").takeIf { it > 0 }, note = payload.optString("note")
            ))
            "brokerage" -> business.saveBrokerageRecord(BrokerageRecordEntity(
                id=payload.optString("id"), orderId=payload.optLong("orderId"), basis=payload.optString("basis"),
                rate=payload.optLong("rate"), amountPaise=payload.optLong("amountPaise"), status=payload.optString("status"),
                earnedDate=payload.optString("earnedDate"), note=payload.optString("note"), createdAt=payload.optLong("createdAt")
            ))
            "ledger" -> business.saveLedgerEntry(BusinessLedgerEntryEntity(
                id=payload.optString("id"), partyId=payload.optString("partyId"), partyName=payload.optString("partyName"),
                partyKind=payload.optString("partyKind"), entryDate=payload.optString("entryDate"), direction=payload.optString("direction"),
                amountPaise=payload.optLong("amountPaise"), category=payload.optString("category"), orderId=payload.optLong("orderId").takeIf { it > 0 },
                reference=payload.optString("reference"), note=payload.optString("note"), createdAt=payload.optLong("createdAt")
            ))
            "receipt_allocation" -> business.saveReceiptAllocations(listOf(ReceiptAllocationEntity(
                id=payload.optString("id"), paymentId=payload.optLong("paymentId"), orderId=payload.optLong("orderId"),
                amountPaise=payload.optLong("amountPaise"), createdAt=payload.optLong("createdAt")
            )))
            "delivery" -> business.saveDeliveryConfirmation(DeliveryConfirmationEntity(
                id=payload.optString("id"), orderId=payload.optLong("orderId"), receivedBy=payload.optString("receivedBy"),
                deliveredDate=payload.optString("deliveredDate"), bagsReceived=payload.optInt("bagsReceived"),
                bagsShort=payload.optInt("bagsShort"), bagsDamaged=payload.optInt("bagsDamaged"), note=payload.optString("note"),
                createdAt=payload.optLong("createdAt")
            ))
            "whatsapp_message" -> business.saveWhatsAppMessage(WhatsAppOutboxEntity(
                id=payload.optString("id"), recipientPhone=payload.optString("recipientPhone"), templateName=payload.optString("templateName"),
                languageCode=payload.optString("languageCode"), parametersJson=payload.optString("parametersJson","[]"),
                optInRecorded=payload.optBoolean("optInRecorded"), status=payload.optString("status","QUEUED"),
                providerMessageId=payload.optString("providerMessageId"), lastError=payload.optString("lastError"),
                createdAt=payload.optLong("createdAt"), updatedAt=payload.optLong("updatedAt")
            ))
            "whatsapp_status" -> business.updateWhatsAppStatusByProviderId(payload.optString("provider_message_id"),payload.optString("status"),payload.optString("error"),System.currentTimeMillis())
        }
    }
}
