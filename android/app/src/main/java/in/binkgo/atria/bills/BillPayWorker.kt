package `in`.binkgo.atria.bills

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.ui.contacts.localIsoDate
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.MessageDigest

/**
 * Posts one payment — the expected amount, paid today — for the bill a
 * reminder named, then replaces the reminder with "Rent marked paid".
 *
 * A 409 counts as success: the bill *is* paid, whether by this tap, an earlier
 * one, or the app. Unique work keyed on bill and occurrence, with KEEP, so a
 * double tap enqueues one request.
 */
class BillPayWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val billId = inputData.getString(KEY_BILL_ID) ?: return Result.failure()
        val dueOn = inputData.getString(KEY_DUE_ON) ?: return Result.failure()
        val amount = inputData.getLong(KEY_AMOUNT, 0L).takeIf { it > 0 } ?: return Result.failure()
        val name = inputData.getString(KEY_NAME).orEmpty()
        val session = inputData.getString(KEY_SESSION) ?: return Result.failure()
        val paidOn = inputData.getString(KEY_PAID_ON) ?: return Result.failure()
        val api = AppGraph.api(applicationContext)
        // A pending action must never survive signing out or switching servers.
        if (sessionKey(api) != session) return Result.failure()

        val result =
            try {
                BillsRepository(api)
                    .pay(billId, dueOn, paidOn = paidOn, amountMinor = amount, note = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                Log.w(TAG, "could not mark bill paid", t)
                PayResult.Failed
            }

        // A response racing a sign-out must not reveal the previous account's bill.
        if (sessionKey(api) != session) return Result.failure()

        return when (result) {
            PayResult.Paid, PayResult.AlreadyPaid -> {
                BillNotifications.markedPaid(applicationContext, name)
                Result.success()
            }
            PayResult.Failed ->
                if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                    Result.retry()
                } else {
                    BillNotifications.couldNotMarkPaid(applicationContext, name)
                    Result.failure()
                }
        }
    }

    companion object {
        private const val TAG = "BillPayWorker"
        private const val MAX_ATTEMPTS = 3
        private const val KEY_BILL_ID = "bill_id"
        private const val KEY_DUE_ON = "due_on"
        private const val KEY_AMOUNT = "amount_minor"
        private const val KEY_NAME = "name"
        private const val KEY_SESSION = "session"
        private const val KEY_PAID_ON = "paid_on"

        /**
         * Bind work to the server and login that produced the reminder, without
         * persisting credentials in WorkManager. Expiry metadata and session-cache
         * cookies are excluded because refreshing them does not change accounts.
         */
        internal fun sessionKey(api: ApiClient): String? {
            val url = "${api.baseUrl.trimEnd('/')}/api/bills".toHttpUrl()
            val tokens = api.http.cookieJar.loadForRequest(url)
                .filter { it.name.endsWith("session_token") }
                .sortedBy { it.name }
            if (tokens.isEmpty()) return null
            val identity = url.toString() + tokens.joinToString { "${it.name}=${it.value}" }
            return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }

        fun enqueue(
            context: Context,
            billId: String,
            dueOn: String,
            amountMinor: Long,
            name: String,
            session: String? = sessionKey(AppGraph.api(context)),
        ) {
            if (session == null || sessionKey(AppGraph.api(context)) != session) return
            val data =
                Data.Builder()
                    .putString(KEY_BILL_ID, billId)
                    .putString(KEY_DUE_ON, dueOn)
                    .putLong(KEY_AMOUNT, amountMinor)
                    .putString(KEY_NAME, name)
                    .putString(KEY_SESSION, session)
                    // Offline work can wait past midnight; record when the user paid.
                    .putString(KEY_PAID_ON, localIsoDate())
                    .build()
            val request =
                OneTimeWorkRequestBuilder<BillPayWorker>()
                    .setInputData(data)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("bill-pay-$session-$billId-$dueOn", ExistingWorkPolicy.KEEP, request)
        }
    }
}
