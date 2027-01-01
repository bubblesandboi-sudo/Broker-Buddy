package `in`.brokerbuddy.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BrokerDao {
    @Query("SELECT * FROM orders WHERE deletedAt IS NULL ORDER BY orderDate DESC")
    fun observeOrders(): Flow<List<OrderEntity>>

    @Query("SELECT * FROM orders WHERE id = :id AND deletedAt IS NULL LIMIT 1")
    suspend fun getOrder(id: String): OrderEntity?

    @Query("SELECT * FROM order_lines WHERE orderId = :orderId ORDER BY rowid")
    fun observeOrderLines(orderId: String): Flow<List<OrderLineEntity>>

    @Query("SELECT * FROM payments WHERE deletedAt IS NULL ORDER BY paymentDate DESC")
    fun observePayments(): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM mills WHERE deletedAt IS NULL ORDER BY name COLLATE NOCASE")
    fun observeMills(): Flow<List<MillEntity>>

    @Query("SELECT * FROM master_entries WHERE deletedAt IS NULL ORDER BY value COLLATE NOCASE")
    fun observeMasterEntries(): Flow<List<MasterEntryEntity>>

    @Query("SELECT * FROM truck_dispatches ORDER BY dispatchDate DESC")
    fun observeDispatches(): Flow<List<TruckDispatchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertOrder(row: OrderEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertOrderLines(rows: List<OrderLineEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPayment(row: PaymentEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMill(row: MillEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMasterEntry(row: MasterEntryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertDispatch(row: TruckDispatchEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun enqueueSync(row: SyncOutboxEntity)

    @Query("SELECT * FROM sync_outbox ORDER BY createdAt ASC")
    suspend fun pendingSyncOperations(): List<SyncOutboxEntity>

    @Query("DELETE FROM sync_outbox WHERE id = :id") suspend fun removeSyncOperation(id: String)

    @Transaction
    suspend fun saveOrder(order: OrderEntity, lines: List<OrderLineEntity>) {
        upsertOrder(order)
        upsertOrderLines(lines)
    }
}

@Database(
    entities = [OrderEntity::class, OrderLineEntity::class, PaymentEntity::class, MillEntity::class, MasterEntryEntity::class, TruckDispatchEntity::class, SyncOutboxEntity::class],
    version = 1,
    exportSchema = true
)
abstract class BrokerDatabase : RoomDatabase() {
    abstract fun brokerDao(): BrokerDao
}
