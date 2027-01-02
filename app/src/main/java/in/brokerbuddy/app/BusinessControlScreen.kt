package `in`.brokerbuddy.app

import androidx.compose.foundation.layout.*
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
    val expenses by businessDao.observeExpenses().collectAsState(initial = emptyList())
    val vehicles by businessDao.observeVehicles().collectAsState(initial = emptyList())
    val quotes by businessDao.observeMillQuotes().collectAsState(initial = emptyList())
    val audit by businessDao.observeAuditEvents().collectAsState(initial = emptyList())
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
            listOf("Overview", "Parties", "Purchases", "Expenses", "Fleet", "Dispatch", "Rates", "Audit").forEachIndexed { index, label ->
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
                    val receivable = (salesPaise - receiptsPaise).coerceAtLeast(0)
                    val payable = (purchasesPaise - millPaidPaise).coerceAtLeast(0)
                    Text("Financial position", style = MaterialTheme.typography.titleLarge)
                    BusinessMetricCard("Recorded customer sales", paiseToRupees(salesPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Customer receipts", paiseToRupees(receiptsPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Estimated receivables", paiseToRupees(receivable), Modifier.fillMaxWidth())
                    BusinessMetricCard("Recorded mill purchases", paiseToRupees(purchasesPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Recorded mill payments", paiseToRupees(millPaidPaise), Modifier.fillMaxWidth())
                    BusinessMetricCard("Estimated mill payables", paiseToRupees(payable), Modifier.fillMaxWidth())
                    BusinessMetricCard("Recorded operating expenses", paiseToRupees(expensesPaise), Modifier.fillMaxWidth())
                    Text("These are provisional totals from the records currently entered. Allocate receipts to orders and enter all supplier invoices and payments before relying on balances. Brokerage income is not included in profit until its recognition rules and related costs are recorded.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Quick status", style = MaterialTheme.typography.titleMedium)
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
                7 -> {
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
    quotes.take(40).forEach{ListItem(headlineContent={Text("${it.millName} • ${it.grain} / ${it.brand}")},supportingContent={Text("${paiseToRupees(it.ratePaisePerKg)} per kg • ${it.quotedOn} • valid to ${it.validUntil.ifBlank{"—"}}")})}
}
