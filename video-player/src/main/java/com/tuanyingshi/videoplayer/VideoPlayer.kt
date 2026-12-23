package com.tuanyingshi.videoplayer

import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import com.tuanyingshi.videoplayer.kernel.PlaybackError
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.delay

@JvmInline
value class ResizeMode private constructor(val value: Int) {
    companion object {
        val Fit = ResizeMode(0) /* 自适应 */
        val FixedWidth = ResizeMode(1)
        val FixedHeight = ResizeMode(2)
        val Fill = ResizeMode(3) /* 以改变视频纵横比的形式填充屏幕 */
        val Full = ResizeMode(4) /* 不改变视频纵横比的形式充满屏幕 */
        val Zoom = ResizeMode(5)
        val FixedRatio_16_9 = ResizeMode(6)
        val FixedRatio_4_3 = ResizeMode(7)
    }
}

/**
 * 按 [aspectRatio] 与 [resizeMode] 把内容缩放到「视频画面」大小，并在可用区域内居中，
 * 节点自身仍占据整个可用区域（内容居中放置）。
 *
 * 对外部公开：播放页的弹幕覆盖层需要与视频画面**完全同源**地定尺居中，
 * 若弹幕层自己另算一套 letterbox 内边距，一旦片源比例或 ResizeMode 与假设不符，
 * 两边就会错位（表现为弹幕“悬在画面中间”）。复用本修饰器即可保证永远贴合视频画面。
 */
fun Modifier.adaptiveLayout(
    aspectRatio: Float,
    resizeMode: ResizeMode = ResizeMode.Fit
) = layout { measurable, constraints ->
    val resizedConstraint = constraints.resizeForVideo(resizeMode, aspectRatio)
    val placeable = measurable.measure(resizedConstraint)
    layout(constraints.maxWidth, constraints.maxHeight) {
        // Center x and y axis relative to the layout
        placeable.placeRelative(
            x = (constraints.maxWidth - resizedConstraint.maxWidth) / 2,
            y = (constraints.maxHeight - resizedConstraint.maxHeight) / 2
        )
    }
}

private fun Modifier.defaultPlayerDragGestures(playerState: VideoPlayerState) =
    this.pointerInput(Unit) {
        var downX = 0f
        var downY = 0f
        var isChangePosition = false
        var isChangeVolume = false
        var isChangeBrightness = false
        var gestureDownPosition = 0L
        var gestureDownVolume = 0
        var gestureDownBrightness = 0f
        val maxFastForwardDuration = 180_000L // 最大快进时长为180秒
        val threshold = (12.dp).toPx() // 拖动距离超过12dp后开始计算
        val audioManager = playerState.audioManager
        val layoutParams = playerState.window.attributes
        detectDragGestures(
            onDragStart = { offset ->
                downX = offset.x
                downY = offset.y
                isChangePosition = false
                isChangeVolume = false
                isChangeBrightness = false
            },
            onDragEnd = {
                if (isChangePosition) playerState.onSeeked()
                playerState.setScrubPreviewPositionMs(null)
                playerState.onChanged()
            }
        ) { change, _ ->
            // 双指缩放 / 旋转期间让位：否则先落下的那根手指会同时触发音量 / 亮度 / 快进。
            // transform detector 在两指落下首帧就会刷新时间戳，这里据此整段跳过。
            val sinceTransform = SystemClock.uptimeMillis() - playerState.lastTransformGestureMs
            if (sinceTransform < TRANSFORM_GESTURE_GRACE_MS) return@detectDragGestures
            val deltaX = change.position.x - downX
            var deltaY = change.position.y - downY
            val absDeltaX = abs(deltaX)
            val absDeltaY = abs(deltaY)
            if (!isChangePosition && !isChangeVolume && !isChangeBrightness
                && downY > size.height * 0.15f && downY < size.height * 0.9f
            ) {
                if (absDeltaX > threshold || absDeltaY > threshold) {
                    if (absDeltaX >= threshold) {
                        isChangePosition = true
                        gestureDownPosition = playerState.currentPosition
                    } else {
                        if (change.position.x < size.width * 0.5f) {
                            isChangeBrightness = true
                            if (layoutParams.screenBrightness < 0f) {
                                gestureDownBrightness = Settings.System.getInt(
                                    playerState.window.context.contentResolver,
                                    Settings.System.SCREEN_BRIGHTNESS
                                ).toFloat()
                            } else {
                                gestureDownBrightness = layoutParams.screenBrightness * 255
                            }
                        } else {
                            isChangeVolume = true
                            gestureDownVolume =
                                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        }
                    }
                }
            }
            if (isChangePosition && playerState.videoDurationMs.value > 0) {
                val deltaMs = deltaX / size.width * maxFastForwardDuration
                val seekTimePosition = gestureDownPosition + deltaMs
                val progress =
                    (seekTimePosition / playerState.videoDurationMs.value).coerceIn(0f..1f)
                playerState.onSeeking(progress)
                playerState.setScrubPreviewPositionMs((progress * playerState.videoDurationMs.value).toLong())
            }
            if (isChangeVolume) {
                deltaY = -deltaY
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val deltaV = (max * deltaY * 3 / size.height).toInt()
                audioManager.setStreamVolume(
                    AudioManager.STREAM_MUSIC, gestureDownVolume + deltaV, 0
                )
                val volumePercent = (gestureDownVolume + deltaV) / max.toFloat()
                playerState.onChangeVolume(volumePercent.coerceIn(0f..1f))
            }
            if (isChangeBrightness) {
                deltaY = -deltaY
                val deltaV = 255 * deltaY * 3 / size.height
                val brightnessPercent = ((gestureDownBrightness + deltaV) / 255)
                layoutParams.screenBrightness = brightnessPercent.coerceIn(0.01f..1f)
                playerState.window.attributes = layoutParams
                playerState.onChangeBrightness(brightnessPercent.coerceIn(0f..1f))
            }
        }
    }

