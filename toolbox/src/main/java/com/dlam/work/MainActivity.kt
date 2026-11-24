package com.dlam.work

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.dlam.work.core.SignatureVerifier
import com.dlam.work.core.ThemeState
import com.dlam.work.ui.WorkboxRoot
import com.moyun.ui.theme.MoyunTheme

/**
 * 墨云工具箱入口。
 *
 * 重写要点：UI 全量迁移到 `com.moyun.ui`（ColorOS 17 令牌 + MoYun-Log 液态玻璃胶囊底栏），
 * 业务层只保留权限桥、冻结、诊断、浮窗等核心能力。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 证书绑定校检：非官方 MOYUN 证书签名的安装包（二次打包/篡改）拒绝运行
        val signatureOk = SignatureVerifier.verifySelf(this)

        setContent {
            val systemDark = isSystemInDarkTheme()
            // 读取可观察的全局主题状态：设置页切换后立即重组生效
            val dark = ThemeState.isDark(systemDark)
            MoyunTheme(darkTheme = dark) {
                var blocked by remember { mutableStateOf(!signatureOk) }
                if (blocked) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("签名校验失败") },
                        text = {
                            Text(
                                "当前安装包并非由官方 MOYUN 证书签名，可能已被篡改或二次打包。" +
                                    "为保障安全，应用已停止运行，请从官方渠道重新下载安装。"
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { finish() }) { Text("退出") }
                        }
                    )
                } else {
                    WorkboxRoot()
                }
            }
        }
    }
}
