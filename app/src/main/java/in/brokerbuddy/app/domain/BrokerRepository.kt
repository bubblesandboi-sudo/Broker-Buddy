package `in`.brokerbuddy.app.domain

import `in`.brokerbuddy.app.data.*
import kotlinx.coroutines.flow.Flow

/** UI depends on this contract, never directly on Room. A PC-backed implementation can replace it later. */
interface BrokerRepository {
    fun observeOrders(): Flow<List<OrderEntity>>
    fun observePayments(): Flow<List<PaymentEntity>>
    fun observeMills(): Flow<List<MillEntity>>
    fun observeMasterEntries(): Flow<List<MasterEntryEntity>>
    fun observeDispatches(): Flow<List<TruckDispatchEntity>>
    suspend fun saveOrder(order: OrderEntity, lines: List<OrderLineEntity>)
    suspend fun savePayment(payment: PaymentEntity)
    suspend fun saveMill(mill: MillEntity)
    suspend fun saveMasterEntry(entry: MasterEntryEntity)
    suspend fun saveDispatch(dispatch: TruckDispatchEntity)
}

/** Outbox is deliberately part of the first schema: later sync can replay offline writes. */
