package com.dlam.work.ui.screen

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dlam.work.core.AppFreezer
import com.dlam.work.core.LiveActivityBridge
import com.moyun.ui.component.MoyunBadge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用冻结：停用（从启动器隐藏）/ 恢复 / 强制停止。
 * 所有指令走权限桥（Root 或 Shizuku），无权限时明确提示而不是静默失败。
 */
@Composable
fun AppsScreen(padding: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MoyunTheme.colors

    var apps by remember { mutableStateOf<List<AppFreezer.AppItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        loading = true
        apps = AppFreezer.listInstalled(ctx)
        loading = false
    }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    LaunchedEffect(Unit) { reload() }

    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, ignoreCase = true) || it.pkg.contains(query, ignoreCase = true)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding()
            )
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("搜索应用名或包名", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = colors.labelSecondary) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.divider,
                    focusedContainerColor = colors.card,
                    unfocusedContainerColor = colors.card
                )
            )
            SectionHeader(
                title = "已安装应用",
                subtitle = "共 ${apps.size} 个 · 冻结后从启动器隐藏，需相同通道解冻"
            )
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.accent)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = padding.calculateBottomPadding()
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.pkg }) { app ->
                    MoyunCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        MoyunListItem(
                            title = app.label,
                            subtitle = app.pkg + if (app.system) " · 系统应用" else "",
                            icon = Icons.Rounded.Android,
                            iconTint = if (app.enabled) colors.accent else colors.warning,
                            trailing = {
                                if (app.enabled) {
                                    MoyunBadge("运行中", color = colors.success)
                                } else {
                                    MoyunBadge("已冻结", color = colors.warning)
                                }
                                Spacer(Modifier.size(4.dp))
                                IconButton(
                                    enabled = busy == null,
                                    onClick = {
                                        scope.launch {
                                            busy = app.pkg
                                            val ok = withContext(Dispatchers.IO) {
                                                if (app.enabled) AppFreezer.disable(app.pkg)
                                                else AppFreezer.enable(app.pkg)
                                            }
                                            busy = null
                                            LiveActivityBridge.publish(
                                                "应用管理",
                                                "${if (ok) "已处理" else "操作失败"}：${app.label}",
                                                capsule = "MoYun"
                                            )
                                            toast(
                                                if (ok) (if (app.enabled) "已冻结 ${app.label}" else "已恢复 ${app.label}")
                                                else "操作失败：请确认已获得 Root / Shizuku 授权"
                                            )
                                            reload()
                                        }
                                    }
                                ) {
                                    Icon(
                                        if (app.enabled) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                        contentDescription = if (app.enabled) "冻结" else "解冻",
                                        tint = if (app.enabled) colors.labelSecondary else colors.accent
                                    )
                                }
                                IconButton(
                                    enabled = busy == null,
                                    onClick = {
                                        scope.launch {
                                            busy = app.pkg
                                            val ok = withContext(Dispatchers.IO) { AppFreezer.forceStop(app.pkg) }
                                            busy = null
                                            toast(if (ok) "已强制停止 ${app.label}" else "强制停止失败：无提权通道")
                                        }
                                    }
                                ) {
                                    Icon(
                                        Icons.Rounded.PowerSettingsNew,
                                        contentDescription = "强制停止",
                                        tint = colors.labelSecondary
                                    )
                                }
                            }
                        )
                    }
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "提示：停用系统关键应用可能导致设备异常，请谨慎操作。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.labelTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
    }
}
