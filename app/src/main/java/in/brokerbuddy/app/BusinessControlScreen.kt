package `in`.brokerbuddy.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Focused WhatsApp workspace. Accounting, purchases, expenses and business
 * intelligence are intentionally not exposed in the app navigation.
 */
@Composable
fun BusinessControlScreen(
    businessDao: BusinessDao,
    orderDao: BrokerDao,
    orders: List<OrderEntity>,
    payments: List<PaymentEntity>,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val messages by businessDao.observeWhatsAppOutbox().collectAsState(initial = emptyList())
    var phone by remember { mutableStateOf("") }
    var template by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("en") }
    var parameters by remember { mutableStateOf("") }
    var optedIn by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("WhatsApp Business", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
            "Queue approved WhatsApp message templates. Messages are synchronised to the PC backend; sending requires a configured Meta Cloud API connection and recorded customer consent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(phone, { phone = it }, label = { Text("Customer mobile (international format)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(template, { template = it }, label = { Text("Approved Meta template name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(language, { language = it }, label = { Text("Template language code") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(parameters, { parameters = it }, label = { Text("Template parameters (comma separated)") }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = optedIn, onCheckedChange = { optedIn = it })
            Text("Customer has explicitly opted in")
        }
        Button(
            onClick = {
                val now = System.currentTimeMillis()
                val row = WhatsAppOutboxEntity(
                    id = UUID.randomUUID().toString(),
                    recipientPhone = phone.trim(),
                    templateName = template.trim(),
                    languageCode = language.trim().ifBlank { "en" },
                    parametersJson = JSONArray(parameters.split(",").map { it.trim() }).toString(),
                    optInRecorded = true,
                    createdAt = now,
                    updatedAt = now
                )
                scope.launch {
                    businessDao.saveWhatsAppMessage(row)
                    val payload = JSONObject()
                        .put("id", row.id)
                        .put("recipientPhone", row.recipientPhone)
                        .put("templateName", row.templateName)
                        .put("languageCode", row.languageCode)
                        .put("parametersJson", row.parametersJson)
                        .put("optInRecorded", true)
                        .put("status", row.status)
                        .put("createdAt", row.createdAt)
                        .put("updatedAt", row.updatedAt)
                    businessDao.queueSyncEvent("whatsapp_message", row.id, "UPSERT", payload.toString())
                    businessDao.saveAuditEvent(
                        AuditEventEntity(UUID.randomUUID().toString(), "whatsapp_message", row.id, "QUEUE", "Owner", now, afterJson = payload.toString())
                    )
                    notice = "WhatsApp template queued for synchronisation."
                    phone = ""
                    template = ""
                    parameters = ""
                    optedIn = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = phone.isNotBlank() && template.isNotBlank() && optedIn
        ) { Text("Queue WhatsApp template") }
        if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
        HorizontalDivider()
        Text("Recent messages", style = MaterialTheme.typography.titleMedium)
        if (messages.isEmpty()) {
            Text("No WhatsApp messages queued.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            messages.take(50).forEach { item ->
                ListItem(
                    headlineContent = { Text(item.templateName + " • " + item.recipientPhone) },
                    supportingContent = { Text(item.status + " • " + item.languageCode + if (item.lastError.isBlank()) "" else " • " + item.lastError) }
                )
                HorizontalDivider()
            }
        }
    }
}
