package com.captiveguard.vpn.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RatingStatus {
    SAFE,
    ADULT_18_PLUS,
    NOT_ON_PLAY_STORE,
    ERROR
}

enum class EnforcementAction {
    NONE,
    CANCELLED_INSTALL,
    CLOSED_AND_UNINSTALLED,
    HIDDEN_FALLBACK,
    UNINSTALL_PROMPTED
}

data class CachedAppRating(
    val packageName: String,
    val appLabel: String,
    val contentRating: String,
    val isAdult18Plus: Boolean,
    val status: RatingStatus,
    val checkedAtEpochMs: Long,
    val lastAction: EnforcementAction = EnforcementAction.NONE,
    val applicationCategory: String = "",
    val contentDescriptors: String = "",
    val ruleVersion: Int = CURRENT_RULE_VERSION
) {
    fun isExpired(nowMs: Long): Boolean {
        if (ruleVersion < CURRENT_RULE_VERSION) return true
        val age = nowMs - checkedAtEpochMs
        return when (status) {
            RatingStatus.SAFE -> age >= SAFE_TTL_MS
            RatingStatus.NOT_ON_PLAY_STORE -> age >= NOT_ON_STORE_TTL_MS
            RatingStatus.ADULT_18_PLUS -> true // Always recheck if still installed or reopened
            RatingStatus.ERROR -> true
        }
    }

    companion object {
        const val CURRENT_RULE_VERSION = 4
        const val SAFE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val NOT_ON_STORE_TTL_MS = 24L * 60L * 60L * 1000L
    }
}

interface RatingCacheStore {
    val entries: StateFlow<Map<String, CachedAppRating>>
    fun get(packageName: String): CachedAppRating?
    fun put(rating: CachedAppRating)
    fun updateAction(packageName: String, action: EnforcementAction)
    fun remove(packageName: String)
    fun clear()
}

class RatingCacheRepository(context: Context) : RatingCacheStore {
    private val file = File(context.filesDir, CACHE_FILE_NAME)
    private val lock = Any()

    private val _entries = MutableStateFlow<Map<String, CachedAppRating>>(loadFromDisk())
    override val entries: StateFlow<Map<String, CachedAppRating>> = _entries.asStateFlow()

    override fun get(packageName: String): CachedAppRating? = _entries.value[packageName]

    override fun put(rating: CachedAppRating) {
        synchronized(lock) {
            val mutable = _entries.value.toMutableMap()
            val previous = mutable[rating.packageName]
            val merged = if (rating.lastAction == EnforcementAction.NONE && previous != null) {
                rating.copy(lastAction = previous.lastAction)
            } else {
                rating
            }
            mutable[rating.packageName] = merged
            _entries.value = mutable.toMap()
            saveToDisk(mutable)
        }
    }

    override fun updateAction(packageName: String, action: EnforcementAction) {
        synchronized(lock) {
            val existing = _entries.value[packageName] ?: return
            val mutable = _entries.value.toMutableMap()
            mutable[packageName] = existing.copy(lastAction = action)
            _entries.value = mutable.toMap()
            saveToDisk(mutable)
        }
    }

    override fun remove(packageName: String) {
        synchronized(lock) {
            if (!_entries.value.containsKey(packageName)) return
            val mutable = _entries.value.toMutableMap()
            mutable.remove(packageName)
            _entries.value = mutable.toMap()
            saveToDisk(mutable)
        }
    }

    override fun clear() {
        synchronized(lock) {
            _entries.value = emptyMap()
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun loadFromDisk(): Map<String, CachedAppRating> {
        if (!file.exists()) return emptyMap()
        return try {
            val text = file.readText(Charsets.UTF_8)
            val arr = JSONArray(text)
            val map = linkedMapOf<String, CachedAppRating>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val pkg = obj.optString("packageName")
                if (pkg.isBlank()) continue
                val status = runCatching {
                    RatingStatus.valueOf(obj.optString("status", RatingStatus.ERROR.name))
                }.getOrDefault(RatingStatus.ERROR)
                val action = runCatching {
                    EnforcementAction.valueOf(obj.optString("lastAction", EnforcementAction.NONE.name))
                }.getOrDefault(EnforcementAction.NONE)
                val ruleVersion = obj.optInt("ruleVersion", 1)
                if (ruleVersion < CachedAppRating.CURRENT_RULE_VERSION) {
                    continue
                }
                val applicationCategory = if (!obj.isNull("applicationCategory")) {
                    obj.optString("applicationCategory", "")
                } else {
                    ""
                }
                val contentDescriptors = if (!obj.isNull("contentDescriptors")) {
                    obj.optString("contentDescriptors", "")
                } else {
                    ""
                }
                map[pkg] = CachedAppRating(
                    packageName = pkg,
                    appLabel = obj.optString("appLabel", pkg),
                    contentRating = obj.optString("contentRating", ""),
                    isAdult18Plus = obj.optBoolean("isAdult18Plus", false),
                    status = status,
                    checkedAtEpochMs = obj.optLong("checkedAtEpochMs", 0L),
                    lastAction = action,
                    applicationCategory = applicationCategory,
                    contentDescriptors = contentDescriptors,
                    ruleVersion = ruleVersion
                )
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveToDisk(map: Map<String, CachedAppRating>) {
        try {
            val arr = JSONArray()
            map.values.forEach { item ->
                val obj = JSONObject()
                    .put("packageName", item.packageName)
                    .put("appLabel", item.appLabel)
                    .put("contentRating", item.contentRating)
                    .put("isAdult18Plus", item.isAdult18Plus)
                    .put("status", item.status.name)
                    .put("checkedAtEpochMs", item.checkedAtEpochMs)
                    .put("lastAction", item.lastAction.name)
                    .put("applicationCategory", item.applicationCategory)
                    .put("contentDescriptors", item.contentDescriptors)
                    .put("ruleVersion", item.ruleVersion)
                arr.put(obj)
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            tmp.renameTo(file)
        } catch (_: Exception) {
            // Keep in-memory cache intact if disk write fails temporarily.
        }
    }

    companion object {
        private const val CACHE_FILE_NAME = "play_rating_cache.json"
    }
}
