package `in`.brokerbuddy.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ExperimentalMaterial3Api
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import `in`.brokerbuddy.app.business.BusinessEngine
import `in`.brokerbuddy.app.business.InvoiceBalance
import `in`.brokerbuddy.app.business.Paise
import java.util.UUID

private fun rupeesToPaise(raw: String): Long? = try {
    BigDecimal(raw.trim()).multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).longValueExact().takeIf { it >= 0 }
} catch (_: Exception) { null }

private fun todayBusiness(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

@Composable
private fun BusinessMetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    ElevatedCard(modifier) { Column(Modifier.padding(12.dp)) { Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.titleMedium) } }
}

private fun paiseToRupees(paise: Long): String = "₹" + "%,.2f".format(java.util.Locale("en", "IN"), paise / 100.0)

@Composable
fun BusinessControlScreen(
    businessDao: BusinessDao,
    orderDao: BrokerDao,
    orders: List<OrderEntity>,
    payments: List<PaymentEntity>,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val parties by businessDao.observeParties().collectAsState(initial = emptyList())
    val purchases by businessDao.observePurchaseInvoices().collectAsState(initial = emptyList())
    val brokerageRecords by businessDao.observeBrokerageRecords().collectAsState(initial = emptyList())
    val expenses by businessDao.observeExpenses().collectAsState(initial = emptyList())
    val vehicles by businessDao.observeVehicles().collectAsState(initial = emptyList())
    val quotes by businessDao.observeMillQuotes().collectAsState(initial = emptyList())
    val audit by businessDao.observeAuditEvents().collectAsState(initial = emptyList())
    val ledgerEntries by businessDao.observeLedgerEntries().collectAsState(initial = emptyList())
    val receiptAllocations by businessDao.observeReceiptAllocations().collectAsState(initial = emptyList())
    val whatsappMessages by businessDao.observeWhatsAppOutbox().collectAsState(initial = emptyList())
    val syncStates by businessDao.observeSyncState().collectAsState(initial = emptyList())
    val pendingSyncCount by businessDao.observePendingSyncCount().collectAsState(initial = 0)
    val deliveries by businessDao.observeDeliveryConfirmations().collectAsState(initial = emptyList())
    var tab by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }

    fun auditAndQueue(type: String, id: String, action: String, payload: JSONObject) {
        val now = System.currentTimeMillis()
        scope.launch {
            businessDao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(), type, id, action, "Owner", now, afterJson = payload.toString()))
            businessDao.queueSyncEvent(type, id, action, payload.toString())
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text("Business controls", style = MaterialTheme.typography.headlineSmall)
                Text("Accounts, purchases, costs and operations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onBack) { Text("Back") }
        }
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
            listOf("Overview", "Parties", "Purchases", "Expenses", "Fleet", "Dispatch", "Rates", "Brokerage", "Ledgers", "Delivery", "WhatsApp", "Audit").forEachIndexed { index, label ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                0 -> {
                    val salesPaise = (orders.sumOf { it.amount } * 100).toLong()
                    val receiptsPaise = (payments.filter { it.partyType == "CUSTOMER_RECEIPT" }.sumOf { it.amount } * 100).toLong()
                    val millPaidPaise = (payments.filter { it.partyType == "MILL_PAYMENT" }.sumOf { it.amount } * 100).toLong()
                    val purchasesPaise = purchases.sumOf { it.amountPaise }
                    val expensesPaise = expenses.sumOf { it.amountPaise }
                    val brokeragePaise = brokerageRecords.filter { it.status == "INVOICED" || it.status == "RECEIVED" }.sumOf { it.amountPaise }
                    val linkedContribution = orders.filter { order -> purchases.any { it.orderId == order.id } }.sumOf { order ->
                        val purchaseCost = purchases.filter { it.orderId == order.id }.sumOf { it.amountPaise }
                        val directCosts = expenses.filter { it.orderId == order.id }.sumOf { it.amountPaise }
                        val brokerage = brokerageRecords.filter { it.orderId == order.id && it.status != "ESTIMATED" }.sumOf { it.amountPaise }
                        (order.amount * 100).toLong() - purchaseCost + brokerage - directCosts
                    }
                    val receivable = (salesPaise - receiptsPaise).coerceAtLeast(0)
                    val ageingInvoices = orders.mapNotNull { order ->
                        try {
                            val invoiceDate = LocalDate.parse(order.orderDate)
                            val terms = parties.firstOrNull { it.name.equals(order.customer, true) }?.paymentTermsDays ?: 0
                            val direct = payments.filter { it.partyType == "CUSTOMER_RECEIPT" && it.orderId == order.id && receiptAllocations.none { a -> a.paymentId == it.id } }.sumOf { (it.amount * 100).toLong() }
                            val allocated = receiptAllocations.filter { it.orderId == order.id }.sumOf { it.amountPaise }
                            InvoiceBalance(order.id.toString(), invoiceDate, invoiceDate.plusDays(terms.toLong()), Paise((order.amount * 100).toLong()), Paise(direct + allocated))
                        } catch (_: Exception) { null }
                    }
                    val ageing = BusinessEngine.ageing(ageingInvoices, LocalDate.now())
                    val payable = (purchasesPaise - millPaidPaise).coerceAtLeast(0)
                    Text("Financial position", style = MaterialTheme.typography.titleLarge)
                    BusinessMetricCard("Recorded customer sales", paiseToRupees(salesPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Customer receipts", paiseToRupees(receiptsPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Estimated receivables", paiseToRupees(receivable), Modifier.fillMaxWidth())
                    Text("Receivables ageing", style = MaterialTheme.typography.titleMedium)
                    Text("0–7 days: " + paiseToRupees(ageing.current.value) + " • 8–15: " + paiseToRupees(ageing.days8to15.value) + " • 16–30: " + paiseToRupees(ageing.days16to30.value) + " • 31–60: " + paiseToRupees(ageing.days31to60.value) + " • 60+: " + paiseToRupees(ageing.over60.value), style = MaterialTheme.typography.bodySmall)
                    BusinessMetricCard("Recorded mill purchases", paiseToRupees(purchasesPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Recorded mill payments", paiseToRupees(millPaidPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Estimated mill payables", paiseToRupees(payable), Modifier.fillMaxWidth())
                    BusinessMetricCard("Recorded operating expenses", paiseToRupees(expensesPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Brokerage invoiced / received", paiseToRupees(brokeragePaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Contribution on purchase-linked orders", paiseToRupees(linkedContribution), Modifier.fillMaxWidth())
                    Text("Contribution is a provisional order-level estimate using customer sale value, linked mill purchase invoices, recorded brokerage and order-linked expenses. Unlinked costs, taxes, credit notes, shortages and unrecorded purchases are excluded; this is not statutory net profit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Mill performance snapshot", style = MaterialTheme.typography.titleMedium)
                    purchases.groupBy { it.millName }.toList().sortedByDescending { it.second.sumOf { row -> row.amountPaise } }.take(8).forEach { (mill, rows) ->
                        val kg = rows.sumOf { it.bags * it.bagWeightKg }
                        val purchaseValue = rows.sumOf { it.amountPaise }
                        val paid = payments.filter { it.partyType == "MILL_PAYMENT" && it.partyName.equals(mill, true) }.sumOf { (it.amount * 100).toLong() }
                        ListItem(headlineContent = { Text(mill + " • " + String.format(java.util.Locale.US, "%.2f MT", kg / 1000.0)) }, supportingContent = { Text("Purchases " + paiseToRupees(purchaseValue) + " • recorded payments " + paiseToRupees(paid) + " • estimated payable " + paiseToRupees((purchaseValue-paid).coerceAtLeast(0))) })
                    }
                    Text("Customer activity", style = MaterialTheme.typography.titleMedium)
                    val currentMonth = LocalDate.now().withDayOfMonth(1)
                    val recentStart = currentMonth.minusMonths(2)
                    val previousStart = currentMonth.minusMonths(5)
                    orders.groupBy { it.customer }.toList().sortedByDescending { it.second.size }.take(8).forEach { (customer, customerOrders) ->
                        val recentBags = customerOrders.filter { runCatching { !LocalDate.parse(it.orderDate).isBefore(recentStart) }.getOrDefault(false) }.sumOf { it.bags }
                        val previousBags = customerOrders.filter { runCatching { val d = LocalDate.parse(it.orderDate); !d.isBefore(previousStart) && d.isBefore(recentStart) }.getOrDefault(false) }.sumOf { it.bags }
                        ListItem(headlineContent = { Text(customer) }, supportingContent = { Text("Previous 3 months: " + previousBags + " bags • Latest 3 months: " + recentBags + " bags") })
                    }
                                        Text("Quick status", style = MaterialTheme.typography.titleMedium)
                    Text("Offline sync queue: " + pendingSyncCount + " pending changes", style = MaterialTheme.typography.titleMedium)
                    val syncError = syncStates.firstOrNull { it.key == "last_sync_error" }?.value.orEmpty()
                    val conflictData = syncStates.firstOrNull { it.key == "conflicts" }?.value.orEmpty()
                    Text(if (syncError.isBlank()) "No recent sync error recorded." else "Last sync error: " + syncError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (conflictData.isNotBlank() && conflictData != "[]") Text("Sync conflicts need review: " + conflictData, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Text("${parties.size} active parties • ${purchases.size} purchase invoices • ${expenses.size} expenses • ${vehicles.size} vehicles • ${deliveries.size} delivery confirmations")
                }
                1 -> PartyEditor(parties, onSave = { row ->
                    scope.launch { businessDao.saveParty(row) }
                    auditAndQueue("party", row.id, "UPSERT", JSONObject().put("id",row.id).put("name",row.name).put("kind",row.kind).put("phone",row.phone).put("address",row.address).put("gstin",row.gstin).put("tags",row.tags).put("creditLimitPaise",row.creditLimitPaise).put("paymentTermsDays",row.paymentTermsDays).put("openingBalancePaise",row.openingBalancePaise).put("archived",row.archived).put("createdAt",row.createdAt).put("updatedAt",row.updatedAt))
                    message = "Party saved"
                })
                2 -> PurchaseEditor(onSave = { row ->
                    scope.launch { businessDao.savePurchaseInvoice(row) }
                    auditAndQueue("purchase_invoice", row.id, "UPSERT", JSONObject().put("id",row.id).put("millName",row.millName).put("orderId",row.orderId).put("invoiceNumber",row.invoiceNumber).put("invoiceDate",row.invoiceDate).put("dueDate",row.dueDate).put("grain",row.grain).put("brand",row.brand).put("bags",row.bags).put("bagWeightKg",row.bagWeightKg).put("ratePerKgPaise",row.ratePerKgPaise).put("amountPaise",row.amountPaise).put("notes",row.notes).put("createdAt",row.createdAt))
                    message = "Purchase invoice saved"
                }, purchases = purchases)
                3 -> ExpenseEditor(onSave = { row ->
                    scope.launch { businessDao.saveExpense(row) }
                    auditAndQueue("expense", row.id, "UPSERT", JSONObject().put("id",row.id).put("category",row.category).put("amountPaise",row.amountPaise).put("expenseDate",row.expenseDate).put("orderId",row.orderId).put("paidTo",row.paidTo).put("paymentMethod",row.paymentMethod).put("reference",row.reference).put("note",row.note).put("createdAt",row.createdAt))
                    message = "Expense saved"
                }, expenses = expenses)
                4 -> VehicleEditor(vehicles, onSave = { row ->
                    scope.launch { businessDao.saveVehicle(row) }
                    auditAndQueue("vehicle", row.id, "UPSERT", JSONObject().put("id",row.id).put("registration",row.registration).put("vehicleType",row.vehicleType).put("legalPayloadKg",row.legalPayloadKg).put("driverName",row.driverName).put("driverPhone",row.driverPhone).put("usualFreightPaise",row.usualFreightPaise).put("active",row.active).put("createdAt",row.createdAt).put("updatedAt",row.updatedAt))
                    message = "Vehicle saved"
                })
                5 -> DispatchEditor(orders, vehicles, orderDao, businessDao, onSaved = { message = it })
                6 -> RateEditor(quotes, onSave = { row ->
                    scope.launch { businessDao.saveMillQuote(row) }
                    auditAndQueue("mill_rate", row.id, "UPSERT", JSONObject().put("id",row.id).put("millName",row.millName).put("grain",row.grain).put("brand",row.brand).put("ratePaisePerKg",row.ratePaisePerKg).put("quotedOn",row.quotedOn).put("validUntil",row.validUntil).put("stockAvailable",row.stockAvailable).put("minimumBags",row.minimumBags).put("note",row.note))
                    message = "Mill quote saved"
                })
                7 -> BrokerageEditor(orders, brokerageRecords, businessDao, onSaved = { message = it })
                8 -> LedgerEditor(parties, ledgerEntries, receiptAllocations, payments, orders, businessDao)
                9 -> DeliveryEditor(orders, orderDao, businessDao, onSaved = { message = it })
                10 -> WhatsAppQueueEditor(whatsappMessages, businessDao, onSaved = { message = it })
                11 -> {
                    Text("Change history", style = MaterialTheme.typography.titleLarge)
                    audit.forEach { row ->
                        ListItem(
                            headlineContent = { Text("${row.action} • ${row.entityType}") },
                            supportingContent = { Text("${row.entityId} • ${row.actor} • ${java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(row.occurredAt))}") }
                        )
                        HorizontalDivider()
                    }
                    if (audit.isEmpty()) Text("No changes recorded yet.")
                }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PartyEditor(parties: List<BusinessPartyEntity>, onSave: (BusinessPartyEntity) -> Unit) {
    var name by remember { mutableStateOf("") }; var kind by remember { mutableStateOf("CUSTOMER") }
    var phone by remember { mutableStateOf("") }; var address by remember { mutableStateOf("") }
    var gstin by remember { mutableStateOf("") }; var tags by remember { mutableStateOf("") }
    var terms by remember { mutableStateOf("0") }; var limit by remember { mutableStateOf("") }
    var opening by remember { mutableStateOf("0") }
    Text("Add customer, mill or transporter", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(name,{name=it},label={Text("Party name")},modifier=Modifier.fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        listOf("CUSTOMER","MILL","TRANSPORTER").forEach { value -> FilterChip(selected=kind==value,onClick={kind=value},label={Text(value)}) }
    }
    OutlinedTextField(phone,{phone=it},label={Text("Phone")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(address,{address=it},label={Text("Address")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(gstin,{gstin=it},label={Text("GSTIN")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(tags,{tags=it},label={Text("Tags (comma separated)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(terms,{terms=it},label={Text("Credit period (days)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(limit,{limit=it},label={Text("Credit limit (₹; optional)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(opening,{opening=it},label={Text("Opening balance (₹; + customer owes / - we owe)")},modifier=Modifier.fillMaxWidth())
    Button(onClick={
        val op=try{BigDecimal(opening).multiply(BigDecimal(100)).longValueExact()}catch(_:Exception){0L}
        val lim=if(limit.isBlank()) null else rupeesToPaise(limit)
        if(name.isNotBlank() && (limit.isBlank() || lim!=null)) onSave(BusinessPartyEntity(UUID.randomUUID().toString(),name.trim(),kind,phone.trim(),address.trim(),gstin.trim(),tags.trim(),terms.toIntOrNull()?.coerceAtLeast(0)?:0,lim,op,createdAt=System.currentTimeMillis(),updatedAt=System.currentTimeMillis()))
    },modifier=Modifier.fillMaxWidth(),enabled=name.isNotBlank()) { Text("Save party") }
    Text("Saved parties",style=MaterialTheme.typography.titleMedium)
    parties.forEach { ListItem(headlineContent={Text(it.name)},supportingContent={Text("${it.kind} • ${it.phone} • ${it.paymentTermsDays} days credit")}) }
}

@Composable
private fun PurchaseEditor(purchases: List<PurchaseInvoiceEntity>, onSave:(PurchaseInvoiceEntity)->Unit) {
    var mill by remember{mutableStateOf("")};var invoice by remember{mutableStateOf("")};var grain by remember{mutableStateOf("")};var brand by remember{mutableStateOf("")}
    var bags by remember{mutableStateOf("")};var weight by remember{mutableStateOf("30")};var rate by remember{mutableStateOf("")};var date by remember{mutableStateOf(todayBusiness())};var due by remember{mutableStateOf("")}
    Text("Record mill purchase invoice",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(mill,{mill=it},label={Text("Mill")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(invoice,{invoice=it},label={Text("Invoice number")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(grain,{grain=it},label={Text("Grain")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(brand,{brand=it},label={Text("Brand")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(bags,{bags=it},label={Text("Bags")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(weight,{weight=it},label={Text("Bag weight (kg)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(rate,{rate=it},label={Text("Purchase rate (₹/kg)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(date,{date=it},label={Text("Invoice date (yyyy-MM-dd)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(due,{due=it},label={Text("Due date (yyyy-MM-dd; optional)")},modifier=Modifier.fillMaxWidth())
    val total=try{BigDecimal(bags).multiply(BigDecimal(weight)).multiply(BigDecimal(rate)).multiply(BigDecimal(100)).setScale(0,RoundingMode.HALF_UP).longValueExact()}catch(_:Exception){0L}
    Text("Invoice total: ${paiseToRupees(total)}",style=MaterialTheme.typography.titleMedium)
    Button(onClick={
        val b=bags.toIntOrNull();val w=weight.toDoubleOrNull();val rp=rupeesToPaise(rate)
        if(mill.isNotBlank()&&b!=null&&b>0&&w!=null&&w>0&&rp!=null&&total>0) onSave(PurchaseInvoiceEntity(UUID.randomUUID().toString(),mill.trim(),invoiceNumber=invoice.trim(),invoiceDate=date,dueDate=due,grain=grain,brand=brand,bags=b,bagWeightKg=w,ratePerKgPaise=rp,amountPaise=total,createdAt=System.currentTimeMillis()))
    },modifier=Modifier.fillMaxWidth(),enabled=mill.isNotBlank()&&total>0){Text("Save purchase invoice")}
    Text("Recent invoices",style=MaterialTheme.typography.titleMedium)
    purchases.take(30).forEach{ListItem(headlineContent={Text("${it.millName} • ${paiseToRupees(it.amountPaise)}")},supportingContent={Text("${it.invoiceDate} • ${it.bags} bags • ${it.grain} / ${it.brand}")})}
}

@Composable
private fun ExpenseEditor(onSave:(BusinessExpenseEntity)->Unit, expenses:List<BusinessExpenseEntity>) {
    var category by remember{mutableStateOf("Freight")};var amount by remember{mutableStateOf("")};var date by remember{mutableStateOf(todayBusiness())}
    var paidTo by remember{mutableStateOf("")};var method by remember{mutableStateOf("Cash")};var reference by remember{mutableStateOf("")};var note by remember{mutableStateOf("")}
    Text("Record business expense",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(category,{category=it},label={Text("Category (freight, hamali, toll, salary...)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(amount,{amount=it},label={Text("Amount (₹)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(date,{date=it},label={Text("Date (yyyy-MM-dd)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(paidTo,{paidTo=it},label={Text("Paid to")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(method,{method=it},label={Text("Payment method")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(reference,{reference=it},label={Text("Reference / UTR")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(note,{note=it},label={Text("Note")},modifier=Modifier.fillMaxWidth())
    Button(onClick={val p=rupeesToPaise(amount);if(p!=null&&p>0&&category.isNotBlank())onSave(BusinessExpenseEntity(UUID.randomUUID().toString(),date,category.trim(),p,paidTo=paidTo, paymentMethod=method,reference=reference,note=note,createdAt=System.currentTimeMillis()))},modifier=Modifier.fillMaxWidth(),enabled=rupeesToPaise(amount)!=null){Text("Save expense")}
    Text("Recent expenses",style=MaterialTheme.typography.titleMedium)
    expenses.take(30).forEach{ListItem(headlineContent={Text("${it.category} • ${paiseToRupees(it.amountPaise)}")},supportingContent={Text("${it.expenseDate} • ${it.paidTo} • ${it.paymentMethod}")})}
}

@Composable
private fun VehicleEditor(vehicles:List<VehicleProfileEntity>,onSave:(VehicleProfileEntity)->Unit){
    var reg by remember{mutableStateOf("")};var type by remember{mutableStateOf("Truck")};var capacity by remember{mutableStateOf("")};var driver by remember{mutableStateOf("")};var phone by remember{mutableStateOf("")};var freight by remember{mutableStateOf("")}
    Text("Vehicle profiles and legal payload",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(reg,{reg=it.uppercase()},label={Text("Registration")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(type,{type=it},label={Text("Vehicle type")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(capacity,{capacity=it},label={Text("Legal payload (kg)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(driver,{driver=it},label={Text("Usual driver")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(phone,{phone=it},label={Text("Driver phone")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(freight,{freight=it},label={Text("Usual freight (₹)")},modifier=Modifier.fillMaxWidth())
    Button(onClick={val kg=capacity.toDoubleOrNull();val fr=rupeesToPaise(freight.ifBlank{"0"});if(reg.isNotBlank()&&kg!=null&&kg>0&&fr!=null)onSave(VehicleProfileEntity(UUID.randomUUID().toString(),reg.trim(),type,kg,driver,phone,fr,createdAt=System.currentTimeMillis(),updatedAt=System.currentTimeMillis()))},modifier=Modifier.fillMaxWidth(),enabled=reg.isNotBlank()&&capacity.toDoubleOrNull()!=null){Text("Save vehicle")}
    vehicles.forEach{ListItem(headlineContent={Text(it.registration)},supportingContent={Text("${it.vehicleType} • ${it.legalPayloadKg} kg • ${it.driverName}")})}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DispatchEditor(orders:List<OrderEntity>,vehicles:List<VehicleProfileEntity>,orderDao:BrokerDao,businessDao:BusinessDao,onSaved:(String)->Unit){
    val scope= rememberCoroutineScope()
    var selectedOrder by remember{mutableStateOf<Long?>(null)};var bags by remember{mutableStateOf("")};var truck by remember{mutableStateOf("")};var driver by remember{mutableStateOf("")}
    var expanded by remember{mutableStateOf(false)}
    Text("Partial dispatch planner",style=MaterialTheme.typography.titleMedium)
    ExposedDropdownMenuBox(expanded=expanded,onExpandedChange={expanded=it}){
        OutlinedTextField(value=orders.firstOrNull{it.id==selectedOrder}?.let{"#${it.id} • ${it.customer} • ${it.bags} bags"}?:"Select order",onValueChange={},readOnly=true,label={Text("Order")},modifier=Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
            orders.filter{it.deliveryStatus.equals("Pending",true)||it.deliveryStatus.equals("Partially dispatched",true)}.forEach{o->
                DropdownMenuItem(text={Text("#${o.id} • ${o.customer} • ${o.bags} bags")},onClick={selectedOrder=o.id;expanded=false})
            }
        }
    }
    OutlinedTextField(bags,{bags=it},label={Text("Bags to dispatch now")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(truck,{truck=it},label={Text("Truck registration")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(driver,{driver=it},label={Text("Driver phone")},modifier=Modifier.fillMaxWidth())
    Button(onClick={
        val order=orders.firstOrNull{it.id==selectedOrder};val count=bags.toIntOrNull()
        if(order!=null&&count!=null&&count>0&&count<=order.bags&&truck.isNotBlank()) scope.launch {
            val already=businessDao.dispatchedBags(order.id)
            if(count+already>order.bags){onSaved("Dispatch exceeds remaining order bags.");return@launch}
            val now=todayBusiness()
            val dispatch=TruckDispatchEntity(truckPlate=truck,driverPhone=driver,orderIds=JSONArray().put(order.id).toString(),dispatchDate=now,lastUpdated=now)
            val dispatchId=orderDao.insertTruckDispatch(dispatch)
            businessDao.saveDispatchAllocations(listOf(DispatchAllocationEntity(dispatchId,order.id,count)))
            val updated=if(count+already>=order.bags)"Dispatched" else "Partially Dispatched"
            orderDao.updateOrder(order.copy(deliveryStatus=updated,lastUpdated=now))
            val eventId=UUID.randomUUID().toString();val at=System.currentTimeMillis()
            businessDao.saveAuditEvent(AuditEventEntity(eventId,"dispatch",dispatchId.toString(),"PARTIAL_DISPATCH","Owner",at,afterJson=JSONObject().put("orderId",order.id).put("bags",count).put("truck",truck).toString()))
            orderDao.queueSyncEvent("dispatch",dispatchId.toString(),"UPSERT",JSONObject().put("id",dispatchId).put("truckPlate",truck).put("driverPhone",driver).put("orderIds",JSONArray().put(order.id).toString()).put("dispatchDate",now).put("lastUpdated",now).put("orderId",order.id).put("bags",count).toString())
            onSaved("Dispatch recorded: ${count} bags for order #${order.id}.")
        }
    },modifier=Modifier.fillMaxWidth(),enabled=selectedOrder!=null&&bags.toIntOrNull()?.let{it>0}==true&&truck.isNotBlank()){Text("Record dispatch")}
    Text("Dispatchable orders are shown here. Each dispatch records only the quantity loaded, leaving the remainder pending.")
}

@Composable
private fun RateEditor(quotes:List<MillRateQuoteEntity>,onSave:(MillRateQuoteEntity)->Unit){
    var mill by remember{mutableStateOf("")};var grain by remember{mutableStateOf("")};var brand by remember{mutableStateOf("")};var rate by remember{mutableStateOf("")};var date by remember{mutableStateOf(todayBusiness())};var valid by remember{mutableStateOf("")};var stock by remember{mutableStateOf("Unknown")};var moq by remember{mutableStateOf("")}
    Text("Mill rate register",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(mill,{mill=it},label={Text("Mill")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(grain,{grain=it},label={Text("Grain")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(brand,{brand=it},label={Text("Brand")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(rate,{rate=it},label={Text("Rate (₹/kg)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(date,{date=it},label={Text("Quoted on (yyyy-MM-dd)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(valid,{valid=it},label={Text("Valid until (optional)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(stock,{stock=it},label={Text("Stock: Available / Unavailable / Unknown")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(moq,{moq=it},label={Text("Minimum bags")},modifier=Modifier.fillMaxWidth())
    Button(onClick={val p=rupeesToPaise(rate);if(mill.isNotBlank()&&grain.isNotBlank()&&brand.isNotBlank()&&p!=null)onSave(MillRateQuoteEntity(UUID.randomUUID().toString(),mill.trim(),grain.trim(),brand.trim(),p,date,valid,when(stock.lowercase()){"available"->true;"unavailable"->false;else->null},moq.toIntOrNull()))},modifier=Modifier.fillMaxWidth(),enabled=mill.isNotBlank()&&grain.isNotBlank()&&brand.isNotBlank()&&rupeesToPaise(rate)!=null){Text("Save quote")}
    Text("Lowest recorded quote by grain and brand", style = MaterialTheme.typography.titleMedium)
    quotes.groupBy { it.grain.lowercase() + "|" + it.brand.lowercase() }.values.forEach { group ->
        val cheapest = group.minByOrNull { it.ratePaisePerKg } ?: return@forEach
        ListItem(headlineContent = { Text(cheapest.grain + " / " + cheapest.brand + " • " + cheapest.millName) }, supportingContent = { Text(paiseToRupees(cheapest.ratePaisePerKg) + " per kg • quoted " + cheapest.quotedOn + " • " + group.size + " mill quotes") })
    }
    quotes.take(40).forEach{ListItem(headlineContent={Text("${it.millName} • ${it.grain} / ${it.brand}")},supportingContent={Text("${paiseToRupees(it.ratePaisePerKg)} per kg • ${it.quotedOn} • valid to ${it.validUntil.ifBlank{"—"}}")})}
}
 
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerEditor(parties: List<BusinessPartyEntity>, entries: List<BusinessLedgerEntryEntity>, allocations: List<ReceiptAllocationEntity>, payments: List<PaymentEntity>, orders: List<OrderEntity>, dao: BusinessDao) {
    val scope = rememberCoroutineScope()
    var partyId by remember { mutableStateOf("") }; var direction by remember { mutableStateOf("DEBIT") }; var amount by remember { mutableStateOf("") }; var category by remember { mutableStateOf("Sale") }; var note by remember { mutableStateOf("") }
    var receiptId by remember { mutableStateOf<Long?>(null) }; var orderId by remember { mutableStateOf<Long?>(null) }; var allocationAmount by remember { mutableStateOf("") }
    var partyMenu by remember { mutableStateOf(false) }; var receiptMenu by remember { mutableStateOf(false) }; var orderMenu by remember { mutableStateOf(false) }
    val party = parties.firstOrNull { it.id == partyId }; val receipt = payments.firstOrNull { it.id == receiptId && it.partyType == "CUSTOMER_RECEIPT" }; val order = orders.firstOrNull { it.id == orderId }
    val receiptRemaining = ((receipt?.amount ?: 0.0) * 100).toLong() - allocations.filter { it.paymentId == receiptId }.sumOf { it.amountPaise }
    val directReceived = payments.filter { it.partyType == "CUSTOMER_RECEIPT" && it.orderId == orderId && allocations.none { a -> a.paymentId == it.id } }.sumOf { (it.amount * 100).toLong() }
    val orderRemaining = (((order?.amount ?: 0.0) * 100).toLong() - directReceived - allocations.filter { it.orderId == orderId }.sumOf { it.amountPaise }).coerceAtLeast(0)
    val balance = entries.filter { it.partyId == partyId }.sumOf { if (it.direction == "DEBIT") it.amountPaise else -it.amountPaise } + (party?.openingBalancePaise ?: 0L)
    Text("Party ledger", style = MaterialTheme.typography.titleMedium)
    ExposedDropdownMenuBox(expanded = partyMenu, onExpandedChange = { partyMenu = it }) {
        OutlinedTextField(party?.name ?: "Select party", {}, readOnly = true, label = { Text("Party") }, modifier = Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = partyMenu, onDismissRequest = { partyMenu = false }) { parties.forEach { item -> DropdownMenuItem(text = { Text(item.name + " • " + item.kind) }, onClick = { partyId = item.id; partyMenu = false }) } }
    }
    Text("Running balance: " + paiseToRupees(balance), style = MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = direction == "DEBIT", onClick = { direction = "DEBIT" }, label = { Text("Debit (+)") })
        FilterChip(selected = direction == "CREDIT", onClick = { direction = "CREDIT" }, label = { Text("Credit (−)") })
    }
    OutlinedTextField(category, { category = it }, label = { Text("Entry category") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(amount, { amount = it }, label = { Text("Amount (₹)") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(note, { note = it }, label = { Text("Reference / note") }, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        val p = rupeesToPaise(amount)
        if (party != null && p != null && p > 0) {
            val row = BusinessLedgerEntryEntity(UUID.randomUUID().toString(), party.id, party.name, party.kind, todayBusiness(), direction, p, category, note = note, createdAt = System.currentTimeMillis())
            scope.launch {
                dao.saveLedgerEntry(row)
                val payload = JSONObject().put("id",row.id).put("partyId",row.partyId).put("partyName",row.partyName).put("partyKind",row.partyKind).put("entryDate",row.entryDate).put("direction",row.direction).put("amountPaise",row.amountPaise).put("category",row.category).put("note",row.note).put("createdAt",row.createdAt)
                dao.queueSyncEvent("ledger",row.id,"UPSERT",payload.toString())
                dao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(),"ledger",row.id,"UPSERT","Owner",System.currentTimeMillis(),afterJson=payload.toString()))
            }
            amount = ""; note = ""
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = party != null && rupeesToPaise(amount)?.let { it > 0 } == true) { Text("Post ledger entry") }
    entries.filter { it.partyId == partyId }.sortedByDescending { it.entryDate }.take(25).forEach { ListItem(headlineContent = { Text(it.direction + " • " + paiseToRupees(it.amountPaise)) }, supportingContent = { Text(it.entryDate + " • " + it.category + " • " + it.note) }) }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text("Allocate a receipt across orders", style = MaterialTheme.typography.titleMedium)
    ExposedDropdownMenuBox(expanded = receiptMenu, onExpandedChange = { receiptMenu = it }) {
        OutlinedTextField(receipt?.let { "#" + it.id + " • " + it.partyName + " • " + paiseToRupees((it.amount * 100).toLong()) } ?: "Select receipt", {}, readOnly = true, label = { Text("Receipt") }, modifier = Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = receiptMenu, onDismissRequest = { receiptMenu = false }) { payments.filter { it.partyType == "CUSTOMER_RECEIPT" }.forEach { item -> DropdownMenuItem(text = { Text("#" + item.id + " • " + item.partyName) }, onClick = { receiptId = item.id; receiptMenu = false }) } }
    }
    ExposedDropdownMenuBox(expanded = orderMenu, onExpandedChange = { orderMenu = it }) {
        OutlinedTextField(order?.let { "#" + it.id + " • " + it.customer } ?: "Select target order", {}, readOnly = true, label = { Text("Order") }, modifier = Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = orderMenu, onDismissRequest = { orderMenu = false }) { orders.forEach { item -> DropdownMenuItem(text = { Text("#" + item.id + " • " + item.customer) }, onClick = { orderId = item.id; orderMenu = false }) } }
    }
    Text("Receipt remaining " + paiseToRupees(receiptRemaining.coerceAtLeast(0)) + " • Order outstanding " + paiseToRupees(orderRemaining), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(allocationAmount, { allocationAmount = it }, label = { Text("Allocate amount (₹)") }, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        val p = rupeesToPaise(allocationAmount)
        if (receipt != null && order != null && p != null && p > 0 && p <= receiptRemaining && p <= orderRemaining) scope.launch {
            val row = ReceiptAllocationEntity(UUID.randomUUID().toString(),receipt.id,order.id,p,System.currentTimeMillis())
            dao.saveReceiptAllocations(listOf(row))
            val payload = JSONObject().put("id",row.id).put("paymentId",row.paymentId).put("orderId",row.orderId).put("amountPaise",row.amountPaise).put("createdAt",row.createdAt)
            dao.queueSyncEvent("receipt_allocation",row.id,"UPSERT",payload.toString())
            dao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(),"receipt_allocation",row.id,"ALLOCATE","Owner",System.currentTimeMillis(),afterJson=payload.toString()))
            allocationAmount = ""
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = receipt != null && order != null && rupeesToPaise(allocationAmount)?.let { it > 0 && it <= receiptRemaining && it <= orderRemaining } == true) { Text("Save allocation") }
    allocations.take(25).forEach { ListItem(headlineContent = { Text("Receipt #" + it.paymentId + " → Order #" + it.orderId) }, supportingContent = { Text(paiseToRupees(it.amountPaise)) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeliveryEditor(orders: List<OrderEntity>, orderDao: BrokerDao, businessDao: BusinessDao, onSaved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var orderId by remember { mutableStateOf<Long?>(null) }; var expanded by remember { mutableStateOf(false) }; var receiver by remember { mutableStateOf("") }; var received by remember { mutableStateOf("") }; var shortage by remember { mutableStateOf("0") }; var damaged by remember { mutableStateOf("0") }; var note by remember { mutableStateOf("") }
    val order = orders.firstOrNull { it.id == orderId }
    Text("Delivery confirmation", style = MaterialTheme.typography.titleMedium)
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(order?.let { "#" + it.id + " • " + it.customer + " • " + it.bags + " bags" } ?: "Select order", {}, readOnly = true, label = { Text("Order") }, modifier = Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { orders.filter { !it.deliveryStatus.equals("Delivered", true) }.forEach { item -> DropdownMenuItem(text = { Text("#" + item.id + " • " + item.customer) }, onClick = { orderId = item.id; expanded = false }) } }
    }
    OutlinedTextField(receiver, { receiver = it }, label = { Text("Received by") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(received, { received = it }, label = { Text("Bags received") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(shortage, { shortage = it }, label = { Text("Bags short") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(damaged, { damaged = it }, label = { Text("Bags damaged") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(note, { note = it }, label = { Text("Acknowledgement / condition note") }, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        val ok = received.toIntOrNull(); val sh = shortage.toIntOrNull(); val dm = damaged.toIntOrNull()
        if (order != null && receiver.isNotBlank() && ok != null && sh != null && dm != null && ok >= 0 && sh >= 0 && dm >= 0 && ok + sh + dm <= order.bags) scope.launch {
            val row = DeliveryConfirmationEntity(UUID.randomUUID().toString(),order.id,receiver.trim(),todayBusiness(),ok,sh,dm,note=note,createdAt=System.currentTimeMillis())
            businessDao.saveDeliveryConfirmation(row)
            orderDao.updateOrder(order.copy(deliveryStatus=if (ok+sh+dm>=order.bags) "Delivered" else "Partially Delivered",lastUpdated=todayBusiness()))
            val payload = JSONObject().put("id",row.id).put("orderId",row.orderId).put("receivedBy",row.receivedBy).put("deliveredDate",row.deliveredDate).put("bagsReceived",row.bagsReceived).put("bagsShort",row.bagsShort).put("bagsDamaged",row.bagsDamaged).put("note",row.note).put("createdAt",row.createdAt)
            businessDao.queueSyncEvent("delivery",row.id,"UPSERT",payload.toString())
            businessDao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(),"delivery",row.id,"CONFIRM","Owner",System.currentTimeMillis(),afterJson=payload.toString()))
            onSaved("Delivery confirmation saved for order #" + order.id)
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = order != null && receiver.isNotBlank() && received.toIntOrNull()?.let { it >= 0 } == true) { Text("Confirm delivery") }
}

@Composable
private fun WhatsAppQueueEditor(messages: List<WhatsAppOutboxEntity>, dao: BusinessDao, onSaved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }; var template by remember { mutableStateOf("") }; var language by remember { mutableStateOf("en") }; var parameters by remember { mutableStateOf("") }; var optedIn by remember { mutableStateOf(false) }
    Text("WhatsApp Business message queue", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(phone, { phone = it }, label = { Text("Customer mobile (international format)") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(template, { template = it }, label = { Text("Approved Meta template name") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(language, { language = it }, label = { Text("Template language code") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(parameters, { parameters = it }, label = { Text("Template parameters (comma separated)") }, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(checked = optedIn, onCheckedChange = { optedIn = it }); Text("Customer has opted in") }
    Button(onClick = {
        if (phone.isNotBlank() && template.isNotBlank() && optedIn) scope.launch {
            val row = WhatsAppOutboxEntity(UUID.randomUUID().toString(),phone.trim(),template.trim(),language.trim(),JSONArray(parameters.split(",").map { it.trim() }).toString(),optInRecorded=true,createdAt=System.currentTimeMillis(),updatedAt=System.currentTimeMillis())
            dao.saveWhatsAppMessage(row)
            val payload = JSONObject().put("id",row.id).put("recipientPhone",row.recipientPhone).put("templateName",row.templateName).put("languageCode",row.languageCode).put("parametersJson",row.parametersJson).put("optInRecorded",true).put("status",row.status).put("createdAt",row.createdAt).put("updatedAt",row.updatedAt)
            dao.queueSyncEvent("whatsapp_message",row.id,"UPSERT",payload.toString())
            dao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(),"whatsapp_message",row.id,"QUEUE","Owner",System.currentTimeMillis(),afterJson=payload.toString()))
            onSaved("Message queued; sending requires the secure Meta backend.")
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = phone.isNotBlank() && template.isNotBlank() && optedIn) { Text("Queue WhatsApp template") }
    messages.take(30).forEach { ListItem(headlineContent = { Text(it.templateName + " • " + it.recipientPhone) }, supportingContent = { Text(it.status + " • " + it.languageCode + " • " + it.lastError) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrokerageEditor(orders: List<OrderEntity>, records: List<BrokerageRecordEntity>, dao: BusinessDao, onSaved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var orderId by remember { mutableStateOf<Long?>(null) }; var expanded by remember { mutableStateOf(false) }
    var basis by remember { mutableStateOf("PER_BAG") }; var rate by remember { mutableStateOf("") }; var status by remember { mutableStateOf("ESTIMATED") }; var note by remember { mutableStateOf("") }
    val order = orders.firstOrNull { it.id == orderId }
    val ratePaise = rupeesToPaise(rate) ?: 0L
    val totalKg = order?.totalKg ?: 0.0
    val salePaise = ((order?.amount ?: 0.0) * 100).toLong()
    val amountPaise = when (basis) {
        "PER_BAG" -> ratePaise * (order?.bags ?: 0)
        "PER_QUINTAL" -> (ratePaise * totalKg / 100.0).toLong()
        "PER_TONNE" -> (ratePaise * totalKg / 1000.0).toLong()
        "PERCENTAGE" -> (salePaise * ((rate.toDoubleOrNull() ?: 0.0) / 100.0)).toLong()
        else -> ratePaise
    }
    Text("Brokerage tracking", style = MaterialTheme.typography.titleMedium)
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(order?.let { "#" + it.id + " • " + it.customer + " • " + it.bags + " bags" } ?: "Select order", {}, readOnly = true, label = { Text("Order") }, modifier = Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { orders.forEach { item -> DropdownMenuItem(text = { Text("#" + item.id + " • " + item.customer) }, onClick = { orderId = item.id; expanded = false }) } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("PER_BAG" to "Per bag", "PER_QUINTAL" to "Per quintal", "PER_TONNE" to "Per tonne", "PERCENTAGE" to "%", "MANUAL" to "Manual").forEach { pair ->
            FilterChip(selected = basis == pair.first, onClick = { basis = pair.first }, label = { Text(pair.second) })
        }
    }
    OutlinedTextField(rate, { rate = it }, label = { Text(if (basis == "PERCENTAGE") "Brokerage percentage" else if (basis == "MANUAL") "Manual brokerage amount (₹)" else "Brokerage rate (₹)") }, modifier = Modifier.fillMaxWidth())
    Text("Calculated brokerage: " + paiseToRupees(amountPaise), style = MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("ESTIMATED", "INVOICED", "RECEIVED").forEach { value -> FilterChip(selected = status == value, onClick = { status = value }, label = { Text(value) }) }
    }
    OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        if (order != null && rate.isNotBlank() && amountPaise >= 0) scope.launch {
            val storedRate = if (basis == "PERCENTAGE") ((rate.toDoubleOrNull() ?: 0.0) * 100).toLong() else ratePaise
            val row = BrokerageRecordEntity(UUID.randomUUID().toString(),order.id,basis,storedRate,amountPaise,status,todayBusiness(),note,System.currentTimeMillis())
            dao.saveBrokerageRecord(row)
            val payload = JSONObject().put("id",row.id).put("orderId",row.orderId).put("basis",row.basis).put("rate",row.rate).put("amountPaise",row.amountPaise).put("status",row.status).put("earnedDate",row.earnedDate).put("note",row.note).put("createdAt",row.createdAt)
            dao.queueSyncEvent("brokerage",row.id,"UPSERT",payload.toString())
            dao.saveAuditEvent(AuditEventEntity(UUID.randomUUID().toString(),"brokerage",row.id,"UPSERT","Owner",System.currentTimeMillis(),afterJson=payload.toString()))
            onSaved("Brokerage recorded for order #" + order.id)
            rate = ""; note = ""
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = order != null && rate.isNotBlank()) { Text("Save brokerage") }
    Text("Recorded brokerage", style = MaterialTheme.typography.titleMedium)
    records.take(40).forEach { row ->
        val customer = orders.firstOrNull { it.id == row.orderId }?.customer ?: "Order #" + row.orderId
        ListItem(headlineContent = { Text(customer + " • " + paiseToRupees(row.amountPaise)) }, supportingContent = { Text(row.basis + " • " + row.status + " • " + row.earnedDate) })
    }
}
