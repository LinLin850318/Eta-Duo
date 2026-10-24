package com.spark.noticeflow.sdk.adaptive

/**
 * 候选应用发现器：从「已安装应用」中发现值得关注的候选来源
 * （安装清单由宿主注入），并排除系统应用与明显不适用的分类。
 */
class SdkCandidateDiscovery {

    /** 候选发现结果。 */
    data class Candidate(
        val packageName: String,
        val label: String?,
        val category: SdkAppClassifier.Category,
        val priority: Int,
    )

    private val classifier = SdkAppClassifier()

    /** 排除的系统/预装包名前缀。 */
    private val excludedPrefixes = listOf(
        "com.android.", "android.", "com.google.android.", "com.sec.android.",
        "com.miui.", "com.huawei.android", "com.oppo.", "com.vivo.", "com.xiaomi.",
    )

    /**
     * 从安装清单中发现候选。
     *
     * @param installedPackages 已安装应用清单（包名 → 标签）。
     * @param maxCandidates 最多返回数量。
     */
    fun discover(
        installedPackages: Map<String, String?>,
        maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
    ): List<Candidate> {
        return installedPackages
            .filter { (pkg, _) -> !isExcluded(pkg) }
            .map { (pkg, label) ->
                val category = classifier.classify(pkg)
                Candidate(
                    packageName = pkg,
                    label = label,
                    category = category,
                    priority = priorityOf(category),
                )
            }
            .filter { it.category != SdkAppClassifier.Category.OTHER }
            .sortedByDescending { it.priority }
            .take(maxCandidates)
    }

    private fun isExcluded(packageName: String): Boolean =
        excludedPrefixes.any { packageName.startsWith(it) }

    private fun priorityOf(category: SdkAppClassifier.Category): Int = when (category) {
        SdkAppClassifier.Category.MEDIA -> 100
        SdkAppClassifier.Category.TIMER -> 90
        SdkAppClassifier.Category.UTILITY -> 70
        SdkAppClassifier.Category.GAME -> 50
        SdkAppClassifier.Category.SOCIAL -> 20
        SdkAppClassifier.Category.OTHER -> 0
    }

    companion object {
        private const val DEFAULT_MAX_CANDIDATES = 20
    }
}
