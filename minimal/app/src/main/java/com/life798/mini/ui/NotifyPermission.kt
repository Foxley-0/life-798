package com.life798.mini.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.life798.mini.core.AppLog
import com.life798.mini.core.Platform
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Contacts
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 通知是否可用，回到前台时重新查询。
 *
 * 用户从系统设置里打开通知后返回，页面不会重建，必须在 ON_RESUME 主动刷新一次，
 * 否则黄色条幅和设置页的状态会一直停在旧值。
 */
@Composable
fun rememberNotificationsEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var enabled by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return enabled
}

/**
 * 打开系统里本应用的通知设置页。
 *
 * 走 ACTION_APP_NOTIFICATION_SETTINGS 而不是运行时授权弹窗：MIUI 上直接落到通知管理页，
 * 用户被拒过也能在这里重新打开。个别 ROM 不支持时退回应用详情页。
 */
fun openNotificationSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }.onFailure {
        AppLog.w("Notify", "无法打开通知设置: ${it.message}")
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { e ->
            AppLog.w("Notify", "无法打开应用设置: ${e.message}")
        }
    }
}

/**
 * 通知权限说明卡片。
 *
 * 扫描页黄色条幅和设置页「通知权限」共用同一张卡片主体和文案，
 * 仅左侧次要按钮不同：条幅是「永不提醒」，设置页是「下次再说」。
 */
@Composable
fun NotifyPermissionDialog(
    secondaryLabel: String,
    onSecondary: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    InfoCardDialog(
        icon = MiuixIcons.Alarm,
        title = "开启通知权限",
        subtitle = "用于设备状态与费用信息通知",
        items = listOf(
            InfoItem("运行结束通知", "设备停止运行时发送系统通知"),
            InfoItem("费用信息展示", "在通知栏与实时通知中显示费用"),
            InfoItem("后台状态更新", "应用退至后台后仍可接收更新"),
        ),
        footnote = "权限仅用于设备状态与费用通知，不影响其他功能",
        secondaryLabel = secondaryLabel,
        primaryLabel = "去开启",
        onSecondary = onSecondary,
        onPrimary = onOpenSettings,
        onDismissRequest = onDismissRequest,
    )
}

/**
 * 未登录提示卡片：点击扫描页未登录红色提示条后弹出。
 *
 * 两个平台互相独立，选「永不提醒」只隐藏当前平台的未登录提示。
 */
@Composable
fun LoginRequiredDialog(
    platform: Platform,
    onLogin: () -> Unit,
    onNeverRemind: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val isPangguai = platform == Platform.PANGGUAI
    InfoCardDialog(
        icon = MiuixIcons.Contacts,
        title = if (isPangguai) "登录胖乖生活" else "登录惠生活798",
        subtitle = if (isPangguai) "用于胖乖设备启动与状态查询" else "用于 798 设备启动与账单同步",
        items = if (isPangguai) {
            listOf(
                InfoItem("启动设备", "扫码后启动洗衣、饮水与淋浴设备"),
                InfoItem("查询状态", "获取设备运行进度与剩余时间"),
                InfoItem("同步记录", "洗衣与用水记录同步到本机"),
            )
        } else {
            listOf(
                InfoItem("启动设备", "扫码后启动淋浴与饮水设备"),
                InfoItem("查询状态", "获取正在使用设备的运行状态"),
                InfoItem("同步账单", "拉取用水账单与用量统计"),
            )
        },
        footnote = if (isPangguai) {
            "登录仅用于访问胖乖生活账号，不影响 798 账号"
        } else {
            "登录仅用于访问惠生活798账号，不影响胖乖账号"
        },
        secondaryLabel = "永不提醒",
        primaryLabel = "去登录",
        onSecondary = onNeverRemind,
        onPrimary = onLogin,
        onDismissRequest = onDismissRequest,
    )
}

private data class InfoItem(val title: String, val desc: String)

/**
 * 共用说明卡片：全部使用 miuix 原生组件与主题 token，不自绘图标/底色。
 * 版式：圆形图标 → 标题 → 主色副标题 → 三条说明卡片 → 两个原生 TextButton → 脚注。
 */
@Composable
private fun InfoCardDialog(
    icon: ImageVector,
    title: String,
    subtitle: String,
    items: List<InfoItem>,
    footnote: String,
    secondaryLabel: String,
    primaryLabel: String,
    onSecondary: () -> Unit,
    onPrimary: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme

    OverlayDialog(
        show = true,
        onDismissRequest = onDismissRequest,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.size(56.dp),
                shape = CircleShape,
                color = cs.tertiaryContainer,
                contentColor = cs.onTertiaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = cs.onTertiaryContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MiuixTheme.textStyles.subtitle,
                color = cs.primary,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items.forEach { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 14.dp,
                        colors = CardDefaults.defaultColors(color = cs.secondaryContainer),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                modifier = Modifier.size(28.dp),
                                shape = RoundedCornerShape(9.dp),
                                color = cs.tertiaryContainer,
                                contentColor = cs.onTertiaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MiuixIcons.Ok,
                                        contentDescription = null,
                                        tint = cs.onTertiaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MiuixTheme.textStyles.body2,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface,
                                )
                                Text(
                                    text = item.desc,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = cs.onSurfaceSecondary,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = secondaryLabel,
                    onClick = onSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = primaryLabel,
                    onClick = onPrimary,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = footnote,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