/**
 * 双指缩放 / 旋转 / 平移手势。
 *
 * 关键实现要点（这几条同时踩中过 bug，改动前务必读完）：
 *  1. **单位**：[atan2] 返回的是弧度（±π），而 [VideoPlayerState.setVideoTransform] 的旋转
 *     参数是**度**。必须 `* 180 / π` 换算后再累加，并把回绕阈值写成 ±180（而不是拿弧度
 *     去和 180 比）。旧实现直接用弧度当度，90° 只转出 ~1.57°，看起来完全「转不动」。
 *  2. **手势生命周期**：只跟踪真正 `pressed` 的指针，并按 pointerId 锁定参与变换的两根手指。
 *     旧实现用 `event.changes[0]/[1]`，抬指过渡帧里 changes 仍带着 pressed=false 的旧指针，
 *     会用错手指导致距离/角度跳变。
 *  3. **单指让位**：首帧（两指刚落下、lastDistance 还没建立）就刷新
 *     [VideoPlayerState.lastTransformGestureMs]，让单指拖动手势从一开始就不会误触发快进 /
 *     音量 / 亮度；不能等到算出增量才打时间戳。
 *  4. **事件消费**：双指期间消费所有事件，避免被下层 detector 当成单指拖动；单指 / 零指
 *     一律放行，保证单击 / 双击 / 长按 / 拖动照常工作。
 *  5. **围绕手指变换**：以两指中点（centroid）为锚点调用
 *     [VideoPlayerState.transformAtFocal]，缩放 / 旋转都围绕锚点进行，锚点自身的移动
 *     即平移。这样「手指在哪缩放哪里就缩放」，而不是固定以画面中心为轴。
 *  6. 每一帧只把增量交给 state（轻量赋值，不重建播放资源），因此拖动过程实时跟手，
 *     松手即停，不需要额外动画。
 */
