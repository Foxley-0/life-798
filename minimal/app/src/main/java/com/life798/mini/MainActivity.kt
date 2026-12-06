package com.life798.mini

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import com.life798.mini.core.AppLog
import com.life798.mini.core.Platform
import com.life798.mini.core.laundry.LaundryPhase
import com.life798.mini.core.water.PgWaterPhase
import com.life798.mini.ui.devicecard.DeviceKind
import com.life798.mini.scan.QrParser
import com.life798.mini.scan.QrResult
import com.life798.mini.ui.water.PangguaiWaterViewModel
import com.life798.mini.ui.water.toWaterUi
import com.life798.mini.core.CameraController
import com.life798.mini.core.UiPrefs
import com.life798.mini.ui.AboutPage
import com.life798.mini.ui.ReferencesScreen
import com.life798.mini.ui.AppViewModel
import com.life798.mini.ui.AppearanceScreen
import com.life798.mini.ui.BillTransferScreen
import com.life798.mini.ui.LoginScreen
import com.life798.mini.ui.PangguaiWashingScreen
import com.life798.mini.ui.LoginMode
import com.life798.mini.ui.MainTabsPagerState
import com.life798.mini.ui.MiniTheme
import com.life798.mini.ui.components.LocalBarBlurBackdrop
import com.life798.mini.ui.components.liquid.IosLiquidGlassNavigationBar
import top.yukonga.miuix.kmp.basic.NavigationItem
import com.life798.mini.ui.ScanScreen
import com.life798.mini.ui.SettingsScreen
import com.life798.mini.ui.StartScreen
import com.life798.mini.ui.UsingScreen
import com.life798.mini.ui.THEME_DARK
import com.life798.mini.ui.THEME_LIGHT
import com.life798.mini.ui.UiState
import com.life798.mini.ui.UpdateDialog
import com.life798.mini.ui.UsageScreen
import com.life798.mini.ui.openLink
import com.life798.mini.ui.components.BarBackdropContent
import com.life798.mini.ui.components.BarBlurHost
import com.life798.mini.ui.components.barBlurBackground
import com.life798.mini.ui.isDarkTheme
import com.life798.mini.ui.PangguaiStartScreen
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.FloatingToolbarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Months
import top.yukonga.miuix.kmp.icon.extended.Scan
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 底栏页号。0 扫描 / 1 用量 / 2 设置。
 *
 * 以前用 `Tab` 枚举 + 两个映射函数互转，切换链路是
 * 「点击 → 枚举 → 页号 → 写 tab → 副作用监听 tab → 滚」，
 * 中间隔着一层状态和一次重组，连点必然丢。现在全程只用一个 Int。
 */
private const val PAGE_SCAN = 0
private const val PAGE_COUNT = 3

/**
 * 路由。TABS 是底部导航的根，其余都是叠在它上面的二级页。
 *
 * START 与 USING 是两个独立页面，不是一个页面两种状态：
 * 启动只负责开，关闭只负责关。之前挤在一页里，靠 `deviceRunning` 猜该显示哪个按钮，
 * 状态一乱就点错。
 *
 * 返回键只做一件事：出栈。所有页面都不再自己挂 BackHandler。
 */
private enum class Route { TABS, START, USING, ABOUT, THEME, REFERENCES, BILL_DATA, ADD_ACCOUNT, PANGGUAI_START, PANGGUAI_WASHING, PANGGUAI_WATER_START, PANGGUAI_WATER_USING }

private val RouteStackSaver = listSaver<List<String>, String>(
    save = { it },
    restore = { it }
)

