package `in`.binkgo.atria.ui.money

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.MonthSummary
import `in`.binkgo.atria.ledger.BalanceTotal
import `in`.binkgo.atria.ledger.Money

/**
 * The Money tab: this month at a glance, what needs paying, every bill, and a
 * row through to udhar. Savings goals will add a section here later.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyScreen(
    state: MoneyUiState,
    onRefresh: () -> Unit,
    onOpenBill: (Bill) -> Unit,
    onPay: (Bill) -> Unit,
    onAdd: () -> Unit,
    /** Udhar balances live on Today; this row goes there rather than duplicating them. */
    onOpenUdhar: () -> Unit,
    padding: PaddingValues,
) {
    Box(Modifier.fillMaxSize().padding(padding)) {
        PullToRefreshBox(
            isRefreshing = state.loading && state.loadedOnce,
            onRefresh = onRefresh,
            // Inset out here, as on Today, so the refresh indicator is visible.
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Column(
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    // Room at the bottom so the last row clears the FAB.
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Money", style = MaterialTheme.typography.headlineMedium)

                if (state.loading && !state.loadedOnce) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                    return@Column
                }

                state.error?.let { message ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRefresh) { Text("Try again") }
                    }
                }

                state.month?.let { MonthCard(it) }

                val dueSoon = state.dueSoon
                if (dueSoon.isNotEmpty()) {
                    MoneySectionLabel("Due soon")
                    dueSoon.forEach { bill -> BillRow(bill, onOpen = { onOpenBill(bill) }, onPay = { onPay(bill) }) }
                }

                val active = state.active
                if (active.isNotEmpty()) {
                    MoneySectionLabel("All bills")
                    active.forEach { bill -> BillRow(bill, onOpen = { onOpenBill(bill) }, onPay = null) }
                }

                val paid = state.paid
                if (paid.isNotEmpty()) {
                    MoneySectionLabel("Paid")
                    paid.forEach { bill -> BillRow(bill, onOpen = { onOpenBill(bill) }, onPay = null) }
                }

                if (state.isEmpty) {
                    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No bills yet.", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Add rent, an EMI, electricity or a subscription and Atria reminds you before each one is due.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                UdharRow(totals = state.udhar, loaded = state.udharLoaded, error = state.udharError, onClick = onOpenUdhar)
            }
        }

        ExtendedFloatingActionButton(
            onClick = onAdd,
            shape = MaterialTheme.shapes.large,
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Add bill") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        )
    }
}

@Composable
private fun MonthCard(month: MonthSummary) {
    Column(
        Modifier.fillMaxWidth()
            .padding(top = 12.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp)
    ) {
        Text(
            "This month",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Due", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Money.formatShort(month.dueMinor, month.currency), style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.weight(1f)) {
                Text("Paid", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    Money.formatShort(month.paidMinor, month.currency),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        if (month.unknownCount > 0) {
            Text(
                if (month.unknownCount == 1) "Plus 1 bill that varies" else "Plus ${month.unknownCount} bills that vary",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun UdharRow(totals: List<BalanceTotal>, loaded: Boolean, error: String?, onClick: () -> Unit) {
    MoneySectionLabel("Udhar")
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (!loaded) {
            if (error == null) Text("Loading balances…", style = MaterialTheme.typography.bodyMedium)
        } else if (totals.isEmpty()) {
            Text("All square", style = MaterialTheme.typography.bodyMedium)
        } else {
            totals.forEach { total ->
                Text(
                    "Owed to you ${Money.formatShort(total.owedToYou, total.currency)} · " +
                        "You owe ${Money.formatShort(total.owedByYou, total.currency)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Text(
            "See who on Today",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