private fun Modifier.videoTransformGestures(playerState: VideoPlayerState) =
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            var firstId: PointerId? = null
            var secondId: PointerId? = null
            var lastDistance = 0f
            var lastAngleDeg = 0f
            var lastCentroidX = 0f
            var lastCentroidY = 0f

            while (true) {
                val event = awaitPointerEvent()
                // 只统计仍然按住的手指；抬起的指针留在 changes 里会污染距离/角度计算。
                val active = event.changes.filter { it.pressed }

                if (active.size < 2) {
                    // 不足两指：重置配对基准，等下一次双指落下（本帧不消费，放行给 tap/drag 收尾）。
                    firstId = null
                    secondId = null
                    lastDistance = 0f
                    lastAngleDeg = 0f
                    continue
                }

                // 锁定两根手指：只要其中一根仍在，就沿用上一次的配对，避免中途换指产生跳变。
                if (firstId == null || active.none { it.id == firstId }) {
                    firstId = active[0].id
                    secondId = active.getOrNull(1)?.id
                    lastDistance = 0f
                    lastAngleDeg = 0f
                } else if (secondId == null || active.none { it.id == secondId }) {
                    secondId = active.firstOrNull { it.id != firstId }?.id
                    lastDistance = 0f
                    lastAngleDeg = 0f
                }
                val a = active.firstOrNull { it.id == firstId } ?: continue
                val b = active.firstOrNull { it.id == secondId } ?: continue

                // 双指一落下就让单指拖动让位（首帧也要打时间戳，不能等增量算出来）。
                playerState.lastTransformGestureMs = SystemClock.uptimeMillis()

                val dx = b.position.x - a.position.x
                val dy = b.position.y - a.position.y
                val distance = hypot(dx, dy)
                // 弧度 → 度：这是旋转能正常工作的关键。
                val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                // 两指中点：它的帧间位移就是画面平移量。
                val centroidX = (a.position.x + b.position.x) / 2f
                val centroidY = (a.position.y + b.position.y) / 2f

                if (lastDistance > 0f && distance > 0f) {
                    val zoom = distance / lastDistance
                    var rotationDeg = angleDeg - lastAngleDeg
                    // 角度回绕：+179° → -179° 的差值 ~-358°，折回成 ~+2°。
                    if (rotationDeg > 180f) rotationDeg -= 360f
                    if (rotationDeg < -180f) rotationDeg += 360f
                    // 以两指中点为锚点：缩放/旋转围绕手指，中点移动同时平移画面。
                    // 首帧 lastDistance==0 时不同步，避免手指刚落下瞬间中点抖动造成画面跳飞。
                    if (zoom != 1f || rotationDeg != 0f ||
                        centroidX != lastCentroidX || centroidY != lastCentroidY
                    ) {
                        playerState.lastTransformGestureMs = SystemClock.uptimeMillis()
                        playerState.transformAtFocal(
                            playerState.videoScale.value * zoom,
                            playerState.videoRotation.value + rotationDeg,
                            lastCentroidX, lastCentroidY,
                            centroidX, centroidY,
                        )
                    }
                }
                lastDistance = distance
                lastAngleDeg = angleDeg
                lastCentroidX = centroidX
                lastCentroidY = centroidY

                // 双指事件全部消费，避免下层 detector 误判为快进 / 音量 / 亮度拖动。
                for (change in event.changes) change.consume()
            }
        }
    }

private fun Modifier.defaultPlayerTapGestures(
    playerState: VideoPlayerState,
    haptics: HapticFeedback,
) = this.pointerInput(Unit) {
    detectTapGestures(
        onTap = { offset ->
            // 先给宿主拦截机会（如点中弹幕时间戳跳转）：换算成根坐标后询问。
            val origin = playerState.gestureOriginInRoot
            val consumed = playerState.onTapInterceptor
                ?.invoke(offset.x + origin.x, offset.y + origin.y) == true
            if (!consumed) {
                if (playerState.isControlUiVisible.value) {
                    playerState.hideControlUi()
                } else {
                    playerState.showControlUi()
                }
            }
        },
        onDoubleTap = {
            // 小窗里：优先当作「切换小窗尺寸」（宿主注入了钩子且确实在小窗中）。
            // 播放 / 暂停在小窗里由系统悬浮控件负责，双击改尺寸更有价值。
            val pipToggle = playerState.pipToggleSize
            if (playerState.inPipMode && pipToggle != null) {
                pipToggle.invoke()
            } else if (playerState.isPlaying.value) {
                playerState.control.pause()
            } else {
                playerState.control.play()
            }
        },
        onLongPress = {
            if (playerState.isPlaying.value) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                playerState.onLongPress()
            }
        },
        onPress = {
            tryAwaitRelease() /* 等待按压结束 */
            if (playerState.isLongPress.value) {
                playerState.onDisLongPress()
            }
        }
    )
}

