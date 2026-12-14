package com.torchons.app.data.repository

import com.google.gson.Gson
import com.torchons.app.data.api.ApiService
import com.torchons.app.data.local.dao.ViewSnapshotDao
import com.torchons.app.data.local.entities.ViewSnapshotEntity
import com.torchons.app.data.model.BonusConfig
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The household's bonus/malus knobs, kept on the device so that [CompletionChecks.preview] can
 * compute the points offline (`BonusMalus`). Written on every successful read or write of
 * `/api/bonus-config` (Settings, Home refresh); a phone that never read it computes with the
 * server's defaults, which are the `BonusConfig()` ones.
 */
@Singleton
class BonusConfigCache @Inject constructor(
    private val apiService: ApiService,
    private val snapshotDao: ViewSnapshotDao,
) {
    private val gson = Gson()

    /** The last config seen, null if none was ever stored (or the snapshot is unreadable). */
    suspend fun load(): BonusConfig? {
        val json = snapshotDao.get(ViewSnapshotEntity.KEY_BONUS_CONFIG)?.jsonContent ?: return null
        return runCatching { gson.fromJson(json, BonusConfig::class.java) }.getOrNull()
    }

    suspend fun save(config: BonusConfig) {
        snapshotDao.upsert(
            ViewSnapshotEntity(
                key = ViewSnapshotEntity.KEY_BONUS_CONFIG,
                jsonContent = gson.toJson(config),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** Reads the server's config and stores it. False when the server could not be asked. */
    suspend fun refresh(): Boolean = try {
        val resp = apiService.getBonusConfig()
        val body = if (resp.isSuccessful) resp.body() else null
        body?.let { save(it) }
        body != null
    } catch (_: Exception) {
        false
    }
}
