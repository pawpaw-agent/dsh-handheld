package com.dshhandheld.app

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 复制按钮：点击后短暂变为 check（约 1.5s），对齐 web IconActions / 代码块复制反馈。 */
@Composable
internal fun ChatCopyIconButton(
    text: String,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    iconSize: Dp = 15.dp,
) {
    val p = LocalDshPalette.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    MobIconButton(
        iconRes = if (copied) R.drawable.lucide_ic_check else R.drawable.lucide_ic_copy,
        contentDescription = if (copied) "已复制" else "复制",
        onClick = {
            onCopy(text)
            copied = true
        },
        modifier = modifier,
        size = size,
        iconSize = iconSize,
        tint = if (copied) p.accent else p.textTertiary,
    )
}

/** 用户消息附件中的文件卡（web 240×64：file badge + 名 + 扩展名/大小）。 */
@Composable
internal fun ChatFileCard(file: NativeFileAttachment, modifier: Modifier = Modifier) {
    val p = LocalDshPalette.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().widthIn(max = 240.dp).heightIn(min = 64.dp)
            .clip(shape).background(p.inputMajor).border(0.5.dp, p.borderL2, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileSheetBadge(file.name, tileSize = 28.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                file.name,
                color = p.textPrimary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOf(fileExtensionLabel(file.name), formatAttachmentSize(file.bytes)).filter { it.isNotBlank() }.joinToString(" ")
            if (meta.isNotBlank()) {
                Text(meta, color = p.textTertiary, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 用户消息附件区：图片 gallery + 文件卡，右对齐换行（web attachmentRow）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatUserAttachments(
    activity: NativeClientActivity,
    sessionId: String,
    images: List<NativeImageRef>,
    files: List<NativeFileAttachment>,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty() && files.isEmpty()) return
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (images.isNotEmpty()) {
            // 图片 gallery 自带宽高约束；放在 FlowRow 中按内容宽度占位。
            ChatImageGallery(activity, sessionId, images, alignEnd = true, modifier = Modifier)
        }
        files.forEach { ChatFileCard(it) }
    }
}

/** 消息图片 gallery：单张大图、多张 64dp 方块；点击打开全屏 lightbox。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatImageGallery(
    activity: NativeClientActivity,
    sessionId: String,
    images: List<NativeImageRef>,
    alignEnd: Boolean,
    modifier: Modifier = Modifier,
) {
    if (images.isEmpty()) return
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    val tiles = images.size > 1
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (alignEnd) Alignment.End else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        images.forEachIndexed { index, ref ->
            ChatImageTile(activity, sessionId, ref, tile = tiles, onClick = { previewIndex = index })
        }
    }
    previewIndex?.let { index ->
        if (index in images.indices) {
            ChatImageLightbox(
                activity = activity,
                sessionId = sessionId,
                images = images,
                index = index,
                onIndexChange = { previewIndex = it },
                onDismiss = { previewIndex = null },
            )
        } else {
            previewIndex = null
        }
    }
}

@Composable
private fun ChatImageTile(
    activity: NativeClientActivity,
    sessionId: String,
    ref: NativeImageRef,
    tile: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalDshPalette.current
    val density = LocalDensity.current
    var bitmap by remember(ref.attachmentJson) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(ref.attachmentJson) { mutableStateOf(false) }
    LaunchedEffect(sessionId, ref.attachmentJson) {
        val loaded = runCatching { activity.loadImage(sessionId, ref.attachmentJson) }.getOrNull()
        bitmap = loaded
        failed = loaded == null
    }
    val loaded = bitmap
    val shape = RoundedCornerShape(20.dp)
    if (tile) {
        Box(
            Modifier.size(64.dp).clip(shape).background(p.imageFrameBg).border(0.5.dp, p.borderL2, shape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (loaded != null) {
                Image(bitmap = loaded.asImageBitmap(), contentDescription = ref.name.ifBlank { "图片" }, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else if (failed) {
                Icon(painterResource(R.drawable.lucide_ic_image), null, tint = p.textCaption, modifier = Modifier.size(22.dp))
            } else {
                CircularProgressIndicator(color = p.accent, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
            }
        }
    } else {
        val wDp = if (loaded != null) with(density) { loaded.width.toDp() } else 160.dp
        val hDp = if (loaded != null) with(density) { loaded.height.toDp() } else 90.dp
        val scale = if (loaded != null && wDp.value > 0f && hDp.value > 0f) minOf(1f, 300f / wDp.value, 320f / hDp.value) else 1f
        val targetW = (wDp.value * scale).coerceAtLeast(44f).dp
        val targetH = (hDp.value * scale).coerceAtLeast(44f).dp
        Box(
            Modifier.width(targetW).height(targetH).clip(shape).background(p.imageFrameBg).border(0.5.dp, p.borderL2, shape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (loaded != null) {
                Image(bitmap = loaded.asImageBitmap(), contentDescription = ref.name.ifBlank { "图片" }, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else if (failed) {
                Icon(painterResource(R.drawable.lucide_ic_image), null, tint = p.textCaption, modifier = Modifier.size(22.dp))
            } else {
                CircularProgressIndicator(color = p.accent, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** 全屏图片预览（web ImageLightbox）：适应屏幕、点击背景/左上关闭、返回键关闭。 */
internal const val IMAGE_LIGHTBOX_MIN_ZOOM = 1f
internal const val IMAGE_LIGHTBOX_MAX_ZOOM = 6f

internal fun lightboxZoomAfter(current: Float, gestureZoom: Float, maxZoom: Float = IMAGE_LIGHTBOX_MAX_ZOOM): Float =
    (current * gestureZoom).coerceIn(IMAGE_LIGHTBOX_MIN_ZOOM, maxZoom.coerceAtLeast(IMAGE_LIGHTBOX_MIN_ZOOM))

internal fun lightboxPanLimit(zoom: Float, extentPx: Float): Float =
    ((zoom - 1f).coerceAtLeast(0f) * extentPx.coerceAtLeast(0f) * 0.5f)

/** 共享全屏图片 lightbox（web ImageLightbox）：暗遮罩 + 居中 Fit + 右上关闭，点击遮罩/返回关闭；附件图与 Markdown 图片共用。 */
@Composable
internal fun ImageLightboxDialog(
    bitmap: ImageBitmap?,
    alt: String,
    loading: Boolean = false,
    onDismiss: () -> Unit,
    onCopy: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    positionLabel: String? = null,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
) {
    val p = LocalDshPalette.current
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(160, easing = FastOutSlowInEasing)) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }
                .background(Color(0xF20A0A0C))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            val density = LocalDensity.current
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 56.dp),
                contentAlignment = Alignment.Center,
            ) {
                val wPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val hPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
                var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
                var rotation by remember(bitmap) { mutableIntStateOf(0) }
                val fitMetrics = remember(bitmap, wPx, hPx, rotation) {
                    if (bitmap != null) {
                        imagePreviewFit(wPx, hPx, bitmap.width.toFloat(), bitmap.height.toFloat(), rotation)
                    } else {
                        ImagePreviewFit(fit = 1f, baseScale = 1f)
                    }
                }
                val percent = ((fitMetrics.fit * zoom) * 100f).roundToInt()
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(bitmap, wPx, hPx) {
                            detectTransformGestures { _, pan, gestureZoom, _ ->
                                val next = lightboxZoomAfter(zoom, gestureZoom)
                                zoom = next
                                if (next <= 1.01f) {
                                    offset = Offset.Zero
                                } else {
                                    val maxX = lightboxPanLimit(next, wPx)
                                    val maxY = lightboxPanLimit(next, hPx)
                                    offset = Offset(
                                        (offset.x + pan.x).coerceIn(-maxX, maxX),
                                        (offset.y + pan.y).coerceIn(-maxY, maxY),
                                    )
                                }
                            }
                        }
                        .pointerInput(bitmap) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (zoom > 1.01f) {
                                        zoom = 1f
                                        offset = Offset.Zero
                                    } else {
                                        zoom = 2f
                                        offset = Offset.Zero
                                    }
                                },
                                onTap = {},
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = alt.ifBlank { "图片预览" },
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                val layerScale = zoom * fitMetrics.baseScale
                                scaleX = layerScale
                                scaleY = layerScale
                                rotationZ = rotation.toFloat()
                                translationX = offset.x
                                translationY = offset.y
                            },
                            contentScale = ContentScale.Fit,
                        )
                    } else if (loading) {
                        CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(errorMessage ?: "图片不可用", color = Color(0xFFE0E0E4), fontSize = 13.sp)
                            if (onRetry != null) {
                                Text(
                                    "重试",
                                    color = p.accent,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onRetry).padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    if (bitmap != null) {
                        Row(
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                                .clip(RoundedCornerShape(20.dp)).background(Color(0xCC1A1A1E))
                                .border(0.5.dp, Color(0x44FFFFFF), RoundedCornerShape(20.dp))
                                .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                percent.toString() + "%",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                            Text(
                                "重置",
                                color = p.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    zoom = 1f
                                    offset = Offset.Zero
                                    rotation = 0
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            Text(
                                "旋转",
                                color = p.accent,
                                fontSize = 12.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    rotation = nextImageRotation(rotation)
                                    offset = Offset.Zero
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            if (onCopy != null) {
                                Text(
                                    "复制",
                                    color = p.accent,
                                    fontSize = 12.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onCopy).padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            if (onShare != null) {
                                Text(
                                    "分享",
                                    color = p.accent,
                                    fontSize = 12.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onShare).padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            if (onSave != null) {
                                Text(
                                    "保存",
                                    color = p.accent,
                                    fontSize = 12.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSave).padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
            positionLabel?.let { label ->
                Text(
                    label,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0x66000000)).padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            if (onPrevious != null) {
                MobIconButton(
                    iconRes = R.drawable.lucide_ic_chevron_left,
                    contentDescription = "上一张图片",
                    onClick = onPrevious,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
                    tint = Color.White,
                    background = Color(0x66000000),
                    size = 40.dp,
                    iconSize = 20.dp,
                )
            }
            if (onNext != null) {
                MobIconButton(
                    iconRes = R.drawable.lucide_ic_chevron_right,
                    contentDescription = "下一张图片",
                    onClick = onNext,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                    tint = Color.White,
                    background = Color(0x66000000),
                    size = 40.dp,
                    iconSize = 20.dp,
                )
            }
            MobIconButton(
                iconRes = R.drawable.lucide_ic_x,
                contentDescription = "关闭图片预览",
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
                tint = Color.White,
                background = Color(0x66000000),
                size = 36.dp,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
internal fun ChatImageLightbox(
    activity: NativeClientActivity,
    sessionId: String,
    images: List<NativeImageRef>,
    index: Int,
    onIndexChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val ref = images.getOrNull(index) ?: return
    var bitmap by remember(ref.attachmentJson) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(ref.attachmentJson) { mutableStateOf(false) }
    var reloadKey by remember(ref.attachmentJson) { mutableStateOf(0) }
    LaunchedEffect(sessionId, ref.attachmentJson, reloadKey) {
        failed = false
        val loaded = runCatching { activity.loadImage(sessionId, ref.attachmentJson) }.getOrNull()
        bitmap = loaded
        failed = loaded == null
    }
    ShareableImageLightboxDialog(
        bitmap = bitmap?.asImageBitmap(),
        alt = ref.name.ifBlank { "图片预览" },
        loading = bitmap == null && !failed,
        errorMessage = if (failed) "图片加载失败" else null,
        onRetry = if (failed) ({ reloadKey++ }) else null,
        positionLabel = if (images.size > 1) (index + 1).toString() + " / " + images.size.toString() else null,
        onPrevious = if (index > 0) ({ onIndexChange(index - 1) }) else null,
        onNext = if (index < images.lastIndex) ({ onIndexChange(index + 1) }) else null,
        onDismiss = onDismiss,
    )
}

/**
 * 带复制/分享动作的图片灯箱包装：聊天图片、Markdown 图片（会话/文件预览）共用。
 * 把当前 ImageBitmap 以 PNG 写入 cache/shared，再走 FileProvider 复制到剪贴板或系统分享。
 */
@Composable
internal fun ShareableImageLightboxDialog(
    bitmap: ImageBitmap?,
    alt: String,
    loading: Boolean = false,
    onDismiss: () -> Unit,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    positionLabel: String? = null,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun shortToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    fun preparePng(onReady: (java.io.File) -> Unit) {
        val image = bitmap?.asAndroidBitmap() ?: return
        scope.launch {
            val file = withContext(Dispatchers.IO) { NativeFileStore.writeImageToSharedCache(context, image, alt.ifBlank { "image" }) }
            if (file == null) {
                shortToast("无法准备图片文件")
            } else {
                onReady(file)
            }
        }
    }
    ImageLightboxDialog(
        bitmap = bitmap,
        alt = alt,
        loading = loading,
        onDismiss = onDismiss,
        errorMessage = errorMessage,
        onRetry = onRetry,
        positionLabel = positionLabel,
        onPrevious = onPrevious,
        onNext = onNext,
        onCopy = {
            preparePng { file ->
                val ok = NativeFileStore.copyImageToClipboard(context, file, file.name)
                shortToast(if (ok) "已复制图片" else "复制图片失败")
            }
        },
        onShare = {
            preparePng { file ->
                if (!NativeFileStore.share(context, file, file.name, "image/png")) {
                    shortToast("没有可用的分享目标")
                }
            }
        },
        onSave = {
            val image = bitmap?.asAndroidBitmap()
            if (image != null) {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { NativeFileStore.saveImagePngToDownloads(context, image, alt.ifBlank { "image" }) }
                    shortToast(if (saved != null) "已保存到 " + saved else "保存图片失败")
                }
            }
        },
    )
}

/** 回到底部浮动按钮：内部读 derived state，滚动时只重组本组件，不牵动整页。 */
@Composable
internal fun ChatToBottomButton(
    listState: androidx.compose.foundation.lazy.LazyListState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    val atBottom by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            info.totalItemsCount == 0 || info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1
        }
    }
    AnimatedVisibility(
        visible = enabled && !atBottom,
        enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.85f),
        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f),
        modifier = modifier,
    ) {
        Box(
            Modifier.size(34.dp)
                .shadow(6.dp, CircleShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.10f))
                .clip(CircleShape).background(p.floatingFill).border(0.5.dp, p.borderL3, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.lucide_ic_chevron_down), "回到底部", tint = p.textPrimary, modifier = Modifier.size(16.dp))
        }
    }
}

/** 已完成 Turn 尾部操作行（web TurnTailNodeView）：每个 Turn 一条，28dp 高。 */
@Composable
internal fun ChatTurnActionsRow(
    tail: ChatTurnTail,
    onCopy: (String) -> Unit,
    onBranch: () -> Unit,
    onBranchUnavailable: () -> Unit,
    feedbackRating: String? = null,
    onFeedback: (String) -> Unit,
    readAloudActive: Boolean = false,
    onToggleReadAloud: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = LocalDshPalette.current
    var usageOpen by remember(tail.anchorRowKey) { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        ChatCopyIconButton(text = tail.text, onCopy = onCopy, size = 28.dp, iconSize = 15.dp)
        MobIconButton(
            iconRes = R.drawable.lucide_ic_like,
            contentDescription = if (feedbackRating == "positive") "取消标记" else "好的回答",
            onClick = { onFeedback("positive") },
            size = 28.dp,
            iconSize = 15.dp,
            tint = if (feedbackRating == "positive") p.accent else p.textTertiary,
        )
        MobIconButton(
            iconRes = R.drawable.lucide_ic_dislike,
            contentDescription = if (feedbackRating == "negative") "取消标记" else "有问题的回答",
            onClick = { onFeedback("negative") },
            size = 28.dp,
            iconSize = 15.dp,
            tint = if (feedbackRating == "negative") p.accent else p.textTertiary,
        )
        MobIconButton(
            iconRes = R.drawable.lucide_ic_branch,
            contentDescription = if (tail.branchable) "在新对话中分支" else "仅可从已完成轮次的最后一条消息分支",
            onClick = { if (tail.branchable) onBranch() else onBranchUnavailable() },
            modifier = if (tail.branchable) Modifier else Modifier.alpha(0.35f),
            size = 28.dp,
            iconSize = 15.dp,
            tint = p.textTertiary,
        )
        if (onToggleReadAloud != null) {
            MobIconButton(
                iconRes = R.drawable.lucide_ic_volume_2,
                contentDescription = if (readAloudActive) "停止朗读" else "朗读回答",
                onClick = onToggleReadAloud,
                size = 28.dp,
                iconSize = 15.dp,
                tint = if (readAloudActive) p.accent else p.textTertiary,
            )
        }
        Spacer(Modifier.weight(1f))
        val clock = formatMessageClock(tail.time)
        if (tail.usageTotal != null || clock.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
                if (tail.usageTotal != null) {
                    Row(
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { usageOpen = true }.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.lucide_ic_database), null, tint = p.textTertiary, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("用量 ${formatTokenCount(tail.usageTotal)} tok", color = p.textTertiary, fontSize = 11.5.sp, maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (clock.isNotBlank()) Text(clock, color = p.textTertiary, fontSize = 11.5.sp, maxLines = 1)
            }
        }
    }
    if (usageOpen) ChatTurnUsageDialog(tail = tail, onDismiss = { usageOpen = false })
}

/** Turn 用量明细弹窗（对齐 web TurnUsagePanel：总计/路由/未缓存输入/缓存读取/缓存写入/输出与缓存命中）。 */
@Composable
private fun ChatTurnUsageDialog(tail: ChatTurnTail, onDismiss: () -> Unit) {
    val p = LocalDshPalette.current
    val total = tail.usageTotal ?: 0L
    val prompt = if (tail.usageOutput != null) (total - tail.usageOutput).coerceAtLeast(0L) else 0L
    val cacheHit = tail.usageCacheRead?.let { formatCacheHitPercent(it, prompt) }
    ChatFadeDialog(visible = true, onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxSize().background(p.scrim).clickable(onClick = onDismiss).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 380.dp).clip(RoundedCornerShape(18.dp))
                    .background(p.layer2).border(0.5.dp, p.borderL2, RoundedCornerShape(18.dp))
                    .clickable(onClick = {}).padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.lucide_ic_database), null, tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("本轮用量", color = p.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(formatExactTokenCount(total) + " tok", color = p.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.borderL2))
                Spacer(Modifier.height(6.dp))
                if (tail.usageRoute.isNotBlank()) ChatUsageRow("提供方 / 模型", tail.usageRoute)
                if (cacheHit != null) ChatUsageRow("缓存命中", cacheHit)
                tail.usageInput?.let { ChatUsageRow("未缓存输入", formatExactTokenCount(it) + " tok") }
                tail.usageCacheRead?.let { ChatUsageRow("缓存读取", formatExactTokenCount(it) + " tok") }
                tail.usageCacheWrite?.takeIf { it != 0L }?.let { ChatUsageRow("缓存写入", formatExactTokenCount(it) + " tok") }
                tail.usageOutput?.let { output ->
                    val suffix = tail.usageReasoning?.let { "（其中推理 " + formatExactTokenCount(it) + " tok）" }.orEmpty()
                    ChatUsageRow("输出", formatExactTokenCount(output) + " tok" + suffix)
                }
                Spacer(Modifier.height(10.dp))
                MobButton("关闭", onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ChatUsageRow(label: String, value: String) {
    val p = LocalDshPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.textTertiary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(value, color = p.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(1.4f))
    }
}

/** 带入场/退场淡出的会话页 Dialog 宿主：可见性由父状态驱动，关闭时先淡出再卸载。 */
@Composable
internal fun ChatFadeDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    var rendered by remember { mutableStateOf(false) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            rendered = true
            alpha.snapTo(0f)
            alpha.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
        } else if (rendered) {
            alpha.animateTo(0f, tween(150, easing = FastOutSlowInEasing))
            rendered = false
        }
    }
    if (rendered) {
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { content() }
        }
    }
}
