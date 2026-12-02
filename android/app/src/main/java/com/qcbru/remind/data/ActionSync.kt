package com.qcbru.remind.data

import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import com.google.firebase.functions.FirebaseFunctionsException
import com.qcbru.remind.RemindApplication
import kotlinx.coroutines.CancellationException

class ActionSync(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = RemindRepository(applicationContext)
        val uid = repo.auth.currentUser?.uid ?: return Result.success()
        val store = (applicationContext as RemindApplication).store
        val uploaded = mutableListOf<String>()
        var retrySaves = false
        for (save in store.pendingSaves(uid)) {
            if (repo.auth.currentUser?.uid != uid) return Result.success()
            try {
                val result = repo.call("confirmProposal", mapOf("proposalId" to save.id,
                    "acceptedAt" to save.acceptedAt, "priority" to save.priority))
                if (result["reminderId"] != save.id) {
                    retrySaves = true
                    continue
                }
                uploaded.add(save.id)
                if (store.pending(uid).none { it.reminderId == save.id }) {
                    repo.refreshReminder(uid, save.id)
                    store.finishSave(uid, save.id)
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { retrySaves = true }
        }
        val waitingForSave = store.pendingSaves(uid).map { it.id }.toSet() - uploaded.toSet()
        for (pending in store.pending(uid)) {
            if (pending.reminderId in waitingForSave) continue
            if (repo.auth.currentUser?.uid != uid) return Result.success()
            try {
                repo.call("applyOccurrenceAction", mapOf(
                    "reminderId" to pending.reminderId,
                    "occurrenceId" to pending.occurrenceId,
                    "action" to pending.action,
                    "snoozeMinutes" to pending.snoozeMinutes,
                    "snoozeAt" to pending.snoozeAt,
                    "requestId" to pending.requestId,
                    "deliverySource" to if (pending.localDelivery) "local" else "push",
                ))
                repo.refreshReminder(uid, pending.reminderId)
                store.removeAction(pending.requestId)
                com.qcbru.remind.widget.ReminderWidgetProvider.update(applicationContext)
                applicationContext.sendBroadcast(Intent(RemindRepository.LOCAL_CHANGE_ACTION).setPackage(applicationContext.packageName))
            } catch (error: FirebaseFunctionsException) {
                if (error.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION ||
                    error.code == FirebaseFunctionsException.Code.NOT_FOUND) {
                    store.removeAction(pending.requestId)
                    try { repo.refreshReminder(uid, pending.reminderId) }
                    catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* A subsequent sync refreshes the saved reminder. */ }
                    applicationContext.getSharedPreferences("remind", Context.MODE_PRIVATE).edit()
                        .putString("sync_notice", "An offline action was stale. Review the reminder.").apply()
                    com.qcbru.remind.widget.ReminderWidgetProvider.update(applicationContext)
                    applicationContext.sendBroadcast(Intent(RemindRepository.LOCAL_CHANGE_ACTION).setPackage(applicationContext.packageName))
                } else return Result.retry()
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { return Result.retry() }
        }
        for (id in uploaded) {
            if (store.pending(uid).none { it.reminderId == id }) store.finishSave(uid, id)
        }
        if (uploaded.isNotEmpty()) {
            applicationContext.sendBroadcast(Intent(RemindRepository.LOCAL_CHANGE_ACTION).setPackage(applicationContext.packageName))
        }
        return if (retrySaves) Result.retry() else Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<ActionSync>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("remind-actions", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
