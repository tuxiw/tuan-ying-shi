package com.tuanyingshi.ui.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tuanyingshi.domain.model.Episode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * 下载页 / 详情页共用的 ViewModel：委托 DownloadManager 完成真正的下载调度，
 * 并对外暴露分组列表与实时下载列表。
 */
@HiltViewModel
class DownloadViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
) : ViewModel() {

    val groups: StateFlow<List<DownloadGroupUi>> = downloadManager.groups
    val items: StateFlow<List<DownloadItemUi>> = downloadManager.items
    /** 全部下载任务的实时总速度（字节/秒），下载页顶部展示。 */
    val totalSpeedBps: StateFlow<Long> = downloadManager.totalSpeedBps

    fun enqueue(animeTitle: String, episodes: List<Episode>, detailUrl: String, animeImg: String = "") {
        viewModelScope.launch { downloadManager.enqueue(animeTitle, episodes, detailUrl, animeImg) }
    }

    fun retry(item: DownloadItemUi) = downloadManager.retry(item)

    /** 批量重试失败 / 暂停项；detailUrl 非空时只重试该组。 */
    fun retryFailed(detailUrl: String? = null) = downloadManager.retryFailed(detailUrl)

    fun remove(item: DownloadItemUi) = downloadManager.remove(item)

    fun removeGroup(detailUrl: String) = downloadManager.removeGroup(detailUrl)

    fun clearFinished() = downloadManager.clearFinished()

    /** 已完成的下载项数（用于「是否迁移」询问弹窗展示）。 */
    fun doneCount(): Int = items.value.count { it.status == DownloadState.DONE }

    /**
     * 迁移已下载文件到指定目录（IO 协程执行，主线程回调结果）。
     * 用户选择不迁移时不调用：文件留在旧目录、记录不变，仍可正常播放。
     */
    fun migrateDownloadsTo(targetDir: File, onDone: (MigrateResult) -> Unit) {
        viewModelScope.launch { onDone(downloadManager.migrateDownloads(targetDir)) }
    }
}
