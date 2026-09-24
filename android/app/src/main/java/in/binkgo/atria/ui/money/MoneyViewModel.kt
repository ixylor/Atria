package `in`.binkgo.atria.ui.money

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.bills.AmountField
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillPayment
import `in`.binkgo.atria.bills.BillsRepository
import `in`.binkgo.atria.bills.PayResult
import `in`.binkgo.atria.ledger.LedgerRepository
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.ui.contacts.localIsoDate
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Money tab and everything it opens: detail, form and the pay dialog.
 *
 * One view model for all four because they are one conversation about the same
 * list — paying from the detail screen has to update the row behind it — and
 * the pay dialog is also opened from Today and from the reminder, so it lives
 * here rather than in any one screen.
 */
class MoneyViewModel internal constructor(
    application: Application,
    api: ApiClient,
    private val todayProvider: () -> String,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, AppGraph.api(application), ::localIsoDate)

    private val bills = BillsRepository(api)
    private val ledger = LedgerRepository(api)
    private var refreshJob: Job? = null
    private var historyJob: Job? = null
    private var lookupJob: Job? = null
    private var accountKey: String? = null

    /** A new session must never inherit bills or pending writes from the previous owner. */
    fun resetForAccount(ownerKey: String?) {
        if (accountKey == ownerKey) return
        accountKey = ownerKey
        viewModelScope.coroutineContext.cancelChildren()
        _state.value = MoneyUiState()
        _revision.value = 0
        if (ownerKey != null) refresh()
    }

    private val _state = MutableStateFlow(MoneyUiState())
    val state: StateFlow<MoneyUiState> = _state.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /** Bumped after every successful write, so Today's Bills section can re-read. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Re-reads with the phone's date, recomputed each time so midnight needs no relaunch. */
    fun refresh() {
        refreshJob?.cancel()
        val today = todayProvider()
        _state.update { it.copy(loading = true, today = today, error = null) }

        refreshJob = viewModelScope.launch {
            val billsCall = async { bills.list(today) }
            val udharCall = async { ledger.balances() }
            val view = billsCall.await()
            val udhar = udharCall.await()

            _state.update { s ->
                s.copy(
                    loading = false,
                    loadedOnce = true,
                    bills = view?.bills ?: s.bills,
                    month = view?.month ?: s.month,
                    udhar = udhar?.totals ?: s.udhar,
                    udharLoaded = udhar != null || s.udharLoaded,
                    udharError = if (udhar == null) "Couldn't load udhar balances" else null,
                    error = if (view == null) "Couldn't reach Atria" else null,
                    // An open detail follows the fresh list, so paying from it
                    // moves its "next due" on without reopening.
                    detail =
                        s.detail?.let { d ->
                            if (view == null) d else view.bills.firstOrNull { it.id == d.bill.id }?.let { d.copy(bill = it) }
                        },
                )
            }
        }
    }

    fun openDetail(bill: Bill) {
        _state.update { it.copy(detail = BillDetail(bill = bill, loading = true)) }
        loadPayments(bill.id)
    }

    fun closeDetail() {
        historyJob?.cancel()
        _state.update { it.copy(detail = null) }
    }

    private fun loadPayments(billId: String) {
        historyJob?.cancel()
        _state.update { s -> s.copy(detail = s.detail?.takeIf { it.bill.id == billId }?.copy(loading = true)) }
        historyJob = viewModelScope.launch {
            val history = bills.payments(billId)
            _state.update { s ->
                val d = s.detail
                if (d == null || d.bill.id != billId) {
                    s
                } else {
                    s.copy(
                        detail =
                            d.copy(
                                payments = history ?: d.payments,
                                loading = false,
                                error = if (history == null) "Couldn't load history" else null,
                            )
                    )
                }
            }
        }
    }

    fun startCreate() = _state.update { if (it.saving) it else it.copy(draft = BillDraft(firstDueOn = todayProvider())) }

    fun startEdit(bill: Bill) = _state.update { if (it.saving) it else it.copy(draft = BillDraft.from(bill)) }

    fun editDraft(draft: BillDraft) = _state.update { if (it.saving || it.draft?.id != draft.id) it else it.copy(draft = draft) }

    fun cancelDraft() = _state.update { if (it.saving) it else it.copy(draft = null) }

    fun saveDraft() {
        val current = _state.value
        val draft = current.draft ?: return
        val input = draft.toInput() ?: return
        if (current.saving) return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val ok = if (draft.id == null) bills.create(input) else bills.update(draft.id, input)
            _state.update {
                it.copy(
                    saving = false,
                    draft = if (ok) null else it.draft,
                    message = if (ok) null else "Couldn't save the bill",
                )
            }
            if (ok) changed()
        }
    }

    fun delete(bill: Bill) = deleteBill(bill.id, bill.name)

    /** Delete from the edit form, which holds the id but not the [Bill]. */
    fun deleteDraft() {
        val draft = _state.value.draft ?: return
        deleteBill(draft.id ?: return, draft.name.trim())
    }

    private fun deleteBill(id: String, name: String) {
        if (_state.value.saving || _state.value.pay?.saving == true) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val ok = bills.delete(id)
            _state.update {
                if (ok) {
                    it.copy(
                        saving = false,
                        detail = it.detail?.takeUnless { d -> d.bill.id == id },
                        draft = it.draft?.takeUnless { d -> d.id == id },
                        pay = it.pay?.takeUnless { p -> p.bill.id == id },
                        bills = it.bills.filterNot { b -> b.id == id },
                        message = "Deleted $name",
                    )
                } else {
                    it.copy(saving = false, message = "Couldn't delete the bill")
                }
            }
            if (ok) changed()
        }
    }

    fun startPay(bill: Bill) {
        if (_state.value.pay?.saving == true || _state.value.saving) return
        lookupJob?.cancel()
        val draft = PayDraft.start(bill, todayProvider()) ?: return
        _state.update { it.copy(pay = draft) }
    }

    /**
     * From the reminder. Always re-reads first: the notification was built at
     * nine this morning and the bill may have been paid, edited or deleted
     * since — and the id arrives in an intent any app could have sent.
     */
    fun startPayById(billId: String) {
        if (_state.value.pay?.saving == true || _state.value.saving) return
        lookupJob?.cancel()
        lookupJob = viewModelScope.launch {
            val today = todayProvider()
            val view = bills.list(today)
            // This lookup only opens the dialog. The tab's refresh owns its
            // list so competing responses cannot replace a newer summary.
            val bill = view?.bills?.firstOrNull { it.id == billId }
            when {
                view == null -> _state.update { it.copy(message = "Couldn't reach Atria") }
                bill == null -> _state.update { it.copy(message = "That bill is no longer there") }
                bill.nextDueOn == null -> _state.update { it.copy(message = "${bill.name} is already paid") }
                else -> _state.update { it.copy(pay = PayDraft.start(bill, today)) }
            }
        }
    }

    fun editPay(draft: PayDraft) = _state.update {
        val current = it.pay
        if (current == null || current.saving || current.alreadyPaid || current.bill.id != draft.bill.id || current.dueOn != draft.dueOn) it
        else it.copy(pay = draft)
    }

    fun cancelPay() {
        if (_state.value.pay?.saving == true) return
        lookupJob?.cancel()
        _state.update { it.copy(pay = null) }
    }

    fun confirmPay() {
        val pay = _state.value.pay ?: return
        val amount = (pay.amountField as? AmountField.Valid)?.minor ?: return
        if (!pay.canConfirm) return
        _state.update { it.copy(pay = pay.copy(saving = true, error = null)) }

        viewModelScope.launch {
            when (bills.pay(pay.bill.id, pay.dueOn, pay.paidOn, amount, pay.note)) {
                PayResult.Paid -> {
                    _state.update { it.copy(pay = null, message = "${pay.bill.name} marked paid") }
                    changed()
                }
                PayResult.AlreadyPaid -> {
                    _state.update { it.copy(pay = it.pay?.copy(saving = false, error = PayDraft.ALREADY_PAID)) }
                    changed()
                }
                PayResult.Failed ->
                    _state.update { it.copy(pay = it.pay?.copy(saving = false, error = "Couldn't save. Try again.")) }
            }
        }
    }

    /** Undo the latest payment, from the detail screen. */
    fun undo(payment: BillPayment) {
        val detail = _state.value.detail ?: return
        if (_state.value.saving || detail.loading || detail.payments?.firstOrNull()?.id != payment.id) return
        val billId = detail.bill.id
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val ok = bills.undo(billId, payment.id)
            _state.update { it.copy(saving = false) }
            if (ok) {
                changed()
            } else {
                _state.update { it.copy(message = "Couldn't undo") }
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    /**
     * Cancel an older refresh after a write: its response may predate the
     * payment and must not replace the newly paid state.
     */
    private fun changed() {
        _revision.update { it + 1 }
        refresh()
        _state.value.detail?.let { loadPayments(it.bill.id) }
    }
}