private const val MAX_STACK_DEPTH = 5

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val vm: AppViewModel = viewModel()
            val state by vm.ui.collectAsState()
            val prefs = remember { UiPrefs(this) }

            var themeMode by rememberSaveable { mutableIntStateOf(prefs.themeMode) }
            var accentMode by rememberSaveable { mutableIntStateOf(prefs.accentMode) }
            var bottomBarStyle by rememberSaveable { mutableIntStateOf(prefs.bottomBarStyle) }

            val dark = isDarkTheme(themeMode)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT
                    ) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT
                    ) { dark }
                )
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }

            MiniTheme(themeMode = themeMode, accentMode = accentMode) {
                MiniApp(
                    state = state,
                    vm = vm,
                    themeMode = themeMode,
                    accentMode = accentMode,
                    bottomBarStyle = bottomBarStyle,
                    onThemeMode = {
                        themeMode = it
                        prefs.themeMode = it
                    },
                    onAccentMode = {
                        accentMode = it
                        prefs.accentMode = it
                    },
                    onBottomBarStyle = {
                        bottomBarStyle = it
                        prefs.bottomBarStyle = it
                    }
                )
            }
        }
    }

    /**
     * 退到后台必须释放相机。
     *
     * CameraX 的 bindToLifecycle 绑的是 Activity 生命周期：STOPPED 时自动解绑、
     * RESUMED 时**自动重绑**。不在这里释放，切出去再回来相机会自己亮 ——
     * 违反「只有按钮能开」。
     */
    override fun onStop() {
        super.onStop()
        CameraController.release("应用退到后台")
    }
}

private enum class Phase { LOADING, LOGIN, MAIN }

