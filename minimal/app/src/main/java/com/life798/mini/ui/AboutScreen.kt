package com.life798.mini.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.BuildConfig
import com.life798.mini.R
import com.life798.mini.ui.effect.BgEffectBackground
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

// ---------------------------------------------------------------------------
// Structure copied from the miuix example app's AboutPage (example/shared/src/
// commonMain/kotlin/AboutPage.kt): transparent collapsing top bar, fixed hero
// (icon / wordmark / version) that fades out element by element, OS3 flowing
// background, and a first list item anchored to the screen bottom (Spacer +
// fillParentMaxHeight) so the cards sit at the bottom of the first screen and
// scroll up as one. Only the artwork (our glass logo mark + wordmark) and the
// card rows differ from the original.
// ---------------------------------------------------------------------------

@Composable
fun AboutPage(
    padding: PaddingValues,
    isActive: Boolean,
    state: UiState,
    onCheckUpdate: () -> Unit,
    onOpenReferences: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sourceUrl = stringResource(R.string.source_code_url)
    val density = LocalDensity.current
    val inspectionMode = LocalInspectionMode.current
    val topAppBarScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val lazyListState = rememberLazyListState()

    // 0 = resting, 1 = hero scrolled away; normalized over the hero spacer (the
    // example page's driver).
    val scrollProgress by remember {
        derivedStateOf {
            when {
                lazyListState.firstVisibleItemIndex > 0 -> 1f

                else -> {
                    val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == LOGO_SPACER_KEY }
                    if (spacer != null && spacer.size > 0) {
                        (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }
    val collapsed by remember { derivedStateOf { scrollProgress == 1f } }

    // 淡出结束后（alpha 已归零）关掉玻璃效果：textureBlur 每帧要走多级离屏 + RuntimeShader，
    // 标题区域比图标大，收起来后没必要继续算。用 derivedStateOf 包一层，
    // 只在 0.5 这个阈值翻转时重组，而不是每帧。
    val heroGlassEnabled by remember { derivedStateOf { scrollProgress < 0.5f } }

    val darkMode = isSystemInDarkTheme()
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = if (isRuntimeShaderSupported()) {
        rememberLayerBackdrop {
            drawRect(surface)
            drawContent()
        }
    } else {
        null
    }

    var heroHeightDp by remember { mutableStateOf(280.dp) }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                navigationIcon = { onBack?.let { IconButton(onClick = it) { Icon(MiuixIcons.Back, "返回") } } },
                title = stringResource(R.string.about_tab),
                scrollBehavior = topAppBarScrollBehavior,
                color = if (collapsed) surface else Color.Transparent,
                titleColor = MiuixTheme.colorScheme.onSurface.copy(
                    alpha = ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f),
                ),
            )
        },
    ) { innerPadding ->
        val contentTopPadding = innerPadding.calculateTopPadding()

        BgEffectBackground(
            dynamicBackground = isActive && !inspectionMode,
            isFullSize = true,
            modifier = Modifier.fillMaxSize(),
            bgModifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier,
            alpha = { 1f - scrollProgress },
        ) {
            // Fixed hero. Each element fades out in sequence — version first, then
            // the wordmark, then the icon — exactly like the example page.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = contentTopPadding + HERO_EXTRA_TOP + 52.dp)
                    .onSizeChanged { size ->
                        with(density) { heroHeightDp = size.height.toDp() }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GlassArtwork(
                    resourceId = R.drawable.about_logo_mark,
                    backdrop = backdrop,
                    darkMode = darkMode,
                    blurRadius = 200f,
                    shape = RectangleShape,
                    modifier = Modifier
                        .size(88.dp)
                        .graphicsLayer {
                            val progress = ((scrollProgress - 0.35f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1f - progress
                            scaleX = 1f - (progress * 0.05f)
                            scaleY = 1f - (progress * 0.05f)
                        },
                )
                Spacer(Modifier.height(18.dp))
                // 文字 logo：动画参数与图标完全一致（起点 0.20、跨度 0.15、缩放 5%）。
                //
                // 填色跟图标走同一套玻璃遮罩：采样身后背景 → 模糊 → 混色，字形 alpha 当
                // DstIn 遮罩。参数抄自 miuix 官方示例 AboutPage.kt:256-284，它也是图标与标题
                // 共用 logoBlend —— 只有材质一致，两块才不会被看成「一个玻璃一个塑料贴纸」。
                //
                // 之前那版用 drawWithContent + BlendMode.SrcIn 盖实色渐变，两个问题：
                // 1) 材质不同（不采样、不模糊），跟图标凑不到一起；
                // 2) linearGradient 默认左上→右下对角，40sp 粗体横跨 240dp，
                //    每个字落在渐变的不同位置，看起来像彩色标签。
                //
                // 字体换成霞鹜漫黑（马克笔手写体）的三字子集，见 res/font/yst_marker.ttf。
                // 艺术字自带笔重，不要叠 fontWeight.Bold —— 会被二次加粗、笔画糊死。
                // 三个字比原来七个字短，字号从 40sp 提到 48sp 撑住版面。
                //
                // color 必须保留：textureBlur 在 shader 不可用时会自动降级，靠它出字。
                Text(
                    text = "一水通",
                    fontSize = 48.sp,
                    fontFamily = YstTitleFont,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .graphicsLayer {
                            val progress = ((scrollProgress - 0.20f) / 0.15f).coerceIn(0f, 1f)
                            alpha = 1f - progress
                            scaleX = 1f - (progress * 0.05f)
                            scaleY = 1f - (progress * 0.05f)
                        }
                        .then(
                            glassEffectModifier(
                                backdrop = backdrop,
                                darkMode = darkMode,
                                blurRadius = 200f,
                                enabled = heroGlassEnabled,
                            )
                        ),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})",
                    modifier = Modifier.graphicsLayer {
                        val progress = ((scrollProgress - 0.05f) / 0.15f).coerceIn(0f, 1f)
                        alpha = 1f - progress
                        scaleX = 1f - (progress * 0.05f)
                        scaleY = 1f - (progress * 0.05f)
                    },
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 14.sp,
                )
            }

            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = contentTopPadding,
                    start = 16.dp,
                    end = 16.dp,
                ),
            ) {
                item(key = LOGO_SPACER_KEY) {
                    // Hero area + the example page's 126dp scroll budget.
                    Spacer(
                        Modifier.height(
                            heroHeightDp + 52.dp + HERO_EXTRA_TOP + 126.dp,
                        ),
                    )
                }
                item(key = "about") {
                    Box {
                        Spacer(Modifier.fillParentMaxHeight())
                        Column(
                            modifier = Modifier.padding(
                                bottom = padding.calculateBottomPadding() + 28.dp,
                            ),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                SectionTitle(stringResource(R.string.about_developer))
                                DeveloperCard()
                            }
                            Spacer(Modifier.height(12.dp))
                            Card(modifier = Modifier.fillMaxWidth()) {
                                ArrowPreference(
                                    title = stringResource(R.string.about_source_code),
                                    endActions = {
                                        Text(
                                            text = stringResource(R.string.source_repository),
                                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                        )
                                    },
                                    onClick = { context.openLink(sourceUrl) },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.about_references),
                                    onClick = onOpenReferences,
                                )
                                // 检查更新：右侧显示当前状态，点击触发一次手动检查
                                ArrowPreference(
                                    title = stringResource(R.string.about_check_update),
                                    endActions = {
                                        Text(
                                            text = when {
                                                state.updateChecking -> "检查中…"
                                                state.updateError != null -> "检查失败"
                                                state.updateUpToDate -> "已是最新"
                                                else -> BuildConfig.VERSION_NAME
                                            },
                                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                                            color = if (state.updateError != null) {
                                                MiuixTheme.colorScheme.error
                                            } else {
                                                MiuixTheme.colorScheme.onSurfaceVariantActions
                                            },
                                        )
                                    },
                                    onClick = onCheckUpdate,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 关于页顶部「玻璃」效果的唯一来源：采样身后背景 → 模糊 → 混色，再用内容自身的 alpha
 * 做 DstIn 遮罩（所以字形/图形之外不落色）。
 *
 * 图标和 wordmark 必须共用这一个函数，否则两边参数一漂移就又变成两种材质。
 * 参数与 miuix 官方示例 AboutPage.kt:256-284 的标题写法一致。
 *
 * backdrop 为 null 表示运行时不支持 RuntimeShader，此时返回空 Modifier，
 * 调用方的 color 参数负责兜底出字。
 */
@Composable
private fun glassEffectModifier(
    backdrop: LayerBackdrop?,
    darkMode: Boolean,
    blurRadius: Float,
    shape: Shape = RectangleShape,
    enabled: Boolean = true,
): Modifier {
    if (backdrop == null) return Modifier
    val blendColors = remember(darkMode) { aboutArtworkBlendColors(darkMode) }
    return Modifier.textureBlur(
        backdrop = backdrop,
        shape = shape,
        blurRadius = blurRadius,
        noiseCoefficient = 0f,
        colors = BlurDefaults.blurColors(blendColors = blendColors),
        contentBlendMode = BlendMode.DstIn,
        enabled = enabled,
    )
}

@Composable
private fun GlassArtwork(
    resourceId: Int,
    backdrop: LayerBackdrop?,
    darkMode: Boolean,
    blurRadius: Float,
    shape: Shape,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    Image(
        painter = painterResource(resourceId),
        contentDescription = null,
        contentScale = contentScale,
        modifier = modifier.then(
            glassEffectModifier(
                backdrop = backdrop,
                darkMode = darkMode,
                blurRadius = blurRadius,
                shape = shape,
            )
        ),
    )
}

private fun aboutArtworkBlendColors(darkMode: Boolean): List<BlendColorEntry> =
    if (darkMode) {
        listOf(
            BlendColorEntry(Color(0xE6A1A1A1), BlurBlendMode.ColorDodge),
            BlendColorEntry(Color(0x4DE6E6E6), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xFF1AF500), BlurBlendMode.Lab),
        )
    } else {
        listOf(
            BlendColorEntry(Color(0xCC4A4A4A), BlurBlendMode.ColorBurn),
            BlendColorEntry(Color(0xFF4F4F4F), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xFF1AF200), BlurBlendMode.Lab),
        )
    }

@Composable
private fun DeveloperCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(),
        onClick = { context.openLink(DEVELOPER_URL) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.about_avatar),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .border(2.dp, Color.White.copy(alpha = 0.68f), CircleShape),
            )
            Column(modifier = Modifier.padding(start = 14.dp)) {
                Text(
                    text = stringResource(R.string.about_developer_name),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = "@" + stringResource(R.string.about_developer_id),
                    modifier = Modifier.padding(top = 1.dp),
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "›",
                fontSize = 32.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
    }
}

/**
 * Opens a link without letting a missing browser take the app down: with Android 11
 * package visibility an unresolvable VIEW intent throws instead of doing nothing.
 */
@Composable
private fun SectionTitle(title: String) {
    SmallTitle(
        text = title,
        modifier = Modifier.padding(top = 4.dp),
        insideMargin = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    )
}

private const val LOGO_SPACER_KEY = "logoSpacer"
private const val DEVELOPER_URL = "https://github.com/Foxley-0/YiShuiTong"

/**
 * 标题艺术字：霞鹜漫黑（LXGW Marker Gothic）只保留「一水通」三个字的子集，1.8 KB。
 *
 * 按 SIL OFL 的保留名称条款，做过裁剪的衍生字体不能再叫原名，所以内部的
 * family / PostScript 名改成了 YST Marker，版权与授权声明仍保留在字体里。
 *
 * 放在文件顶层而不是 composable 内部：FontFamily 每次重组新建会触发字形重新加载。
 */
private val YstTitleFont: FontFamily = FontFamily(Font(R.font.yst_marker))

private val HERO_EXTRA_TOP = 40.dp