@Composable
private fun VideoPlayer(
    modifier: Modifier,
    playerState: VideoPlayerState,
    gestureEnabled: Boolean = true,
    overlay: @Composable () -> Unit = {},
    controller: @Composable () -> Unit
) {
    val haptics = LocalHapticFeedback.current

    Box(modifier = modifier.fillMaxSize()) {
        // 视频画面层：手势（点击显隐控件 / 滑动快进·音量·亮度）只挂在这一层。
        // 与上层控件层互为兄弟、互不干扰，避免抢走进度条拖动与按钮的触摸事件。
        Box(
            modifier = Modifier
                .fillMaxSize()
                // 缩放 / 旋转后画面会超出自身布局边界（旋转 45°、放大 2x 都是如此），
                // 不裁剪的话会画到播放器区域之外、压在下面的信息面板上。
                .clipToBounds()
                .then(if (gestureEnabled) Modifier.defaultPlayerTapGestures(playerState, haptics) else Modifier)
                .then(if (gestureEnabled) Modifier.defaultPlayerDragGestures(playerState) else Modifier)
                .then(if (gestureEnabled) Modifier.videoTransformGestures(playerState) else Modifier)
                .onSizeChanged { size -> playerState.setViewportSize(size.width, size.height) }
                .onGloballyPositioned { coords -> playerState.gestureOriginInRoot = coords.positionInRoot() }
        ) {
            // 重要：这里**绝不能**用 key(url) 重建承载画面的 View。
            // Compose 中新 View 的 factory 在「组合」阶段执行、旧 View 的 onRelease
            // （其内部的 clearVideoTextureView）在「applyChanges」阶段执行——顺序颠倒会让
            // player 最终处于「无 surface」状态，表现为换集后永久黑屏 / 画面不更新。
            // 极少数需要重绑的场景（暂停态切全屏 / 小窗重组）走 LaunchedEffect 与 setViewportSize，
            // 换集本身不重绑 surface（见 onMediaSourceSwitch 注释）。
            AndroidView(
                modifier = Modifier
                    .adaptiveLayout(
                        aspectRatio = playerState.videoSize.value.aspectRatio,
                        resizeMode = playerState.videoResizeMode.value
                    ),
                factory = { context ->
                    // 用 TextureView 而不是 SurfaceView：
                    // SurfaceView 的内容不在应用窗口里（靠打孔合成），自 Android N 起只同步
                    // 「位置 + 正向缩放」，**旋转与镜像（负缩放）都会被丢弃**
                    // （CameraX PreviewView、VideoView.setRotation 都是同一个坑）。
                    // 双指缩放·旋转、镜像翻转都要求完整视图变换，只有 TextureView 能做到。
                    // 代价是多一次合成（略费电），但 1080p 完全可接受。
                    TextureView(context).also { tv ->
                        playerState.trace("surface factory create tv=${tv.hashCode()} player=${playerState.kernel.hashCode()}")
                        // 宿主监听 SurfaceTexture 的可用/销毁时机：特效 GL 管线只能在这段窗口内挂载，
                        // 否则外部 intent 冷启动（Activity 窗口尚未 attach）会对无效 Surface 调用
                        // eglCreateWindowSurface，直接触发 ExoPlaybackException。
                        val hostSurfaceListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture, width: Int, height: Int,
                            ) {
                                playerState.trace("surface available tv=${tv.hashCode()}")
                                playerState.setVideoSurfaceReady(true)
                            }
                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture, width: Int, height: Int,
                            ) = Unit
                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                playerState.trace("surface destroyed tv=${tv.hashCode()}")
                                playerState.setVideoSurfaceReady(false)
                                return true
                            }
                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                        tv.surfaceTextureListener = hostSurfaceListener
                        // 这两步是同步阻塞点：日志分前后两条，ANR 时若只有 start 没有 done 可直接定位。
                        playerState.trace("setVideoTextureView start")
                        playerState.setVideoSurface(tv)
                        playerState.trace("setVideoTextureView done")
                        // Media3 的 setVideoTextureView 会替换 SurfaceTextureListener；
                        // 把内核监听与宿主监听合并挂回，保证「内核 output 先就绪 → 再放行特效」。
                        val kernelSurfaceListener = tv.surfaceTextureListener
                        if (kernelSurfaceListener != null && kernelSurfaceListener !== hostSurfaceListener) {
                            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surface: SurfaceTexture, width: Int, height: Int,
                                ) {
                                    kernelSurfaceListener.onSurfaceTextureAvailable(surface, width, height)
                                    hostSurfaceListener.onSurfaceTextureAvailable(surface, width, height)
                                }
                                override fun onSurfaceTextureSizeChanged(
                                    surface: SurfaceTexture, width: Int, height: Int,
                                ) {
                                    kernelSurfaceListener.onSurfaceTextureSizeChanged(surface, width, height)
                                    hostSurfaceListener.onSurfaceTextureSizeChanged(surface, width, height)
                                }
                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    val hostResult = hostSurfaceListener.onSurfaceTextureDestroyed(surface)
                                    val kernelResult = kernelSurfaceListener.onSurfaceTextureDestroyed(surface)
                                    return hostResult || kernelResult
                                }
                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                                    kernelSurfaceListener.onSurfaceTextureUpdated(surface)
                                    hostSurfaceListener.onSurfaceTextureUpdated(surface)
                                }
                            }
                        }
                        playerState.setVideoSurfaceView(tv)
                        playerState.trace("surface factory bound available=${tv.isAvailable}")
                        playerState.setVideoSurfaceReady(tv.isAvailable)
                    }
                },
                onRelease = { tv ->
                    playerState.trace("surface onRelease clearVideoTextureView tv=${tv.hashCode()}")
                    playerState.setVideoSurfaceReady(false)
                    runCatching { playerState.clearVideoSurface(tv) }
                        .onFailure { playerState.trace("clearVideoTextureView FAILED ${it.message?.take(160)}") }
                },
            )
        }

        // 画面叠加层（弹幕等）：夹在「视频画面」与「控制层」之间。
        // 放这里是为了同时满足两件事：
        //   1. 在视频 SurfaceView 之上 → 弹幕可见（SurfaceView 会穿透窗口，画在它下面的东西看不见）；
        //   2. 在控制层之下 → 弹幕不会盖住顶部 / 底部按钮，也不会盖住「更多」等覆盖面板，
        //      因此无需在面板打开时把弹幕隐藏（隐藏会让弹幕引擎停摆 / 回来时跳帧）。
        overlay()

        // 「禁用动画」偏好：关闭后直接按可见性渲染控件，避免低端机连续播放时淡入淡出掉帧。
        if (playerState.animationsEnabled) {
            AnimatedVisibility(
                visible = playerState.isControlUiVisible.value,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                controller()
            }
        } else if (playerState.isControlUiVisible.value) {
            controller()
        }

        // 「一键还原」：只有画面被双指缩放 / 旋转过才出现，平时不占地方。
        // 放在播放器层而不是控制层——控制栏会自动隐藏，而用户捏完很可能正好在隐藏期，
        // 那样就找不到还原入口了。
        val videoScale by playerState.videoScale
        val videoRotation by playerState.videoRotation
        if (videoScale != 1f || videoRotation != 0f) {
            ResetTransformChip(
                scale = videoScale,
                rotation = videoRotation,
                onClick = { playerState.resetVideoTransform() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 60.dp, end = 14.dp),
            )
        }

        // 播放信息层（分辨率 / 码率 / 编码 / 帧率）：常驻显示，不随控制栏自动隐藏；
        // 定位于顶部左侧、控制栏下方，避免遮挡返回 / 标题 / 右侧按钮与底部控制条。
        if (playerState.showStats.value) {
            StatsOverlay(stats = playerState.playerStats.value)
        }

        // 手势反馈（音量 / 亮度 / 长按倍速）：调节音量亮度不会唤出控制条，
        // 因此必须挂在控制层的可见性动画之外，否则控制条隐藏时滑动毫无反馈。
        GestureFeedbackOverlay(playerState)

        // 缓冲 / 加载浮层：播放器 BUFFERING 时居中显示转圈 + 实时下载网速（MB/S 或 KB/S）。
        // 挂在控制层之上、画面之下之外的独立层，不抢按钮点击区（它只是居中信息）。
        BufferingOverlay(playerState)
    }
}