@Composable
private fun MiniApp(
    state: UiState,
    vm: AppViewModel,
    themeMode: Int,
    accentMode: Int,
    bottomBarStyle: Int,
    onThemeMode: (Int) -> Unit,
    onAccentMode: (Int) -> Unit,
    onBottomBarStyle: (Int) -> Unit
) {
    // 与 MainContent 共享同一个 Activity 级 ViewModel 实例
    val waterVm: PangguaiWaterViewModel = viewModel()
    val waterState by waterVm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    /**
     * Pager 提到这里，是导航栏能「跟手」的前提：底栏和内容页必须读同一个 Pager。
     *
     * 高亮状态不直接读 `pagerState`，统一交给 [MainTabsPagerState] ——
     * 点击瞬间置位、滑动时跟随、动画期间不被中间页污染，三件事它自己管。
     */
    val pagerState = rememberPagerState(initialPage = PAGE_SCAN) { PAGE_COUNT }
    val tabs = remember(pagerState, scope) { MainTabsPagerState(pagerState, scope) }

    /**
     * 手指滑动 / 点击动画结束时同步高亮，**同时释放相机**。
     *
     * 释放为什么挂在这里：底栏高亮跟手就靠这个 effect，
     * 它读的是 Pager 外层的 pagerState，不在 LazyLayout 的 item 作用域里，
     * 不受「预加载页不重组」影响。它失灵的话导航栏会一起坏 —— 从没发生过。
     *
     * 没有 delay：离开就释放，不给自己留缓冲。
     */
    LaunchedEffect(pagerState.currentPage) {
        tabs.syncPage()
        if (pagerState.currentPage != PAGE_SCAN) {
            CameraController.release("滑到第 ${pagerState.currentPage} 页")
        }
    }

    var stack by rememberSaveable(stateSaver = RouteStackSaver) {
        mutableStateOf(emptyList<String>())
    }
    var lastBackAt by remember { mutableLongStateOf(0L) }
    // 返回节流：动画期间连按两次会一次退两层
    var lastNavAt by remember { mutableLongStateOf(0L) }
    // 动画方向：push 往右进，pop 往左出（不能靠"目标是不是 TABS"判断）
    var navForward by remember { mutableStateOf(true) }

    /**
     * 切 tab 的唯一入口。
     *
     * 不再「写 tab → 副作用监听到 tab 变了再滚」：那条链路中间隔着一次重组，
     * 连点时后一次点击会被 Pager 回写的状态覆盖，表现为点了没反应。
     * 现在点击直接推 [MainTabsPagerState.selectedPage] 并滚，只有一个源。
     *
     * 离开扫码页时在这里同步释放相机 —— 在动画开始之前就停，
     * 不依赖 effect、不依赖重组、不依赖任何状态传播。
     */
    fun goTab(index: Int) {
        AppLog.i("Nav", "切换 tab → $index")
        if (index != PAGE_SCAN) CameraController.release("点击底栏切到第 $index 页")
        tabs.animateToPage(index)
    }

    // 登录态失效（主动登出 / token 过期）时把导航整体归零。
    // 否则重新登录会直接落在上一次停留的页面，甚至卡在一个没有设备号的启动页。
    LaunchedEffect(state.loggedIn) {
        if (!state.loggedIn) {
            if (stack.isNotEmpty() || tabs.selectedPage != PAGE_SCAN) {
                AppLog.i("Nav", "登录态失效，重置导航 stack=$stack page=${tabs.selectedPage}")
            }
            stack = emptyList()
            tabs.reset()
            pagerState.scrollToPage(PAGE_SCAN)
        }
    }

    // 栈里留着 START 但没有设备号（进程重建后设备号不落盘）→ 自动退回扫码页
    LaunchedEffect(stack, state.deviceId, state.loggedIn) {
        if (state.loggedIn &&
            stack.lastOrNull() == Route.START.name &&
            state.deviceId.isBlank()
        ) {
            AppLog.i("Nav", "启动页缺少设备号，自动出栈")
            stack = stack.dropLast(1)
        }
    }

    // 启动成功 → 原地把启动页换成用水页（不进栈，返回不会退回一个已经没用的启动页）。
    // 必须比对设备号：出水期间又扫了另一台设备时，不能把那一页也换成旧会话的用水页。
    LaunchedEffect(state.session, state.deviceId, stack) {
        val active = state.session
        if (active != null &&
            active.deviceId == state.deviceId &&
            stack.lastOrNull() == Route.START.name
        ) {
            AppLog.i("Nav", "启动成功，启动页 → 用水页")
            navForward = true
            stack = stack.dropLast(1) + Route.USING.name
        }
    }

    // 添加账号成功 → 自动回到设置页。
    // 本工程的导航就是一个 List<String>，直接出栈即可；不能用返回登录页那条逻辑，
    // 否则会把下面的 tab 栈一起冲掉。
    LaunchedEffect(stack.lastOrNull(), state.accounts) {
        if (stack.lastOrNull() == Route.ADD_ACCOUNT.name &&
            state.account(state.loginTarget).isActive
        ) {
            AppLog.i("Nav", "添加账号成功，自动返回设置页")
            navForward = false
            stack = stack.dropLast(1)
        }
    }

    // 冷启动对账成功（服务端确认还在出水）→ 直接回到用水页。
    // 胖乖用水启动成功 → 原地把启动页换成用水页（不进栈，返回不会退回旧启动页）
    LaunchedEffect(waterState.phase, stack) {        if (waterState.phase == PgWaterPhase.RUNNING &&
            stack.lastOrNull() == Route.PANGGUAI_WATER_START.name
        ) {
            AppLog.i("Nav", "胖乖用水启动成功，启动页 → 用水页")
            navForward = true
            stack = stack.dropLast(1) + Route.PANGGUAI_WATER_USING.name
        }
    }

    // 洗衣机启动成功 → 原地把「洗衣启动页」换成状态页。
    // 不留在启动页：那里的按钮全部变灰，只能干看着，用户要的是「还剩多久」。
    // 替换而不是叠加，返回键直接回扫码页。
    LaunchedEffect(state.washerLaunchTick) {
        if (state.washerLaunchTick <= 0) return@LaunchedEffect
        if (stack.lastOrNull() == Route.PANGGUAI_WASHING.name) return@LaunchedEffect
        AppLog.i("Nav", "洗衣启动成功，启动页 → 洗衣状态页")
        navForward = true
        stack = if (stack.lastOrNull() == Route.PANGGUAI_START.name) {
            stack.dropLast(1) + Route.PANGGUAI_WASHING.name
        } else {
            stack + Route.PANGGUAI_WASHING.name
        }
    }

    // 用 sessionRestoreTick 而不是 session 本身当键：这是**一次性**信号，
    // 用户自己从用水页返回后不会被立刻拽回去。
    LaunchedEffect(state.sessionRestoreTick) {
        if (state.sessionRestoreTick > 0 && state.loggedIn) {
            AppLog.i("Nav", "认领到未结算会话，进入用水页")
            navForward = true
            stack = listOf(Route.USING.name)
        }
    }

    // 用水页没有会话、也不是「刚关闭」→ 自动出栈，避免停在一个空页面
    LaunchedEffect(stack, state.session, state.closed) {
        if (stack.lastOrNull() == Route.USING.name &&
            state.session == null &&
            !state.closed
        ) {
            AppLog.i("Nav", "用水页缺少会话，自动出栈")
            stack = stack.dropLast(1)
        }
    }

    fun push(route: Route) {
        if (stack.lastOrNull() == route.name) {
            AppLog.i("Nav", "忽略重复入栈 ${route.name}")
            return
        }
        if (stack.size >= MAX_STACK_DEPTH) {
            AppLog.w("Nav", "栈深已达上限，忽略 ${route.name}")
            return
        }
        AppLog.i("Nav", "push ${route.name}")
        navForward = true
        stack = stack + route.name
    }

    /** 出栈；返回 true 表示这次返回键已被消费。 */
    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        val top = stack.last()
        AppLog.i("Nav", "pop $top")
        navForward = false
        stack = stack.dropLast(1)
        // 离开启动页即作废设备编号，必须重新扫码
        if (top == Route.START.name) vm.clearDevice()
        // 胖乖启动页同理：返回后不留上一台设备的信息
        if (top == Route.PANGGUAI_START.name) vm.clearPangguaiWasher()
        // 离开洗衣状态页只关页面，运行态会话留给轮询继续核对
        if (top == Route.PANGGUAI_WASHING.name) vm.closeWashing()
        // 离开胖乖用水启动页：清掉预检，但不影响已启动的运行态会话
        if (top == Route.PANGGUAI_WATER_START.name) waterVm.dismiss()
        return true
    }

    /** 返回按钮与系统返回键走同一条路：直接出栈。 */
    fun requestBack() {
        val now = System.currentTimeMillis()
        if (now - lastNavAt < 220L) {
            AppLog.i("Nav", "返回过快，忽略")
            return
        }
        lastNavAt = now
        AppLog.i("Nav", "back stack=$stack page=${tabs.selectedPage}")
        pop()
    }
    // 全局唯一的返回入口
    BackHandler {
        val inMain = state.ready && state.loggedIn
        when {
            // 登录页 / 加载页是 App 入口，按返回就是想退出，不该弹"再按一次"
            !inMain -> (context as? Activity)?.finish()

            stack.isNotEmpty() -> requestBack()

            // selectedPage 是 0 但 Pager 停在别页（上次动画被手势打断）也要回去
            tabs.selectedPage != PAGE_SCAN || pagerState.currentPage != PAGE_SCAN ->
                goTab(PAGE_SCAN)

            else -> {
                // 扫码页：先把相机停掉再提示，否则用户以为返回没反应，
                // 而且这 2 秒里扫到码会直接跳走。
                // 直接 release，不走 tick 中转 —— 少一层状态就少一处不同步
                CameraController.release("按返回键")
                val now = System.currentTimeMillis()
                if (now - lastBackAt < 2000L) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackAt = now
                    Toast.makeText(context, "再按一次退出", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // OverlayDialog 必须在 Scaffold 的 content 内部：LocalPopupStates 由 Scaffold
    // 提供且只包住 content lambda，放在外面读不到，popup 会被直接丢弃。
    Scaffold(
        containerColor = MiuixTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { _ ->
        BarBlurHost(bottomBarBlurEnabled = true) {
            MainScaffold(
                state = state,
                vm = vm,
                selected = tabs.selectedPage,
                onSelected = { goTab(it) },
                pagerState = pagerState,
                stack = stack,
                onPush = ::push,
                onBack = { requestBack() },
                navForward = navForward,
                themeMode = themeMode,
                accentMode = accentMode,
                bottomBarStyle = bottomBarStyle,
                onThemeMode = onThemeMode,
                onAccentMode = onAccentMode,
                onBottomBarStyle = onBottomBarStyle
            )
        }

    }
}

@Composable
private fun MainScaffold(
    state: UiState,
    vm: AppViewModel,
    selected: Int,
    onSelected: (Int) -> Unit,
    pagerState: PagerState,
    stack: List<String>,
    onPush: (Route) -> Unit,
    onBack: () -> Unit,
    navForward: Boolean,
    themeMode: Int,
    accentMode: Int,
    bottomBarStyle: Int,
    onThemeMode: (Int) -> Unit,
    onAccentMode: (Int) -> Unit,
    onBottomBarStyle: (Int) -> Unit
) {
    val current = stack.lastOrNull()
    // 底栏只在「已登录 + 停在 TABS 根」时出现；登录页、加载页、二级页都不该有
    val isTabs = current == null && state.ready && state.loggedIn

    Scaffold(
        containerColor = MiuixTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = isTabs,
                enter = slideInVertically(tween(260)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(140))
            ) {
                BottomBar(
                    selected = selected,
                    onSelected = onSelected,
                    style = bottomBarStyle
                )
            }
        }
    ) { padding ->
        // 胶囊底栏自带 26dp 悬浮空隙，列表底部留白要扣掉，
        // 否则最后一项会离胶囊很远
        val rawBottom = padding.calculateBottomPadding()
        val bottomInset = if (bottomBarStyle == UiPrefs.BOTTOM_BAR_PILL) {
            (rawBottom - 26.dp).coerceAtLeast(0.dp)
        } else {
            rawBottom
        }

        // 内容层标记为「会被底栏采样」——滚动时内容在栏下虚化
        BarBackdropContent(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = when {
                    !state.ready -> Phase.LOADING
                    !state.loggedIn -> Phase.LOGIN
                    else -> Phase.MAIN
                },
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 28 }) togetherWith
                        fadeOut(tween(180))
                },
                label = "phase"
            ) { phase ->
                when (phase) {
                    Phase.LOADING -> Loading()
                    Phase.LOGIN -> LoginScreen(
                        state = state,
                        platform = state.loginTarget,
                        mode = LoginMode.FIRST,
                        onSelectPlatform = vm::selectLoginPlatform,
                        onRefreshCaptcha = vm::refreshCaptcha,
                        onSendSms = vm::sendSms,
                        onLogin = vm::login,
                        onFormChange = vm::updateLoginForm,
                    )
                    Phase.MAIN -> MainContent(
                        state = state,
                        vm = vm,
                        pagerState = pagerState,
                        current = current,
                        bottomInset = bottomInset,
                        onPush = onPush,
                        onBack = onBack,
                        navForward = navForward,
                        themeMode = themeMode,
                        accentMode = accentMode,
                        bottomBarStyle = bottomBarStyle,
                        onThemeMode = onThemeMode,
                        onAccentMode = onAccentMode,
                        onBottomBarStyle = onBottomBarStyle
                    )
                }
            }
        }
    }
}

