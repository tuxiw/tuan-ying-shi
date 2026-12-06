package com.tuanyingshi.ui.navigation

import androidx.navigation.NavController

/**
 * 「相关动漫 / 相关推荐」的统一导航入口。
 *
 * 修复 v1.0.2 之前的问题：播放页 / 番剧详情页点相关动漫都是裸 navigate，
 * 会形成 Detail → Player → Detail → Player … 或 Detail → Detail → Detail … 的无限压栈，
 * 返回键要按 N 次才能回首页，每个新实例还会各自重新拉详情、写浏览历史。
 *
 * 这里以「当前入栈项」为 popUpTo 锚点（一定能匹配到），先替换掉当前页再打开新详情，
 * 保证相关推荐来回点也不会让返回栈持续增长。
 */
fun NavController.openRelatedAnime(detailUrl: String, sourceId: String = "") {
    val currentDestinationId = currentBackStackEntry?.destination?.id
    navigate(Screen.Detail.create(detailUrl, sourceId)) {
        if (currentDestinationId != null) {
            popUpTo(currentDestinationId) { inclusive = true }
        }
        launchSingleTop = true
    }
}
