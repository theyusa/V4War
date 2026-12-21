package io.nekohasekai.sagernet.byedpi

import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal fun uniqueProfileName(requested: String, names: Collection<String>): String {
    val base = requested.trim().ifBlank { "ByeDPI · Auto" }
    val used = names.mapTo(hashSetOf()) { it.trim().lowercase() }
    var candidate = base
    var suffix = 2
    while (candidate.lowercase() in used) candidate = "$base (${suffix++})"
    return candidate
}

internal class ProfileChange(val profile: ProxyEntity, val previous: String?) {
    fun snapshot(selected: Long, running: Boolean): JSONObject = JSONObject()
        .put("id", profile.id).put("group", profile.groupId).put("created", previous == null)
        .put("old", previous.orEmpty()).put("selected", selected).put("running", running)
        .put("applied", profile.outboundJson)

    companion object {
        suspend fun save(
            next: ByeDpi, existing: ProxyEntity?, names: Collection<String>,
            create: suspend (ByeDpi) -> ProxyEntity, update: suspend (ProxyEntity) -> Unit
        ): ProfileChange {
            if (existing == null) {
                next.name = uniqueProfileName(next.name, names)
                return ProfileChange(create(next), null)
            }
            check(existing.type == "byedpi")
            val previous = existing.outboundJson
            update(existing.putOutbound(next))
            return ProfileChange(existing, previous)
        }

        suspend fun undo(
            data: JSONObject, current: ProxyEntity, selected: Long,
            update: suspend (ProxyEntity) -> Unit, remove: suspend (ProxyEntity) -> Unit
        ) {
            check(current.type == "byedpi" && selected == current.id)
            check(current.id == data.optLong("id", current.id) && current.groupId == data.optLong("group", current.groupId))
            check(current.outboundJson == data.getString("applied"))
            val old = data.getString("old")
            if (old.isNotEmpty()) {
                update(current.putOutbound(ProxyEntity.parseOutbound("byedpi", old)))
            } else if (data.optBoolean("created") && data.has("id") && data.has("group")) {
                check(current.id != data.getLong("selected"))
                remove(current)
            }
        }
    }
}

/** Ownership is by stored ID, never by a user-editable display name. */
internal object ManagedProfile {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var pending = 0L
    private val dao get() = Library.dao
    private fun save(label: String, text: String) = dao.put(StrategyRecord("managed", label, text))
    private fun id() = dao.find("managed","id")?.payload?.toLongOrNull() ?: 0L

    suspend fun apply(next: ByeDpi, editingId: Long?, groupId: Long, connect: Boolean) = lock.withLock {
        val args = next.args
        require(args.isNotBlank())
        require(Strategy.warnings(args).isEmpty() && ByeDpi.validateArgsSyntax(args).isEmpty())
        val before = DataStore.selectedProxy
        val running = DataStore.serviceState.started
        // null creates a separate profile. Zero is the unsaved editor draft.
        val existing = editingId?.takeIf { it > 0 }?.let {
            checkNotNull(ProfileManager.getProfile(it)).also { profile -> check(profile.type == "byedpi") }
        }
        val group = if (editingId == null) GroupRepo.ensureNamedNonSubscription("ByeDPI").id else groupId
        val names = if (existing == null) SagerDatabase.proxyDao.getNamesByGroup(group).mapNotNull { it.name }
            else emptyList()
        val change = ProfileChange.save(next, existing, names,
            create = { ProfileManager.createProfile(group, it) },
            update = { ProfileManager.updateOutbound(it) })
        if (!connect) return@withLock
        val profile = change.profile
        save("undo", change.snapshot(before, running).toString())
        DataStore.selectedProxy = profile.id
        pending = profile.id
        try {
            if (running) SagerNet.reloadService() else SagerNet.startService()
        } catch (e: Exception) {
            restore()
            throw e
        }
    }

    fun onState(state: BaseService.State, error: String?) {
        val expected = pending
        if (expected == 0L) return
        if (state.connected || DataStore.selectedProxy != expected) pending = 0
        if (state == BaseService.State.Stopped && !error.isNullOrBlank()) scope.launch {
            lock.withLock {
                if (pending == expected && DataStore.selectedProxy == expected) {
                    runCatching { restore() }.onFailure { android.util.Log.e("ByeDPI","Restore failed",it) }
                }
            }
        }
    }

    suspend fun undo() = lock.withLock { restore() }

    private suspend fun restore() {
        pending = 0
        val snapshot = checkNotNull(dao.find("managed","undo"))
        val data = JSONObject(snapshot.payload)
        val previousId = data.getLong("selected")
        val current = checkNotNull(ProfileManager.getProfile(data.optLong("id", id())))
        check(previousId == 0L || ProfileManager.getProfile(previousId) != null)
        ProfileChange.undo(data, current, DataStore.selectedProxy,
            update = { ProfileManager.updateOutbound(it) },
            remove = { ProfileManager.deleteProfile(it.groupId, it.id) })
        DataStore.selectedProxy = previousId
        dao.remove(snapshot)
        if (previousId == 0L || !data.getBoolean("running")) {
            if (DataStore.serviceState.started) SagerNet.stopService()
        } else if (DataStore.serviceState.started) SagerNet.reloadService() else SagerNet.startService()
    }
}