/**
 * 底栏。两种形态共用同一套毛玻璃采样：
 * - 胶囊：`FloatingNavigationBar`，宽度 wrap content + 居中，圆角取 `FloatingToolbarDefaults.CornerRadius`
 * - 长条：`NavigationBar`，全宽 + 顶部细线
 *
 * 关键：`FloatingNavigationBar` 的 modifier 最终作用在内部 Row 上（不是外层 Column），
 * 所以模糊层的 shape 必须是圆角矩形，否则会把胶囊盖成方的。
 *
 * 高亮由 `MainTabsPagerState.selectedPage` 提供：点击瞬间置位（不用等 Pager 滚过半页），
 * 手指滑动时由 `syncPage()` 跟随，点击动画期间不会被途经的中间页改写。
 */
@Composable
private fun BottomBar(
    selected: Int,
    onSelected: (Int) -> Unit,
    style: Int
) {
    if (style == UiPrefs.BOTTOM_BAR_PILL) {
        // 液态玻璃底栏（照搬 SonyPods）：采样 BarBlurHost 提供的 backdrop，
        // backdrop 为 null 时组件内部自动退化成普通胶囊
        IosLiquidGlassNavigationBar(
            items = listOf(
                NavigationItem("扫描", MiuixIcons.Scan),
                NavigationItem("用量", MiuixIcons.Months),
                NavigationItem("设置", MiuixIcons.Settings),
            ),
            selectedIndex = selected,
            onItemClick = onSelected,
            backdrop = LocalBarBlurBackdrop.current,
            modifier = Modifier.zIndex(2f)
        )
    } else {
        NavigationBar(
            modifier = Modifier.barBlurBackground(RectangleShape),
            color = Color.Transparent,
            showDivider = true
        ) {
            NavigationBarItem(
                selected = selected == 0,
                onClick = { onSelected(0) },
                icon = MiuixIcons.Scan,
                label = "扫描"
            )
            NavigationBarItem(
                selected = selected == 1,
                onClick = { onSelected(1) },
                icon = MiuixIcons.Months,
                label = "用量"
            )
            NavigationBarItem(
                selected = selected == 2,
                onClick = { onSelected(2) },
                icon = MiuixIcons.Settings,
                label = "设置"
            )
        }
    }
}

