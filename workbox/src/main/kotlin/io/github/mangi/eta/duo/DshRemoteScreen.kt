package io.github.mangi.eta.duo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.components.EtaCard
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Eta Duo · 远程主机（SSH）页 —— dsh-Go「远程连接」能力移植入口。
 *
 * 支持连接电脑/服务器上的 DSH（DeepSeek Harness）环境：
 *  - SSH 密码/私钥认证，主机档案本地加密存储于应用私有目录；
 *  - 连接后自动把远程 DSH Web 端口转发到本机 127.0.0.1:3080，
 *    网页直聊/引擎客户端可用同一地址直连远程引擎；
 *  - 内置远程体检命令（uname / 端口探测）验证环境可用。
 */
@Composable
fun DshRemoteScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hosts by remember { mutableStateOf(DshRemoteHostManager.listHosts(context)) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var username by remember { mutableStateOf("root") }
    var password by remember { mutableStateOf("") }
    var remotePort by remember { mutableStateOf("3080") }

    var status by remember { mutableStateOf("未连接") }
    var busy by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(refreshTick) {
        hosts = DshRemoteHostManager.listHosts(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        DuoPageHeader(title = "远程主机", modifier = Modifier.padding(horizontal = 0.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp),
        ) {
            item {
                EtaCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "连接电脑 / 服务器上的 DSH 引擎（SSH）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "连接成功后自动把远程 DSH Web 端口转发到本机 127.0.0.1:3080，" +
                                "网页直聊与引擎客户端即可直连远程主机上的 DSH。凭据仅保存在本机私有目录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (DshRemoteHostManager.isConnected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (DshRemoteHostManager.isConnected) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    busy = true
                                    scope.launch {
                                        val probe = DshRemoteHostManager.execRemote("uname -a && echo OK")
                                        status = if (probe?.contains("OK") == true) {
                                            "远程体检通过：${probe.take(120)}"
                                        } else {
                                            "远程命令未返回预期结果（主机可达但命令执行异常）"
                                        }
                                        busy = false
                                    }
                                }, enabled = !busy) { Text("远程体检") }
                                OutlinedButton(onClick = {
                                    DshRemoteHostManager.disconnect()
                                    status = "已断开"
                                }) { Text("断开") }
                            }
                        }
                    }
                }
            }

            item {
                EtaCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("新增主机", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            label = { Text("名称（如：我的电脑）") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = host, onValueChange = { host = it },
                                label = { Text("主机 / IP") },
                                modifier = Modifier.weight(2f), singleLine = true,
                            )
                            OutlinedTextField(
                                value = port, onValueChange = { port = it.filter { c -> c.isDigit() } },
                                label = { Text("端口") },
                                modifier = Modifier.weight(1f), singleLine = true,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = username, onValueChange = { username = it },
                                label = { Text("用户名") },
                                modifier = Modifier.weight(1f), singleLine = true,
                            )
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                label = { Text("密码 / 密钥口令") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f), singleLine = true,
                            )
                        }
                        OutlinedTextField(
                            value = remotePort, onValueChange = { remotePort = it.filter { c -> c.isDigit() } },
                            label = { Text("远程 DSH Web 端口（0 = 不转发）") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                        )
                        Button(
                            onClick = {
                                val hostVal = host.trim()
                                if (hostVal.isBlank() || name.isBlank()) return@Button
                                val cfg = DshRemoteHostManager.HostConfig(
                                    id = UUID.randomUUID().toString(),
                                    name = name.trim(),
                                    host = hostVal,
                                    port = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 22,
                                    username = username.trim().ifBlank { "root" },
                                    password = password,
                                    remoteWebPort = remotePort.toIntOrNull() ?: 3080,
                                    localWebPort = 3080,
                                )
                                DshRemoteHostManager.saveHost(context, cfg)
                                name = ""; host = ""; password = ""
                                refreshTick++
                            },
                        ) { Text("保存主机") }
                    }
                }
            }

            items(hosts, key = { it.id }) { h ->
                EtaCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    h.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "${h.endpoint} · 远程端口 ${h.remoteWebPort}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (DshRemoteHostManager.connectedHostId == h.id) {
                                Text("已连接", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            TextButton(onClick = {
                                busy = true
                                scope.launch {
                                    status = when (val r = DshRemoteHostManager.connect(context, h)) {
                                        is DshRemoteHostManager.ConnectResult.Success -> r.message
                                        is DshRemoteHostManager.ConnectResult.Failure -> "连接失败：${r.message}"
                                    }
                                    busy = false
                                }
                            }, enabled = !busy) { Text("连接") }
                            TextButton(onClick = {
                                DshRemoteHostManager.removeHost(context, h.id)
                                refreshTick++
                            }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
}
