package com.dlam.work.core

/** 通用操作结果（权限桥类操作统一返回形态）。 */
data class OpResult(val ok: Boolean, val message: String, val detail: String = "")
