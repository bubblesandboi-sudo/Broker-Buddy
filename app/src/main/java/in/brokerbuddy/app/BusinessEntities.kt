package `in`.brokerbuddy.app

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "business_parties", indices = [Index(value = ["kind", "name"])])
data class BusinessPartyEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** CUSTOMER, MILL, TRANSPORTER or OTHER. */
    val kind: String,
    val phone: String = "",
    val address: String = "",
    val gstin: String = "",
    val tags: String = "",
    val paymentTermsDays: Int = 0,
    val creditLimitPaise: Long? = null,
    /** Positive: party owes business; negative: business owes party. */
    val openingBalancePaise: Long = 0,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "business_ledger_entries", indices = [Index("partyId"), Index("entryDate"), Index("orderId")])
data class BusinessLedgerEntryEntity(
    @PrimaryKey val id: String,
    val partyId: String,
    val partyName: String,
    val partyKind: String,
    val entryDate: String,
    /** DEBIT increases amount receivable; CREDIT decreases it / records payment. */
    val direction: String,
    val amountPaise: Long,
    val category: String,
    val orderId: Long? = null,
    val reference: String = "",
    val note: String = "",
    val createdAt: Long
)

@Entity(tableName = "purchase_invoices", indices = [Index("millName"), Index("invoiceDate"), Index("orderId")])
data class PurchaseInvoiceEntity(
    @PrimaryKey val id: String,
    val millName: String,
    val orderId: Long? = null,
    val invoiceNumber: String = "",
    val invoiceDate: String,
    val dueDate: String = "",
    val grain: String = "",
    val brand: String = "",
    val bags: Int = 0,
    val bagWeightKg: Double = 30.0,
    val ratePerKgPaise: Long = 0,
    val amountPaise: Long,
    val notes: String = "",
    val createdAt: Long
)

@Entity(tableName = "business_expenses", indices = [Index("expenseDate"), Index("category"), Index("orderId")])
data class BusinessExpenseEntity(
    @PrimaryKey val id: String,
    val expenseDate: String,
    val category: String,
    val amountPaise: Long,
    val orderId: Long? = null,
    val paidTo: String = "",
    val paymentMethod: String = "",
    val reference: String = "",
    val note: String = "",
    val createdAt: Long
)

@Entity(tableName = "vehicle_profiles", indices = [Index(value = ["registration"], unique = true)])
data class VehicleProfileEntity(
    @PrimaryKey val id: String,
    val registration: String,
    val vehicleType: String = "",
    val legalPayloadKg: Double,
    val driverName: String = "",
    val driverPhone: String = "",
    val usualFreightPaise: Long = 0,
    val active: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "dispatch_allocations",
    primaryKeys = ["dispatchId", "orderId"],
    foreignKeys = [
        ForeignKey(entity = TruckDispatchEntity::class, parentColumns = ["id"], childColumns = ["dispatchId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = OrderEntity::class, parentColumns = ["id"], childColumns = ["orderId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("orderId")]
)
data class DispatchAllocationEntity(val dispatchId: Long, val orderId: Long, val bags: Int)

@Entity(tableName = "delivery_confirmations", indices = [Index("orderId")])
data class DeliveryConfirmationEntity(
    @PrimaryKey val id: String,
    val orderId: Long,
    val receivedBy: String,
    val deliveredDate: String,
    val bagsReceived: Int,
    val bagsShort: Int = 0,
    val bagsDamaged: Int = 0,
    val acknowledgementUri: String = "",
    val note: String = "",
    val createdAt: Long
)

@Entity(tableName = "receipt_allocations", indices = [Index("paymentId"), Index("orderId")])
data class ReceiptAllocationEntity(
    @PrimaryKey val id: String,
    val paymentId: Long,
    val orderId: Long,
    val amountPaise: Long,
    val createdAt: Long
)

@Entity(tableName = "mill_rate_quotes", indices = [Index("millName"), Index("grain"), Index("brand"), Index("quotedOn")])
data class MillRateQuoteEntity(
    @PrimaryKey val id: String,
    val millName: String,
    val grain: String,
    val brand: String,
    val ratePaisePerKg: Long,
    val quotedOn: String,
    val validUntil: String = "",
    val stockAvailable: Boolean? = null,
    val minimumBags: Int? = null,
    val note: String = ""
)

@Entity(tableName = "audit_events", indices = [Index("entityType"), Index("entityId"), Index("occurredAt")])
data class AuditEventEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val action: String,
    val actor: String,
    val occurredAt: Long,
    val beforeJson: String = "",
    val afterJson: String = "",
    val reason: String = ""
)

@Entity(tableName = "whatsapp_outbox", indices = [Index("status"), Index("createdAt")])
data class WhatsAppOutboxEntity(
    @PrimaryKey val id: String,
    val recipientPhone: String,
    val templateName: String,
    val languageCode: String = "en",
    val parametersJson: String = "[]",
    val relatedOrderId: Long? = null,
    val optInRecorded: Boolean = false,
    val status: String = "QUEUED",
    val providerMessageId: String = "",
    val lastError: String = "",
    val createdAt: Long,
    val updatedAt: Long
)

/** Full immutable event payload is stored locally so an offline change can be replayed later. */
@Entity(tableName = "sync_outbox", indices = [Index("createdAt"), Index("entityType", "entityId")])
data class SyncOutboxEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val baseVersion: Long = 0,
    val createdAt: Long,
    val attemptCount: Int = 0,
    val lastError: String = ""
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val key: String,
    val value: String
)

@Entity(tableName = "employees", indices = [Index(value = ["username"], unique = true)])
data class EmployeeEntity(
    @PrimaryKey val id: String,
    val username: String,
    val displayName: String,
    val role: String,
    /** PBKDF2 hash only; never store a plain PIN. */
    val pinHash: String,
    val active: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "brokerage_records", indices = [Index("orderId"), Index("status"), Index("earnedDate")])
data class BrokerageRecordEntity(
    @PrimaryKey val id: String,
    val orderId: Long,
    /** PER_BAG, PER_QUINTAL, PER_TONNE, PERCENTAGE or MANUAL. */
    val basis: String,
    val rate: Long,
    val amountPaise: Long,
    val status: String = "ESTIMATED",
    val earnedDate: String,
    val note: String = "",
    val createdAt: Long
)
