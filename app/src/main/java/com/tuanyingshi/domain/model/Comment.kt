package com.tuanyingshi.domain.model

data class Comment(
    val id: String,
    val username: String,
    val avatarLabel: String,
    val content: String,
    val likes: Int,
    val timeText: String,
    /** 真实头像地址（弹弹play 短评）；为空时 UI 回退到 [avatarLabel] 文字头像。 */
    val avatarUrl: String? = null,
    /** 用户打分 0~10，0 = 未打分（弹弹play 短评）。后端评论恒为 0。 */
    val rating: Int = 0,
    /** 评论来源标记，如 "Bangumi"；非 null 时表示这是外部只读短评（无点赞数、不可发表）。 */
    val source: String? = null,
)
