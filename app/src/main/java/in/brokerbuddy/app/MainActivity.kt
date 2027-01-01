package `in`.brokerbuddy.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.room.Room
import `in`.brokerbuddy.app.data.BrokerDatabase
import `in`.brokerbuddy.app.data.RoomBrokerRepository
import `in`.brokerbuddy.app.domain.BrokerRepository
import java.text.NumberFormat
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val database = Room.databaseBuilder(applicationContext, BrokerDatabase::class.java, "broker-buddy.db").build()
        setContent { BrokerBuddyApp(RoomBrokerRepository(database.brokerDao())) }
    }
}

private enum class AppTab(val title: String, val marathi: String) {
    HOME("Overview", "आढावा"), ORDERS("Orders", "ऑर्डर्स"), PAYMENTS("Payments", "पेमेंट्स"), MILLS("Mills", "मिल्स"), DISPATCH("Dispatch", "डिस्पॅच"), MORE("More", "अधिक")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrokerBuddyApp(repository: BrokerRepository) {
    var tab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var marathi by rememberSaveable { mutableStateOf(false) }
    var dark by rememberSaveable { mutableStateOf(false) }
    val orders by repository.observeOrders().collectAsState(initial = emptyList())
    val payments by repository.observePayments().collectAsState(initial = emptyList())
    val mills by repository.observeMills().collectAsState(initial = emptyList())
    val scheme = if (dark) darkColorScheme() else lightColorScheme()

    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Broker Buddy") },
                    actions = {
                        TextButton(onClick = { marathi = !marathi }) { Text(if (marathi) "English" else "मराठी") }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    listOf(AppTab.HOME, AppTab.ORDERS, AppTab.PAYMENTS, AppTab.MILLS, AppTab.MORE).forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = { Icon(when (item) {
                                AppTab.HOME -> Icons.Default.Dashboard
                                AppTab.ORDERS -> Icons.Default.ReceiptLong
                                AppTab.PAYMENTS -> Icons.Default.Payments
                                AppTab.MILLS -> Icons.Default.Factory
                                else -> Icons.Default.MoreHoriz
                            }, contentDescription = null) },
                            label = { Text(if (marathi) item.marathi else item.title) }
                        )
                    }
                }
            }
        ) { padding ->
            when (tab) {
                AppTab.HOME -> DashboardScreen(orders.size, payments.size, mills.size, marathi, Modifier.padding(padding))
                AppTab.ORDERS -> PlaceholderScreen(if (marathi) "ऑर्डर्स" else "Orders", "Order entry, multi-brand lines, filters and status controls", Modifier.padding(padding))
                AppTab.PAYMENTS -> PlaceholderScreen(if (marathi) "पेमेंट्स" else "Payments", "Customer receipts, outstanding balances and transaction history", Modifier.padding(padding))
                AppTab.MILLS -> PlaceholderScreen(if (marathi) "मिल्स" else "Mills", "Mill-scoped grains, brands and pending tonnage", Modifier.padding(padding))
                AppTab.DISPATCH -> PlaceholderScreen(if (marathi) "डिस्पॅच" else "Dispatch", "Truck planning and dispatch register", Modifier.padding(padding))
                AppTab.MORE -> SettingsScreen(marathi, dark, { marathi = it }, { dark = it }, Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun DashboardScreen(orderCount: Int, paymentCount: Int, millCount: Int, marathi: Boolean, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(if (marathi) "व्यवसायाचा आढावा" else "Business overview", style = MaterialTheme.typography.headlineSmall)
            Text(if (marathi) "तुमच्या ब्रोकरेजचे एकत्रित चित्र" else "A clear view of your brokerage activity", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(if (marathi) "ऑर्डर्स" else "Orders", orderCount.toString(), Modifier.weight(1f))
                MetricCard(if (marathi) "मिल्स" else "Mills", millCount.toString(), Modifier.weight(1f))
            }
        }
        item { MetricCard(if (marathi) "पेमेंट व्यवहार" else "Payment transactions", paymentCount.toString(), Modifier.fillMaxWidth()) }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (marathi) "काम सुरू करण्यासाठी" else "Build status", style = MaterialTheme.typography.titleMedium)
                    Text(if (marathi) "मूलभूत डेटाबेस आणि नेव्हिगेशन तयार आहे. पुढील टप्प्यात ऑर्डर, पेमेंट, मिल आणि डिस्पॅच कार्यप्रवाह जोडले जातील." else "The clean database foundation and navigation are in place. The next implementation stage adds the complete order, payment, mill and dispatch workflows.")
                }
            }
        }
    }
}

@Composable
private fun MetricCard(title: String, value: String, modifier: Modifier = Modifier) {
    ElevatedCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun PlaceholderScreen(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Feature module scaffold", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SettingsScreen(marathi: Boolean, dark: Boolean, onLanguage: (Boolean) -> Unit, onDark: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(if (marathi) "सेटिंग्ज" else "Settings", style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(if (marathi) "मराठी भाषा" else "Marathi interface")
            Switch(checked = marathi, onCheckedChange = onLanguage)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(if (marathi) "डार्क मोड" else "Dark mode")
            Switch(checked = dark, onCheckedChange = onDark)
        }
        Text(if (marathi) "बॅकअप आणि पुनर्संचयित सुविधा पुढील टप्प्यात जोडली जाईल." else "Backup and restore will be added as part of the data-management module.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