@Composable
private fun MainContent(
    state: UiState,
    vm: AppViewModel,
    pagerState: PagerState,
    current: String?,
    bottomInset: Dp,
    onPush: (Route) -> Unit,
    onBack: () -> Unit,
    navForward: Boolean,
    themeMode: Int,
    accentMode: Int,
    bottomBarStyle: Int,
    onThemeMode: (Int) -> Unit,
    onAccentMode: (Int) -> Unit,
    onBottomBarStyle: (Int) -> Unit
) {
    // 与 MiniApp 共享同一个 Activity 级 ViewModel 实例
    val waterVm: PangguaiWaterViewModel = viewModel()
    val waterState by waterVm.state.collectAsState()
    AnimatedContent(
        targetState = current ?: Route.TABS.name,
        transitionSpec = {
            // 方向由 push/pop 决定，不再靠"目标是不是 TABS"猜 ——
            // 否则二级页之间返回也会被当成"进入"，动画方向是反的
            if (navForward) {
                (slideInHorizontally(tween(280)) { it } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(280)) { -it / 5 } + fadeOut(tween(180)))
            } else {
                (slideInHorizontally(tween(280)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(280)) { it } + fadeOut(tween(180)))
            }
        },
        label = "layer"
    ) { route ->
        when (route) {
            Route.START.name -> StartScreen(
                view = state.toWaterUi(),
                onBack = onBack,
                onStart = vm::startDevice
            )

            Route.PANGGUAI_START.name -> PangguaiStartScreen(
                state = state,
                onBack = onBack,
                onStart = vm::startPangguaiSelfClean,
                onSelectSku = vm::selectPangguaiSku,
                onAlipayResult = vm::onAlipayReturned
            )

            // 洗衣运行态：只读本地会话 + 手动刷新，不做下单入口
            Route.PANGGUAI_WASHING.name -> PangguaiWashingScreen(
                session = state.laundrySessions.firstOrNull {
                    it.sessionId == state.washingSessionId
                },
                refreshing = state.washingRefreshing,
                onBack = onBack,
                onRefresh = vm::refreshWashing,
                // 清完这条会话，首页那张「洗衣已完成，请取衣」卡就不会再出现
                onDismiss = {
                    state.washingSessionId?.let(vm::dismissLaundry)
                }
            )

            Route.USING.name -> UsingScreen(
                view = state.toWaterUi(),
                onBack = onBack,
                onStop = vm::stopDevice
            )

            // 胖乖用水：与 798 共用同一份 StartScreen / UsingScreen 版式，只换数据
            Route.PANGGUAI_WATER_START.name -> StartScreen(
                view = waterState.toWaterUi(),
                onBack = onBack,
                onStart = waterVm::start
            )

            Route.PANGGUAI_WATER_USING.name -> UsingScreen(
                view = waterState.toWaterUi(),
                onBack = onBack,
                onStop = waterVm::stop
            )

            Route.ABOUT.name -> AboutPage(
                padding = PaddingValues(0.dp),
                isActive = true,
                state = state,
                onCheckUpdate = { vm.checkUpdate(silent = false) },
                onOpenReferences = { onPush(Route.REFERENCES) },
                onBack = onBack,
            )

            Route.REFERENCES.name -> ReferencesScreen(onBack = onBack)

            // 添加账号：登录页以二级页形式进入，平台已锁定，登录成功只回设置页，
            // 不会把用户拽回首次登录页，也不会冲掉下面的 tab 栈。
            Route.ADD_ACCOUNT.name -> LoginScreen(
                state = state,
                platform = state.loginTarget,
                mode = LoginMode.ADD,
                onBack = onBack,
                onRefreshCaptcha = vm::refreshCaptcha,
                onSendSms = vm::sendSms,
                onLogin = vm::login,
                onFormChange = vm::updateLoginForm,
            )

            Route.THEME.name -> AppearanceScreen(
                themeMode = themeMode,
                accentMode = accentMode,
                bottomBarStyle = bottomBarStyle,
                onThemeMode = onThemeMode,
                onAccentMode = onAccentMode,
                onBottomBarStyle = onBottomBarStyle,
                onBack = onBack
            )

            // 账单导出 / 导入。手机号校验在 BillTransfer 里做，这里只负责接线：
            // 读快照、写快照都走 ViewModel，页面本身不碰存储。
            Route.BILL_DATA.name -> BillTransferScreen(
                hui798Phone = state.phone,
                pangguaiPhone = state.account(Platform.PANGGUAI).phone,
                onLoadBooks = vm::currentBillBooks,
                onImportBooks = vm::importBillBooks,
                onBack = onBack
            )

            else -> {
                HorizontalPager(
                    state = pagerState,
                    // 相邻页提前组合：手指刚拖动时对面那页已经有内容，
                    // 不会出现「滑过去先白一下」——这也是跟手感的一部分
                    beyondViewportPageCount = 1,
                    key = { it },
                    // AndroidView 默认不裁剪，相机会溢出到相邻页上，看起来像两页重叠
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) { page ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                    ) {
                        when (page) {
                            0 -> ScanScreen(
                                state = state,
                                onEnter = vm::clearMessage,
                                onDecoded = { raw ->
                                    when (val r = QrParser.parse(raw)) {
                                        is QrResult.PangguaiWater -> {
                                            // 用水设备码直接交给独立 ViewModel，不经过 AppViewModel
                                            waterVm.onScan(r.sn)
                                            true
                                        }
                                        else -> vm.onQrDecoded(raw)
                                    }
                                },
                                bottomInset = bottomInset,
                                // 提示条上的「去登录」：和设置页走同一条路 ——
                                // 先锁平台再进添加账号页，登录成功自动退回，不会把 tab 栈冲掉
                                onFixAccount = { platform ->
                                    vm.beginAddAccount(platform)
                                    onPush(Route.ADD_ACCOUNT)
                                },
                                // 扫的还是正在出水的那台设备 → 直接回用水页，
                                // 别让用户对着一个「启动」按钮再点一次
                                onScanned = {
                                    // 扫到胖乖码时 ViewModel 已经落下 pangguaiWasher 卡片，
                                    // 留在扫码页点「启动桶自洁」，绝不进 798 的启动页。
                                    // 这里读 StateFlow 的实时值而不是 compose 的 state 快照，
                                    // 避免重组还没发生就误判成 798。
                                    if (waterVm.state.value.pending) {
                                        onPush(Route.PANGGUAI_WATER_START)
                                    } else if (vm.ui.value.pangguaiWasher != null) {
                                        // 胖乖洗衣机仍是原来那套程序选择页
                                        onPush(Route.PANGGUAI_START)
                                    } else {
                                        val active = state.session
                                        onPush(
                                            if (active != null && active.deviceId == state.deviceId) {
                                                Route.USING
                                            } else {
                                                Route.START
                                            }
                                        )
                                    }
                                },
                                // 胖乖的运行态：三处卡片要和 798 一视同仁，必须喂进来
                                pgWater = waterState,
                                pgLaundry = state.laundrySessions,
                                // 待取件横幅：点整条进状态页（多台时是最新完成的那台），
                                // 点「已取衣」一次性清掉本地完成记录
                                onOpenPickup = { session ->
                                    vm.openWashing(session.sessionId)
                                    onPush(Route.PANGGUAI_WASHING)
                                },
                                onDismissPickup = vm::dismissAllLaundryPickup,
                                // 点任意一张设备卡：卡片只回传「是谁」，去哪一页在这里分流。
                                // 三条链路各走各的，卡片本身不知道洗衣和淋浴有什么区别。
                                onOpenDevice = { item ->
                                    when {
                                        // 胖乖洗衣：本地挂着这台设备的会话就直接进状态页，
                                        // 一个请求都不发。**两种状态都算** —— 还在洗（WASHER）
                                        // 和洗完等取衣（WASHER_DONE）进的是同一页，只是页面里
                                        // 有没有「清除记录」按钮不同。找不到会话才重放扫码去启动。
                                        item.platform == Platform.PANGGUAI &&
                                            (item.kind == DeviceKind.WASHER ||
                                                item.kind == DeviceKind.WASHER_DONE) -> {
                                            val live = state.laundrySessions.firstOrNull {
                                                (it.running || it.phase == LaundryPhase.Ended) &&
                                                    (it.nqt == item.deviceId ||
                                                        it.deviceId == item.deviceId)
                                            }
                                            if (live != null) {
                                                vm.openWashing(live.sessionId)
                                                onPush(Route.PANGGUAI_WASHING)
                                            } else {
                                                vm.onQrDecoded(item.deviceId, record = false)
                                                onPush(Route.PANGGUAI_START)
                                            }
                                        }
                                        // 胖乖饮水 / 淋浴：交给独立的用水 ViewModel
                                        item.platform == Platform.PANGGUAI -> {
                                            waterVm.onScan(item.deviceId)
                                            onPush(Route.PANGGUAI_WATER_START)
                                        }
                                        // 798：编号当二维码原文喂回去，复用整套解析
                                        else -> {
                                            vm.onQrDecoded(item.deviceId, record = false)
                                            val active = state.session
                                            onPush(
                                                if (active != null && active.deviceId == item.deviceId) {
                                                    Route.USING
                                                } else {
                                                    Route.START
                                                }
                                            )
                                        }
                                    }
                                },
                            )

                            1 -> UsageScreen(
                                state = state,
                                bottomInset = bottomInset,
                                onSyncHui798 = { silent -> vm.syncBills(silent) },
                                onSyncPangguai = { silent -> vm.syncPangguaiBills(silent) }
                            )

                            else -> SettingsScreen(
                                state = state,
                                bottomInset = bottomInset,
                                onOpenAppearance = { onPush(Route.THEME) },
                                onOpenAbout = { onPush(Route.ABOUT) },
                                onOpenBillData = { onPush(Route.BILL_DATA) },
                                onAddAccount = { platform ->
                                    vm.beginAddAccount(platform)
                                    onPush(Route.ADD_ACCOUNT)
                                },
                                onLogout = { platform -> vm.logout(platform) },
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------- 检查更新 ----------
    // 挂在 AnimatedContent 之后（同级、后画 = 在上层），不要放进 Pager 里，
    // 否则切页时弹窗会跟着那一页一起滑走。
    val context = LocalContext.current
    val updateTarget = state.updateInfo?.takeIf { !state.updateDismissed }

    UpdateDialog(
        info = updateTarget,
        preparing = state.updatePreparing,
        onDownload = vm::downloadUpdate,
        onLater = vm::dismissUpdate,
    )

    // 探测到可用地址后打开浏览器。地址是一次性信号，用完立刻清掉，
    // 否则重组（比如旋转屏幕）会再打开一次。
    LaunchedEffect(state.updateDownloadUrl) {
        val url = state.updateDownloadUrl ?: return@LaunchedEffect
        context.openLink(url)
        vm.consumeDownloadUrl()
        vm.dismissUpdate()
    }
}

@Composable
private fun Loading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}
