package `in`.brokerbuddy.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.brokerbuddy.app.business.Paise
import java.util.Locale

private fun rupees(value: Double): String = "₹" + "%,.2f".format(Locale("en", "IN"), value)

@Composable
fun BusinessInsightsScreen(
    orders: List<OrderEntity>,
    payments: List<PaymentEntity>,
    onBack: () -> Unit
) {
    val receivedByOrder = remember(payments) {
        payments.filter { it.partyType == "CUSTOMER_RECEIPT" }
            .groupBy { it.orderId }.mapValues { (_, rows) -> rows.sumOf { it.amount } }
    }
    val sales = remember(orders) { orders.sumOf { it.amount } }
    val received = remember(payments) { payments.filter { it.partyType == "CUSTOMER_RECEIPT" }.sumOf { it.amount } }
    val millPayments = remember(payments) { payments.filter { it.partyType == "MILL_PAYMENT" }.sumOf { it.amount } }
    val outstanding = remember(orders, receivedByOrder) {
        orders.sumOf { (it.amount - (receivedByOrder[it.id] ?: 0.0)).coerceAtLeast(0.0) }
    }
    val pending = orders.count { it.deliveryStatus.equals("Pending", true) }
    val dispatched = orders.count { it.deliveryStatus.equals("Dispatched", true) }
    val delivered = orders.count { it.deliveryStatus.equals("Delivered", true) }
    val totalKg = orders.sumOf { it.totalKg }
    val customerSales = remember(orders) { orders.groupBy { it.customer }.mapValues { (_, rows) -> rows.sumOf { it.amount } }.toList().sortedByDescending { it.second }.take(8) }
    val millVolume = remember(orders) {
        orders.groupBy { it.millName.ifBlank { it.brandMill }.ifBlank { "Unspecified mill" } }
            .mapValues { (_, rows) -> rows.filter { it.deliveryStatus.equals("Pending", true) }.sumOf { it.totalKg } }
            .toList().sortedByDescending { it.second }.take(8)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back to settings") }
            Column(Modifier.weight(1f)) {
                Text("Business intelligence", style = MaterialTheme.typography.headlineSmall)
                Text("Lifetime figures from saved records", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            item {
                Text("Financial position", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard("Customer sales", rupees(sales), Modifier.weight(1f))
                    MetricCard("Collected", rupees(received), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard("Receivables", rupees(outstanding), Modifier.weight(1f))
                    MetricCard("Mill payments made", rupees(millPayments), Modifier.weight(1f))
                }
                Text("Mill payments shown are recorded cash outflows, not the amount still payable to mills. Purchase invoices and supplier balances are not yet recorded separately.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("Operations", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard("Pending", pending.toString(), Modifier.weight(1f))
                    MetricCard("Dispatched", dispatched.toString(), Modifier.weight(1f))
                    MetricCard("Delivered", delivered.toString(), Modifier.weight(1f))
                }
                Text("Recorded quantity: ${"%.2f".format(Locale.US, totalKg / 1000.0)} MT across ${orders.size} orders", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
            item { HorizontalDivider(Modifier.padding(vertical = 4.dp)); Text("Top customers by recorded sales", style = MaterialTheme.typography.titleMedium) }
            items(customerSales, key = { it.first }) { (name, amount) ->
                ListItem(headlineContent = { Text(name) }, supportingContent = { Text(rupees(amount)) })
            }
            item { HorizontalDivider(Modifier.padding(vertical = 4.dp)); Text("Pending tonnage by mill", style = MaterialTheme.typography.titleMedium) }
            items(millVolume, key = { it.first }) { (name, kg) ->
                ListItem(headlineContent = { Text(name) }, supportingContent = { Text("${"%.3f".format(Locale.US, kg / 1000.0)} MT pending") })
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("Accounting completeness", style = MaterialTheme.typography.titleMedium)
                Text("Sales and customer receipts are available from existing records. True gross profit, brokerage earned, supplier payables, transport costs and net contribution cannot be calculated until mill purchase rates, brokerage terms and expense entries are captured independently. This screen deliberately does not label turnover as profit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    ElevatedCard(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}
