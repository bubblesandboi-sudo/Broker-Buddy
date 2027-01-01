package `in`.brokerbuddy.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "orders", indices = [Index("customerName"), Index("millId"), Index("orderDate"), Index("status")])
data class OrderEntity(
    @PrimaryKey val id: String,
    val orderDate: Long,
    val customerName: String,
    val millId: String?,
    val status: String = "PENDING",
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val syncVersion: Long = 0
)

@Entity(tableName = "order_lines", indices = [Index("orderId"), Index("millId"), Index("grainName"), Index("brandName")])
data class OrderLineEntity(
    @PrimaryKey val id: String,
    val orderId: String,
    val millId: String?,
    val grainName: String,
    val brandName: String,
    val bags: Int,
    val bagWeightKg: Double = 30.0,
    val ratePerKg: Double,
    val createdAt: Long,
    val updatedAt: Long
) {
    val totalKg: Double get() = bags * bagWeightKg
    val lineAmount: Double get() = totalKg * ratePerKg
}

@Entity(tableName = "payments", indices = [Index("orderId"), Index("partyName"), Index("paymentDate")])
data class PaymentEntity(
    @PrimaryKey val id: String,
    val orderId: String?,
    val partyType: String,
    val partyName: String,
    val amountPaise: Long,
    val paymentDate: Long,
    val method: String,
    val note: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@Entity(tableName = "mills", indices = [Index(value = ["name"], unique = true)])
data class MillEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String = "",
    val address: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@Entity(tableName = "master_entries", indices = [Index("type"), Index("scopeKey")])
data class MasterEntryEntity(
    @PrimaryKey val id: String,
    val type: String,
    val value: String,
    val scopeKey: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@Entity(tableName = "truck_dispatches", indices = [Index("dispatchDate"), Index("truckPlate")])
data class TruckDispatchEntity(
    @PrimaryKey val id: String,
    val truckPlate: String,
    val driverName: String = "",
    val driverPhone: String = "",
    val orderIdsJson: String,
    val dispatchDate: Long,
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "sync_outbox", indices = [Index("entityType"), Index("createdAt")])
data class SyncOutboxEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val createdAt: Long,
    val attemptCount: Int = 0,
    val lastError: String? = null
)
