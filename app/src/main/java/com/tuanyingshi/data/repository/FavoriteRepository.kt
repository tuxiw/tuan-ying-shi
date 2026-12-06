package com.tuanyingshi.data.repository

import com.tuanyingshi.data.local.entity.FavoriteEntity
import com.tuanyingshi.domain.model.Anime
import com.tuanyingshi.util.SourceMode
import kotlinx.coroutines.flow.Flow

interface FavoriteRepository {
    fun observeFavorites(): Flow<List<FavoriteEntity>>
    fun observeIsFavorite(detailUrl: String): Flow<Boolean>
    suspend fun isFavorite(detailUrl: String): Boolean
    suspend fun toggle(anime: Anime, mode: SourceMode)
    suspend fun add(anime: Anime, mode: SourceMode)
    suspend fun remove(detailUrl: String)
    suspend fun clearAll()
}
