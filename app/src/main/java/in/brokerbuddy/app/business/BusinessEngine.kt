package `in`.brokerbuddy.app.business

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max

/** All monetary values in this package are integer paise. Never use Double for money. */
@JvmInline value class Paise(val value: Long) {
    operator fun plus(other: Paise) = Paise(Math.addExact(value, other.value))
    operator fun minus(other: Paise) = Paise(Math.subtractExact(value, other.value))
    operator fun unaryMinus() = Paise(-value)
    fun nonNegative() = Paise(max(0L, value))
    companion object { val ZERO = Paise(0) }
}

enum class PartyKind { CUSTOMER, MILL, TRANSPORTER, OTHER }
enum class LedgerDirection { DEBIT, CREDIT }
enum class BrokerageBasis { PER_BAG, PER_QUINTAL, PER_TONNE, PERCENTAGE, MANUAL }
enum class DispatchState { PENDING, PARTIALLY_DISPATCHED, DISPATCHED, DELIVERED, CANCELLED }

data class LedgerEntry(
    val id: String,
    val partyId: String,
    val partyName: String,
    val partyKind: PartyKind,
    val date: LocalDate,
    val direction: LedgerDirection,
    val amount: Paise,
    val reference: String = "",
    val orderId: String? = null,
    val note: String = ""
) {
    init { require(id.isNotBlank() && partyId.isNotBlank()); require(amount.value >= 0) }
    /** Positive balance means the party owes the business; negative means the business owes them. */
    val signedAmount: Paise get() = if (direction == LedgerDirection.DEBIT) amount else -amount
}

data class RunningLedgerRow(val entry: LedgerEntry, val balance: Paise)
data class AgeingBuckets(
    val current: Paise, val days8to15: Paise, val days16to30: Paise,
    val days31to60: Paise, val over60: Paise
) { val total = current + days8to15 + days16to30 + days31to60 + over60 }

data class InvoiceBalance(val orderId: String, val invoiceDate: LocalDate, val dueDate: LocalDate?, val amount: Paise, val allocated: Paise) {
    val outstanding: Paise get() = (amount - allocated).nonNegative()
}

data class ReceiptAllocation(val receiptId: String, val orderId: String, val amount: Paise) {
    init { require(receiptId.isNotBlank() && orderId.isNotBlank() && amount.value > 0) }
}

data class BrokerageRule(val basis: BrokerageBasis, val rate: Long, val manualAmount: Paise = Paise.ZERO) {
    init { require(rate >= 0 && manualAmount.value >= 0) }
}

data class OrderEconomics(
    val orderId: String,
    val customerSale: Paise,
    val millPurchase: Paise,
    val brokerage: Paise,
    val freight: Paise = Paise.ZERO,
    val hamali: Paise = Paise.ZERO,
    val otherCosts: Paise = Paise.ZERO
) {
    val grossSpread: Paise get() = customerSale - millPurchase
    val netContribution: Paise get() = grossSpread + brokerage - freight - hamali - otherCosts
}

data class DispatchableOrder(val orderId: String, val orderedBags: Int, val bagWeightGrams: Long, val alreadyDispatchedBags: Int, val state: DispatchState) {
    init { require(orderedBags >= 0 && bagWeightGrams > 0 && alreadyDispatchedBags in 0..orderedBags) }
    val remainingBags: Int get() = (orderedBags - alreadyDispatchedBags).coerceAtLeast(0)
    val remainingWeightKg: Double get() = remainingBags.toLong() * bagWeightGrams / 1_000.0
}

data class VehicleCapacity(val registration: String, val legalPayloadKg: Double) {
    init { require(registration.isNotBlank() && legalPayloadKg > 0) }
}
data class LoadCheck(val totalKg: Double, val capacityKg: Double, val remainingKg: Double, val overloaded: Boolean)

data class MillQuote(val millId: String, val millName: String, val grain: String, val brand: String, val ratePaisePerKg: Long, val quotedOn: LocalDate, val validUntil: LocalDate? = null, val stockAvailable: Boolean? = null, val minimumBags: Int? = null)

data class CustomerActivity(val customerId: String, val customerName: String, val month: LocalDate, val orderCount: Int, val bags: Int, val sales: Paise)
data class CashForecastLine(val date: LocalDate, val expectedReceipts: Paise, val expectedPayments: Paise) { val net: Paise get() = expectedReceipts - expectedPayments }
data class CreditAssessment(val outstanding: Paise, val creditLimit: Paise?, val overdue: Paise, val exceedsLimit: Boolean, val overdueWarning: Boolean)
data class AuditEvent(val id: String, val entityType: String, val entityId: String, val action: String, val actorId: String, val occurredAt: Long, val beforeJson: String?, val afterJson: String?, val reason: String)

