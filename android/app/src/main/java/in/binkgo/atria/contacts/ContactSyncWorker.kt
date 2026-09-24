package `in`.binkgo.atria.contacts

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import `in`.binkgo.atria.AppGraph

/**
 * Sends the phone's address book to the server, and keeps it current.
 *
 * Deliberately *not* a foreground service, unlike `BackupWorker`. That one
 * moves gigabytes and must survive with the app closed, which is what buys it a
 * notification, a `dataSync` service type and Android 15's six-hour budget.
 * This one is a JSON round trip measured in kilobytes and finishing in seconds,
 * so it needs none of that machinery — no notification, no channel, no
 * foreground promotion. A plain `CoroutineWorker` running inside WorkManager's
 * ordinary execution window is the right size for the job, and it keeps contact
 * sync out of the user's notification shade where it would only be noise.
 *
 * Two passes over the wire, not one. [ContactsRepository.planSync] sends a hash
 * per contact and gets back only the keys the server does not already have at
 * that hash, and only those contacts are then sent in full. On a normal phone
 * the second pass is empty, so a daily sync costs one small request.
 *
 * Photos are not synced here, and that is a decision rather than an omission.
 * Uploading one needs the server's contact id, and `/sync` currently answers
 * with counts rather than the ids it created. Rather than invent an endpoint to
 * look them up, photo sync waits until `/sync` returns ids; the photo
 * fingerprint is already part of [ContactHash], so once it does, the contacts
 * whose pictures changed are exactly the ones the plan already reports as
 * stale.
 */
class ContactSyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext

        // Not a failure and not worth retrying: no amount of backoff grants a
        // permission. The next run after the user allows it does the work.
        if (!DeviceContacts.granted(context)) return Result.success()

        val deviceId = DeviceIdStore.get(context)
        val contacts = DeviceContacts.read(context, deviceId)
        if (contacts.isEmpty()) return Result.success()

        val repo = ContactsRepository(AppGraph.api(context))
        val entries = contacts.map { SyncEntry(it.sourceKey, ContactHash.of(it)) }

        val force = inputData.getBoolean(KEY_FORCE, false)

        val staleKeys =
            if (force) {
                // "Resync everything": the hashes are ignored rather than
                // consulted, which is what makes this a complete repair for a
                // hash the two sides disagree about. Skipping the plan call
                // also saves a request that could only answer "none".
                entries.map { it.sourceKey }.toSet()
            } else {
                val planned =
                    try {
                        repo.planSync(entries)
                    } catch (t: Throwable) {
                        Log.w(TAG, "plan failed", t)
                        return Result.retry()
                    }
                // Null is "the server did not answer" — offline, or a lapsed
                // session. Retry, because the address book is unchanged and the
                // same request will work later.
                planned?.stale?.toSet() ?: return Result.retry()
            }

        val stale = contacts.filter { it.sourceKey in staleKeys }

        // What the backup page shows once this finishes. Everything the plan
        // did not ask for is, by definition, already on the server unchanged.
        var created = 0
        var updated = 0
        var skipped = 0
        var alreadyBackedUp = contacts.size - stale.size
        fun summary() =
            workDataOf(
                OUT_TOTAL to contacts.size,
                OUT_CREATED to created,
                OUT_UPDATED to updated,
                OUT_SKIPPED to skipped,
                OUT_ALREADY to alreadyBackedUp,
            )

        if (stale.isEmpty()) return Result.success(summary())

        // Batched so one push is a request the server can hold in memory and a
        // phone on a slow connection can finish. A partial run is safe: the
        // batches already accepted are recorded server-side, so a retry after a
        // failure mid-way re-plans and sends only what is still missing.
        for ((index, batch) in stale.chunked(BATCH_SIZE).withIndex()) {
            setProgress(
                workDataOf(PROGRESS_DONE to index * BATCH_SIZE, PROGRESS_OF to stale.size)
            )
            val result =
                try {
                    repo.pushSync(
                        contacts = batch.map { it.toContactInput() },
                        keys = batch.map { SyncEntry(it.sourceKey, ContactHash.of(it)) },
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "push failed", t)
                    return Result.retry()
                }

            if (result == null) return Result.retry()

            created += result.created
            updated += result.updated
            skipped += result.skipped
            alreadyBackedUp += result.alreadyBackedUp
        }

        return Result.success(summary())
    }

    companion object {
        const val UNIQUE_NAME = "contact-sync"
        const val PERIODIC_NAME = "contact-sync-periodic"
        const val KEY_FORCE = "force"

        const val PROGRESS_DONE = "done"
        const val PROGRESS_OF = "of"
        const val OUT_TOTAL = "total"
        const val OUT_CREATED = "created"
        const val OUT_UPDATED = "updated"
        const val OUT_SKIPPED = "skipped"
        const val OUT_ALREADY = "alreadyBackedUp"

        private const val BATCH_SIZE = 200
        private const val TAG = "ContactSyncWorker"
    }
}

/**
 * The device shape and the wire shape are separate types on purpose — one
 * follows `ContactsContract`, the other follows the server's schema — so this
 * is the single place they are reconciled.
 */
private fun DeviceContact.toContactInput(): ContactInput =
    ContactInput(
        displayName = displayName,
        prefix = prefix,
        givenName = givenName,
        middleName = middleName,
        familyName = familyName,
        suffix = suffix,
        nickname = nickname,
        organization = organization,
        jobTitle = jobTitle,
        department = department,
        birthday = birthday,
        anniversary = anniversary,
        notes = notes,
        // `starred` is not read from the provider yet; the server's default of
        // false is the honest answer rather than a guess.
        fields =
            fields.mapIndexed { index, field ->
                ContactFieldDto(
                    kind = field.kind,
                    label = field.label,
                    value = field.value,
                    valueDate = field.valueDate?.toWire(),
                    valueHasYear = field.valueDate?.hasYear ?: true,
                    // Position is the provider's row order, which is the order
                    // the user sees on the phone — worth preserving so the
                    // archive lists a person's numbers the same way.
                    position = index,
                )
            },
    )
