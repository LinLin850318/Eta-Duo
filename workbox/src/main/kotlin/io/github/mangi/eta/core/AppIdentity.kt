package io.github.mangi.eta.core

/**
 * 运行时应用标识。
 *
 * 核心能力以库形式被宿主应用（AI工具箱 :workbox）打包，applicationId 由宿主决定，
 * 库内 BuildConfig 不再携带 APPLICATION_ID。需要在库内拼装包名（显式 ComponentName、
 * provider authority、服务绑定）时统一读这里，由 [io.github.mangi.eta.EtaApp] 在进程启动时写入。
 */
object AppIdentity {
    @Volatile
    var packageName: String = ""
        private set

    fun install(packageName: String) {
        if (this.packageName.isEmpty()) this.packageName = packageName
    }
}
