package `in`.brokerbuddy.app

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BusinessDao {
    @Query("SELECT * FROM business_parties WHERE archived = 0 ORDER BY name COLLATE NOCASE")
    fun observeParties(): Flow<List<BusinessPartyEntity>>
    @Query("SELECT * FROM business_parties WHERE id = :id LIMIT 1")
    suspend fun getParty(id: String): BusinessPartyEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveParty(row: BusinessPartyEntity)

    @Query("SELECT * FROM business_ledger_entries ORDER BY entryDate DESC, createdAt DESC")
    fun observeLedgerEntries(): Flow<List<BusinessLedgerEntryEntity>>
    @Query("SELECT * FROM business_ledger_entries WHERE partyId = :partyId ORDER BY entryDate, createdAt")
    fun observePartyLedger(partyId: String): Flow<List<BusinessLedgerEntryEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveLedgerEntry(row: BusinessLedgerEntryEntity)

    @Query("SELECT * FROM purchase_invoices ORDER BY invoiceDate DESC, createdAt DESC")
    fun observePurchaseInvoices(): Flow<List<PurchaseInvoiceEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun savePurchaseInvoice(row: PurchaseInvoiceEntity)

    @Query("SELECT * FROM brokerage_records ORDER BY earnedDate DESC, createdAt DESC") fun observeBrokerageRecords(): Flow<List<BrokerageRecordEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveBrokerageRecord(row: BrokerageRecordEntity)

    @Query("SELECT * FROM business_expenses ORDER BY expenseDate DESC, createdAt DESC")
    fun observeExpenses(): Flow<List<BusinessExpenseEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveExpense(row: BusinessExpenseEntity)

    @Query("SELECT * FROM vehicle_profiles WHERE active = 1 ORDER BY registration")
    fun observeVehicles(): Flow<List<VehicleProfileEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveVehicle(row: VehicleProfileEntity)

    @Query("SELECT * FROM dispatch_allocations WHERE dispatchId = :dispatchId")
    suspend fun allocationsForDispatch(dispatchId: Long): List<DispatchAllocationEntity>
    @Query("SELECT COALESCE(SUM(bags), 0) FROM dispatch_allocations WHERE orderId = :orderId")
    suspend fun dispatchedBags(orderId: Long): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDispatchAllocations(rows: List<DispatchAllocationEntity>)

    @Query("SELECT * FROM delivery_confirmations ORDER BY deliveredDate DESC")
    fun observeDeliveryConfirmations(): Flow<List<DeliveryConfirmationEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDeliveryConfirmation(row: DeliveryConfirmationEntity)

    @Query("SELECT * FROM receipt_allocations ORDER BY createdAt DESC") fun observeReceiptAllocations(): Flow<List<ReceiptAllocationEntity>>
    @Query("SELECT * FROM receipt_allocations WHERE paymentId = :paymentId")
    suspend fun allocationsForReceipt(paymentId: Long): List<ReceiptAllocationEntity>
    @Query("SELECT COALESCE(SUM(amountPaise), 0) FROM receipt_allocations WHERE orderId = :orderId")
    suspend fun allocatedToOrder(orderId: Long): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveReceiptAllocations(rows: List<ReceiptAllocationEntity>)

    @Query("SELECT * FROM mill_rate_quotes ORDER BY quotedOn DESC")
    fun observeMillQuotes(): Flow<List<MillRateQuoteEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveMillQuote(row: MillRateQuoteEntity)

    @Query("SELECT * FROM audit_events ORDER BY occurredAt DESC LIMIT 500")
    fun observeAuditEvents(): Flow<List<AuditEventEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveAuditEvent(row: AuditEventEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveSyncEvent(row: SyncOutboxEntity)

    @Query("SELECT * FROM whatsapp_outbox ORDER BY createdAt DESC")
    fun observeWhatsAppOutbox(): Flow<List<WhatsAppOutboxEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveWhatsAppMessage(row: WhatsAppOutboxEntity)
    @Query("SELECT * FROM whatsapp_outbox WHERE status = 'QUEUED' ORDER BY createdAt LIMIT 50") suspend fun pendingWhatsAppMessages(): List<WhatsAppOutboxEntity>
    @Query("UPDATE whatsapp_outbox SET status=:status, providerMessageId=:providerId, lastError=:error, updatedAt=:updatedAt WHERE id=:id") suspend fun updateWhatsAppMessageStatus(id: String, status: String, providerId: String, error: String, updatedAt: Long)
    @Query("UPDATE whatsapp_outbox SET status=:status, lastError=:error, updatedAt=:updatedAt WHERE providerMessageId=:providerId") suspend fun updateWhatsAppStatusByProviderId(providerId: String, status: String, error: String, updatedAt: Long)

    @Query("SELECT * FROM employees WHERE active = 1 ORDER BY displayName")
    fun observeEmployees(): Flow<List<EmployeeEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveEmployee(row: EmployeeEntity)

    @Query("DELETE FROM sync_outbox WHERE entityType=:type AND entityId=:id") suspend fun clearPendingForEntity(type: String, id: String)
    @Query("SELECT value FROM sync_state WHERE key=:key LIMIT 1") suspend fun getSyncStateValue(key: String): String?
    @Transaction
    suspend fun queueSyncEvent(type: String, id: String, operation: String, payload: String) {
        if (getSyncStateValue("applying_remote") == "1") return
        val base = getSyncStateValue("serverVersion:$type:$id")?.toLongOrNull() ?: 0L
        clearPendingForEntity(type, id)
        saveSyncEvent(SyncOutboxEntity(java.util.UUID.randomUUID().toString(), type, id, operation, payload, base, System.currentTimeMillis()))
    }

    @Query("SELECT * FROM sync_outbox ORDER BY createdAt LIMIT 100")
    suspend fun pendingSyncEvents(): List<SyncOutboxEntity>
    @Query("DELETE FROM sync_outbox WHERE id = :id")
    suspend fun deleteSyncEvent(id: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveSyncState(row: SyncStateEntity)
    @Query("SELECT * FROM sync_state ORDER BY key") fun observeSyncState(): Flow<List<SyncStateEntity>>
    @Query("SELECT COUNT(*) FROM sync_outbox") fun observePendingSyncCount(): Flow<Int>
    @Query("SELECT * FROM sync_state WHERE key = :key LIMIT 1")
    suspend fun getSyncState(key: String): SyncStateEntity?

    @Transaction
    suspend fun saveDispatchWithAllocations(dispatch: TruckDispatchEntity, allocations: List<DispatchAllocationEntity>, dao: BrokerDao) {
        dao.insertTruckDispatch(dispatch)
        saveDispatchAllocations(allocations.map { it.copy(dispatchId = dispatch.id) })
    }
}
