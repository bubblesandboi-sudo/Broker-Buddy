package `in`.brokerbuddy.app.data

import `in`.brokerbuddy.app.domain.BrokerRepository
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.util.UUID

class RoomBrokerRepository(private val dao: BrokerDao) : BrokerRepository {
    override fun observeOrders(): Flow<List<OrderEntity>> = dao.observeOrders()
    override fun observePayments(): Flow<List<PaymentEntity>> = dao.observePayments()
    override fun observeMills(): Flow<List<MillEntity>> = dao.observeMills()
    override fun observeMasterEntries(): Flow<List<MasterEntryEntity>> = dao.observeMasterEntries()
    override fun observeDispatches(): Flow<List<TruckDispatchEntity>> = dao.observeDispatches()

    override suspend fun saveOrder(order: OrderEntity, lines: List<OrderLineEntity>) {
        dao.saveOrder(order, lines)
        enqueue("order", order.id, "UPSERT", JSONObject().put("id", order.id).put("updatedAt", order.updatedAt).toString())
    }

    override suspend fun savePayment(payment: PaymentEntity) {
        dao.upsertPayment(payment)
        enqueue("payment", payment.id, "UPSERT", JSONObject().put("id", payment.id).put("updatedAt", payment.updatedAt).toString())
    }

    override suspend fun saveMill(mill: MillEntity) {
        dao.upsertMill(mill)
        enqueue("mill", mill.id, "UPSERT", JSONObject().put("id", mill.id).put("updatedAt", mill.updatedAt).toString())
    }

    override suspend fun saveMasterEntry(entry: MasterEntryEntity) {
        dao.upsertMasterEntry(entry)
        enqueue("master_entry", entry.id, "UPSERT", JSONObject().put("id", entry.id).put("updatedAt", entry.updatedAt).toString())
    }

    override suspend fun saveDispatch(dispatch: TruckDispatchEntity) {
        dao.upsertDispatch(dispatch)
        enqueue("dispatch", dispatch.id, "UPSERT", JSONObject().put("id", dispatch.id).put("updatedAt", dispatch.updatedAt).toString())
    }

    private suspend fun enqueue(type: String, entityId: String, operation: String, payload: String) {
        dao.enqueueSync(SyncOutboxEntity(UUID.randomUUID().toString(), type, entityId, operation, payload, System.currentTimeMillis()))
    }
}
