package com.dlam.work.core

import android.accounts.AccountManager
import android.content.Context

/**
 * 账户查看：本地读取系统账户清单（只读，不涉及任何写入或上传）。
 * 仅列出账户名与类型，用于「账户查看器」工具，帮助用户了解设备上已登录的账户分布。
 */
object AccountsHelper {

    data class AccountEntry(val name: String, val type: String)

    /** 列出全部系统账户（按类型分组）。 */
    fun list(context: Context): List<AccountEntry> = runCatching {
        val am = context.getSystemService(AccountManager::class.java)
        am.getAccounts().map { AccountEntry(it.name ?: "", it.type ?: "") }
    }.getOrDefault(emptyList())

    /** 按账户类型聚合数量，按类型名排序。 */
    fun summary(context: Context): Map<String, Int> =
        list(context).groupBy { it.type }.mapValues { it.value.size }.toSortedMap()
}