object BusinessEngine {
    fun runningLedger(entries: List<LedgerEntry>): List<RunningLedgerRow> {
        var balance = Paise.ZERO
        return entries.sortedWith(compareBy<LedgerEntry> { it.date }.thenBy { it.id }).map {
            balance += it.signedAmount
            RunningLedgerRow(it, balance)
        }
    }

    fun ageing(invoices: List<InvoiceBalance>, asOf: LocalDate): AgeingBuckets {
        var current = Paise.ZERO; var d8 = Paise.ZERO; var d16 = Paise.ZERO; var d31 = Paise.ZERO; var d60 = Paise.ZERO
        invoices.forEach { invoice ->
            val due = invoice.dueDate ?: invoice.invoiceDate
            val days = ChronoUnit.DAYS.between(due, asOf)
            when {
                days <= 7 -> current += invoice.outstanding
                days <= 15 -> d8 += invoice.outstanding
                days <= 30 -> d16 += invoice.outstanding
                days <= 60 -> d31 += invoice.outstanding
                else -> d60 += invoice.outstanding
            }
        }
        return AgeingBuckets(current, d8, d16, d31, d60)
    }

    /** Allocates a receipt in the caller-provided order; rejects over-allocation and duplicate targets. */
    fun validateAllocations(receiptAmount: Paise, allocations: List<ReceiptAllocation>, receiptId: String, balances: Map<String, Paise>) {
        require(receiptAmount.value > 0) { "Receipt must be greater than zero." }
        require(allocations.all { it.receiptId == receiptId }) { "Allocation references a different receipt." }
        require(allocations.map { it.orderId }.distinct().size == allocations.size) { "An order can appear only once per receipt." }
        require(allocations.sumOf { it.amount.value } <= receiptAmount.value) { "Allocations exceed the receipt amount." }
        allocations.forEach { require(it.amount.value <= (balances[it.orderId]?.value ?: 0L)) { "Allocation exceeds the outstanding balance for order ${it.orderId}." } }
    }

    fun brokerage(rule: BrokerageRule, bags: Int, totalKg: Long, saleAmount: Paise): Paise {
        require(bags >= 0 && totalKg >= 0 && saleAmount.value >= 0)
        return when (rule.basis) {
            BrokerageBasis.PER_BAG -> Paise(Math.multiplyExact(rule.rate, bags.toLong()))
            BrokerageBasis.PER_QUINTAL -> Paise(Math.multiplyExact(rule.rate, totalKg) / 100L)
            BrokerageBasis.PER_TONNE -> Paise(Math.multiplyExact(rule.rate, totalKg) / 1000L)
            BrokerageBasis.PERCENTAGE -> Paise(Math.multiplyExact(saleAmount.value, rule.rate) / 10_000L)
            BrokerageBasis.MANUAL -> rule.manualAmount
        }
    }

    fun loadCheck(vehicle: VehicleCapacity, orders: List<DispatchableOrder>): LoadCheck {
        val kg = orders.filter { it.state == DispatchState.PENDING || it.state == DispatchState.PARTIALLY_DISPATCHED }.sumOf { it.remainingWeightKg }
        return LoadCheck(kg, vehicle.legalPayloadKg, vehicle.legalPayloadKg - kg, kg > vehicle.legalPayloadKg)
    }

    /** Pending mill planning counts only undispatched quantities; dispatched/delivered orders are excluded. */
    fun pendingMillKg(orders: List<DispatchableOrder>): Double = orders
        .filter { it.state == DispatchState.PENDING || it.state == DispatchState.PARTIALLY_DISPATCHED }
        .sumOf { it.remainingWeightKg }

    fun rateComparison(quotes: List<MillQuote>): List<MillQuote> = quotes
        .filter { it.ratePaisePerKg >= 0 }
        .sortedWith(compareBy<MillQuote> { it.grain.lowercase() }.thenBy { it.brand.lowercase() }.thenBy { it.ratePaisePerKg })

    fun creditAssessment(outstanding: Paise, creditLimit: Paise?, overdue: Paise): CreditAssessment =
        CreditAssessment(outstanding, creditLimit, overdue, creditLimit != null && outstanding.value > creditLimit.value, overdue.value > 0)

    fun customerTrend(rows: List<CustomerActivity>): Map<String, Pair<Int, Int>> {
        return rows.groupBy { it.customerId }.mapValues { (_, activity) ->
            val sorted = activity.sortedBy { it.month }
            val recent = sorted.takeLast(3).sumOf { it.bags }
            val previous = sorted.dropLast(3).takeLast(3).sumOf { it.bags }
            previous to recent
        }
    }

    fun cashForecast(lines: List<CashForecastLine>): List<CashForecastLine> =
        lines.groupBy { it.date }.map { (date, rows) ->
            CashForecastLine(date, Paise(rows.sumOf { it.expectedReceipts.value }), Paise(rows.sumOf { it.expectedPayments.value }))
        }.sortedBy { it.date }

    fun contribution(orders: List<OrderEconomics>): Paise = Paise(orders.sumOf { it.netContribution.value })
}