/**
 * @param playerState state to attach to this composable.
 * @param lifecycleOwner required to manage the ExoPlayer instance.
 * @param controller you can use [VideoPlayerControl] or alternatively implement your own
 * */
@Composable
fun VideoPlayer(
    modifier: Modifier = Modifier,
    url: String,
    videoPosition: Long,
    playerState: VideoPlayerState,
    /**
     * 装载标识：与 [url] 一起作为装载 effect 的 key。
     * 选集 / 失败重试时可能解析出与当前完全相同的 URL，此时若只以 url 为 key，effect 不会
     * 重跑、播放器停在错误态不再 prepare，表现为「选集后卡死无法播放」。宿主应在每次提交
     * 新播放上下文时改变此值（如递增序号）。默认空串时退化为仅按 url 装载。
     */
    playbackKey: String = "",
    headers: Map<String, String> = emptyMap(),
    lifecycleOwner: LifecycleOwner = LocalLifecycleOwner.current,
    releaseOnDispose: Boolean = true,
    gestureEnabled: Boolean = true,
    /** 播放设置「广告过滤」：HLS 清单按广告分片 URL 过滤（仅远程流生效）。 */
    forceAdFilter: Boolean = false,
    onBackPress: () -> Unit,
    /**
     * 播放错误回调。第二个参数是**触发本次装载时的 [playbackKey]**（未传时退化为 url）。
     *
     * 宿主可据此判断错误是否属于当前片源：切集解析期间旧片源可能才回报错误，
     * 若不带 key 就重试，会用旧集上下文拉起错误的重试（表现为「选第 09 集却重试第 08 集」）。
     * 回调在装载 effect 内绑定，确保同一装载周期内 key 稳定。
     */
    onError: ((PlaybackError?, String) -> Unit) = { _, _ -> },
    /**
     * 链路诊断日志出口（装载、surface、缓冲、首帧、错误等）。
     * 不传时播放器仍会写 logcat（tag=PlayerTrace）；传入后宿主可接入自己的持久化日志。
     */
    onTrace: ((String) -> Unit)? = null,
    /**
     * 画在视频之上、控制层之下的内容层（典型用途：弹幕）。
     * 与控制层的关系是「控制层盖住它」，所以弹幕不会遮挡按钮与覆盖面板，
     * 面板打开时也无需暂停弹幕渲染。
     */
    overlay: @Composable () -> Unit = {},
    controller: @Composable () -> Unit,
) {
    val context = LocalContext.current
    playerState.onTrace = onTrace
    VideoPlayer(
        modifier = modifier,
        playerState = playerState,
        gestureEnabled = gestureEnabled,
        overlay = overlay,
        controller = controller
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    playerState.trace("lifecycle ON_START resumeOnReturn=${playerState.resumeOnReturn}")
                    playerState.showControlUi()
                    // 断点继播：宿主在跳走（如打开播放设置）前置了位 → 回来把播放接上。
                    // 只消费一次；App 退后台再回来不会命中（宿主没置位），不会擅自自动播放。
                    if (playerState.resumeOnReturn) {
                        playerState.resumeOnReturn = false
                        if (!playerState.isPlayerPlaying) playerState.control.play()
                    }
                }
                // 后台听视频开启时不暂停：用户按 Home / 锁屏时继续出声。
                // SurfaceView 的 surface 会被销毁，但 ExoPlayer 通过 SurfaceHolder.Callback
                // 自行处理重建，回到前台仍能恢复画面。
                Lifecycle.Event.ON_STOP -> {
                    playerState.trace("lifecycle ON_STOP bgAudio=${playerState.backgroundAudioEnabled} pip=${playerState.inPipMode}")
                    if (!playerState.backgroundAudioEnabled && !playerState.inPipMode) {
                        playerState.control.pause()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        playerState.registerListener()
        onDispose {
            // 避免释放 / 搬移分支后仍持有已退出的 composable lambda（尤其 releaseOnDispose=false）。
            playerState.onError = null
            playerState.onTrace = null
            playerState.unregisterListener()
            lifecycleOwner.lifecycle.removeObserver(observer)
            // 仅当宿主把 player 的生命周期完全交给本组件时才释放。
            // 宿主在屏幕级 remember 了 playerState（跨布局分支复用同一 player）时，
            // 应传 false，避免分支切换导致 player 被释放后新实例复用已死 player
            // （表现为 Handler on a dead thread / 平板黑屏）。
            if (releaseOnDispose) {
                playerState.release()
            }
        }
    }

    // 装载 key：宿主提供了 playbackKey 就用它（每次提交新播放上下文都会变，即使 URL 相同），
    // 否则回退到 url。这样「选集 / 重试解析出相同直链」也会重新 prepare，避免卡在旧状态。
    val loadKey = if (playbackKey.isEmpty()) url else playbackKey
    val outputSurfaceReady by playerState.outputSurfaceReady
    // 必须等输出 Surface 真正可用后才 prepare：
    // 外部 intent 冷启动时 loadEffect 通常早于 TextureView 的 onSurfaceTextureAvailable，
    // 先 prepare 会让 Media3 用「随后被销毁」的 Surface 建立输出/帧率调度，
    // 报 "Surface has already been released" 与 "Make sure ... has a valid Surface"。
    // Surface 销毁重建时本 effect 会重跑，但 shouldLoadSource 会拦截同 key 的重复装载。
    LaunchedEffect(loadKey, outputSurfaceReady) {
        if (!outputSurfaceReady) return@LaunchedEffect
        val startedAt = SystemClock.elapsedRealtime()
        playerState.trace(
            "loadEffect enter loadKey=$loadKey url=${url.take(160)} pos=$videoPosition " +
                "headers=${headers.size} adFilter=$forceAdFilter",
        )
        // 错误回调绑定在装载 effect 内：整个装载周期里 key 固定为本次片源的 key。
        // 不能写在 composable 顶层——切集重组后顶层 lambda 会换成新 key，旧片源迟到的错误
        // 就会被误判成新集的错误，进而用新集上下文重试，导致重试到错误的集数。
        playerState.onError = { error -> onError(error, loadKey) }

        // 同一个片源被重新组合时（进出小窗会改变屏幕最小宽度，播放页可能在
        // 「平板分栏 / 手机竖排」之间切换，VideoPlayer 被搬到另一个分支 → 本 effect 重跑），
        // loadKey 不变 → 不 prepare，否则会把进度打回进入页面时的值（「一切小窗就从头播放」）。
        // 也不再重绑 surface：新分支的 AndroidView.factory 已经 setVideoTextureView 绑定过，
        // 再绑一次会走 blockUntilDelivered 同步等待渲染线程，是 DETACH_SURFACE / ANR 的来源。
        if (!playerState.shouldLoadSource(loadKey)) {
            playerState.trace("loadEffect skip sameKey cost=${SystemClock.elapsedRealtime() - startedAt}ms")
            return@LaunchedEffect
        }
        // 换集 / 换线路：清掉上一集遗留状态（时长 / 进度 / 错误态 / 帧率 / 长按倍速）。
        // 不做 surface 重绑——TextureView 自 factory 创建起一直绑定，换源时 output 有效；
        // 此时重绑会同步阻塞主线程等渲染线程确认，而渲染线程正忙于 prepare + seek，
        // 必然超时报错（DETACH_SURFACE）。真正需要重绑的低频场景走下面的 rebind 分支。
        playerState.onMediaSourceSwitch()
        // 供进度帧预览取帧使用（MediaMetadataRetriever 需要原始地址与请求头）
        playerState.setMediaSource(url, headers)
        playerState.setVideoSource(url, headers, forceAdFilter)
        playerState.trace("loadEffect setVideoUrl done cost=${SystemClock.elapsedRealtime() - startedAt}ms")
        playerState.prepare()
        playerState.trace("loadEffect prepare done cost=${SystemClock.elapsedRealtime() - startedAt}ms")
        playerState.seekTo(videoPosition)
        playerState.trace("loadEffect seekTo done pos=${playerState.currentPosition}")
        playerState.setPlayWhenReady(true)
        playerState.showControlUi()
        // 画质增强 / 色彩辅助不再在这里重建：它们已改为「首帧渲染后再挂」——
        // onMediaSourceSwitch 先把管线清空让新源裸流起播，onRenderedFirstFrame 再挂回来。
        // 若在这里延时 reapply，会在首帧挂载后又触发一次无谓的管线重建，反而引入卡顿。
        playerState.trace(
            "loadEffect done cost=${SystemClock.elapsedRealtime() - startedAt}ms " +
                "state=${playerState.playbackState.value} playing=${playerState.isPlayerPlaying}",
        )
    }

    BackHandler {
        onBackPress()
    }

    // 定时关闭：到点自动暂停（保留播放页，用户可继续手动播放）。
    // 放在播放器层而不是控件层——控件层会随控制栏隐藏而移除，定时器必须一直有效。
    val sleepDeadline by SleepTimer.deadlineElapsedMs.collectAsState()
    LaunchedEffect(sleepDeadline) {
        val deadline = sleepDeadline ?: return@LaunchedEffect
        val remaining = deadline - android.os.SystemClock.elapsedRealtime()
        if (remaining > 0) delay(remaining)
        // 期间用户可能已经取消或改成了别的时间，只有仍是同一个截止时刻才真正执行
        if (SleepTimer.deadlineElapsedMs.value == deadline) {
            SleepTimer.markFired()
            playerState.control.pause()
            runCatching { Toast.makeText(context, "定时关闭：已暂停播放", Toast.LENGTH_SHORT).show() }
        }
    }
}

/**
 * 「一键还原」胶囊：显示当前缩放 / 旋转量，点击把画面还原到原始大小与角度。
 *
 * 之所以显示具体数值：双指手势没有刻度，用户往往不知道自己捏到了多少，
 * 有读数才能判断「要不要还原」以及「还原后差多少」。
 */
@Composable
private fun ResetTransformChip(
    scale: Float,
    rotation: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.RestartAlt,
            contentDescription = "还原画面",
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "还原 ${(scale * 100).toInt()}% · ${rotation.toInt()}°",
            color = Color.White,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

/**
 * 播放信息叠加层（分辨率 / 码率 / 编码 / 帧率）。
 *
 * 与 [VideoPlayerControl] 内的其它控件平级但**独立渲染、常驻显示**：即使用户点击屏幕让控制栏自动隐藏，
 * 这层信息仍保留在画面上，方便随时查看当前画质。位置刻意放在「顶部左侧、控制栏下方」，
 * 既避开返回 / 标题 / 右侧按钮，也避开底部播放控制条，不会遮挡任何可点击区域。
 */
@Composable
private fun StatsOverlay(stats: PlayerStats) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(start = 16.dp, top = 76.dp, end = 16.dp),
        contentAlignment = Alignment.TopStart
    ) {
        Column(
            modifier = Modifier
                .background(Color.Black.copy(0.6f), RoundedCornerShape(8.dp))
                .padding(12.dp)
        ) {
            Text("分辨率: ${stats.resolution}", color = Color.White, style = MaterialTheme.typography.bodySmall)
            // 轨道未声明码率时由分片实测推算，加「≈」标注避免被当成精确值
            val bitrate = if (stats.bitrateKbps > 0) {
                "${if (stats.bitrateEstimated) "≈" else ""}${stats.bitrateKbps} kbps"
            } else {
                "—"
            }
            Text("码率: $bitrate", color = Color.White, style = MaterialTheme.typography.bodySmall)
            Text("编码: ${stats.codec}", color = Color.White, style = MaterialTheme.typography.bodySmall)
            val fps = if (stats.frameRate > 0f) String.format("%.2f fps", stats.frameRate) else "—"
            Text("帧率: $fps", color = Color.White, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * 缓冲 / 加载浮层：播放器进入 BUFFERING（初始缓冲、卡顿重缓冲）时居中显示转圈，
 * 并附实时下载网速。网速取自 [VideoPlayerState.downloadSpeedBps]（字节/秒），按量级自动显示为
 * MB/S 或 KB/S；无近期下载（如已缓冲完、播本地缓存）时网速回落到 0，此时只显示转圈与文案。
 */
@Composable
private fun BufferingOverlay(state: VideoPlayerState) {
    val isLoading by state.isLoading
    val speed by state.downloadSpeedBps
    @Composable
    fun content() {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.size(42.dp),
                    strokeWidth = 3.dp,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "视频加载中…",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (speed > 0) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatNetworkSpeed(speed),
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
    if (state.animationsEnabled) {
        AnimatedVisibility(
            visible = isLoading,
            enter = fadeIn(),
            exit = fadeOut(),
        ) { content() }
    } else if (isLoading) {
        content()
    }
}

/** 把字节/秒格式化为 MB/S（≥1MB/s）或 KB/S，保留合适的精度。 */
private fun formatNetworkSpeed(bps: Long): String = when {
    bps >= 1_000_000L -> String.format("%.1f MB/S", bps / 1_000_000.0)
    bps >= 1000L -> String.format("%.0f KB/S", bps / 1000.0)
    else -> String.format("%.1f KB/S", bps / 1000.0)
}
