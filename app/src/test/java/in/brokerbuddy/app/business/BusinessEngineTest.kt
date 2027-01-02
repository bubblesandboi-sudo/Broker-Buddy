package `in`.brokerbuddy.app.business

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BusinessEngineTest {
    @Test fun ledgerUsesDebitCreditAndStableDateOrder() {
        val day = LocalDate.parse("2027-01-01")
        val rows = BusinessEngine.runningLedger(listOf(
            LedgerEntry("2","c","Customer",PartyKind.CUSTOMER,day,LedgerDirection.CREDIT,Paise(300)),
            LedgerEntry("1","c","Customer",PartyKind.CUSTOMER,day,LedgerDirection.DEBIT,Paise(1000))
        ))
        assertEquals(listOf(1000L,700L), rows.map { it.balance.value })
    }

    @Test fun ageingUsesFiveBucketsAndOpenBalanceOnly() {
        val today = LocalDate.parse("2027-01-31")
        val invoices = listOf(
            InvoiceBalance("a",today.minusDays(5),null,Paise(1000),Paise(200)),
            InvoiceBalance("b",today.minusDays(20),null,Paise(2000),Paise.ZERO),
            InvoiceBalance("c",today.minusDays(80),null,Paise(3000),Paise.ZERO)
        )
        val result = BusinessEngine.ageing(invoices,today)
        assertEquals(800L,result.current.value)
        assertEquals(2000L,result.days16to30.value)
        assertEquals(3000L,result.over60.value)
    }

    @Test fun receiptAllocationCannotOverAllocateOrExceedInvoice() {
        val allocations = listOf(ReceiptAllocation("r","o",Paise(700)))
        BusinessEngine.validateAllocations(Paise(1000),allocations,"r",mapOf("o" to Paise(800)))
        try {
            BusinessEngine.validateAllocations(Paise(1000),allocations,"r",mapOf("o" to Paise(600)))
            fail("Expected over-allocation rejection")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun brokerageSupportsPerBagAndPercentage() {
        assertEquals(1500L,BusinessEngine.brokerage(BrokerageRule(BrokerageBasis.PER_BAG,50),30,900,Paise(900000)).value)
        assertEquals(9000L,BusinessEngine.brokerage(BrokerageRule(BrokerageBasis.PERCENTAGE,100),30,900,Paise(900000)).value)
    }

    @Test fun dispatchPlannerExcludesDispatchedAndDeliveredAndHonoursPartialLoads() {
        val orders = listOf(
            DispatchableOrder("a",100,30_000,40,DispatchState.PARTIALLY_DISPATCHED),
            DispatchableOrder("b",50,30_000,0,DispatchState.DISPATCHED),
            DispatchableOrder("c",10,30_000,0,DispatchState.PENDING)
        )
        assertEquals(2100.0,BusinessEngine.pendingMillKg(orders),0.001)
        val load = BusinessEngine.loadCheck(VehicleCapacity("MH-15-AB-1234",2000.0),orders)
        assertTrue(load.overloaded)
    }

    @Test fun contributionDeductsAllDirectCosts() {
        val order = OrderEconomics("o",Paise(10000),Paise(7000),Paise(500),Paise(1000),Paise(500),Paise(250))
        assertEquals(1250L,order.netContribution.value)
    }
}
