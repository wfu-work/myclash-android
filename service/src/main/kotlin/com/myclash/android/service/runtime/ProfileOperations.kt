package com.myclash.android.service.runtime

import com.myclash.android.common.model.ConnectionState
import com.myclash.android.common.model.UserAction
import com.myclash.android.core.CoreGateway
import com.myclash.android.core.DownloadStep
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal class ProfileOperations(
    private val gateway: CoreGateway,
    private val snapshots: RuntimeSnapshots,
    private val session: ConnectionSession,
    private val serialized: suspend (suspend () -> Unit) -> Unit,
) {
    private var sequence = 0L
    private val pending = mutableMapOf<String, Long>()
    val busy get() = pending.isNotEmpty()

    // Versions are per profile/URL. A later refresh or deletion invalidates the earlier result.
    suspend fun download(action: UserAction) {
        val key = when (action) {
            is UserAction.ImportRemoteProfile -> action.url.trim()
            is UserAction.RefreshProfile -> action.profileId
            else -> error("非远程操作")
        }
        var id = 0L
        serialized {
            cancel(key)
            id = ++sequence
            gateway.download(DownloadStep.BEGIN, id, action).getOrThrow()
            pending[key] = id
        }
        try {
            val result = gateway.download(DownloadStep.FETCH, id)
            serialized {
                if (pending[key] != id) return@serialized
                result.getOrThrow()
                val commit = gateway.download(DownloadStep.COMMIT, id)
                pending.remove(key)
                reconcile(action, commit)
            }
        } finally {
            withContext(NonCancellable) {
                serialized { if (pending[key] == id) cancel(key) }
            }
        }
    }

    private suspend fun cancel(key: String) {
        val old = pending.remove(key) ?: return
        gateway.download(DownloadStep.CANCEL, old).getOrThrow()
    }

    suspend fun dispatch(action: UserAction) {
        if (action is UserAction.DeleteProfile) cancel(action.profileId)
        reconcile(action, gateway.dispatch(action))
    }

    private suspend fun reconcile(action: UserAction, result: Result<Unit>) {
        val affectsActive = when (action) {
            is UserAction.SelectActiveProfile -> true
            is UserAction.RefreshProfile -> action.profileId == snapshots.value.activeProfileId
            is UserAction.DeleteProfile -> action.profileId == snapshots.value.activeProfileId
            else -> false
        }
        val restart = affectsActive && result.isSuccess &&
            (session.connected || session.state == ConnectionState.CONNECTING)
        if (restart) session.stop()
        val core = snapshots.read()
        if (core != null) {
            session.sync(core)
            if (restart && core.profiles.isNotEmpty()) session.connect()
        } else if (affectsActive && session.active) {
            session.stop()
        }
        result.getOrThrow()
    }
}
