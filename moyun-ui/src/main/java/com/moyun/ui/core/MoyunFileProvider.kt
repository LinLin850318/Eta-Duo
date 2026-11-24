package com.moyun.ui.core

import androidx.core.content.FileProvider

/**
 * 墨云专用 FileProvider。
 *
 * 用独立子类而不是直接复用 `androidx.core.content.FileProvider`：
 * 宿主 App 往往已经声明了自己的 FileProvider（同一类名），
 * Manifest 合并时同名的 <provider> 会被合并并因 authorities 不同而冲突。
 */
class MoyunFileProvider : FileProvider()
