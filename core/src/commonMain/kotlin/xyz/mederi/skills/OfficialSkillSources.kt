package xyz.mederi.skills

import xyz.mederi.config.MederiIdentity

/** 官方 skill 仓库来源：只描述仓库与分支，不写版本号/tag（版本由最新引用解析得到）。 */
data class OfficialSkillSource(
    val owner: String,
    val repo: String,
    val branch: String = "main",
) {
    val slug: String get() = "$owner/$repo"
}

/** 默认官方 skill 仓库清单。 */
object OfficialSkillSources {
    val DEFAULT = listOf(
        // 官方仓库名以产品名开头，按产品身份唯一真理源派生（改名时仓库同步改名）。
        OfficialSkillSource("lzdev42", "${MederiIdentity.PRODUCT_NAME}-compose-skill"),
        OfficialSkillSource("lzdev42", "${MederiIdentity.PRODUCT_NAME}-swiftui-skill"),
    )

    /**
     * CDN 逐文件路径专用的技能仓库（不进 [DEFAULT]，避免 archive 同步路径误扫它）。
     * 仓库名同样按产品身份唯一真理源派生。
     */
    val MEDERI_SKILLS = OfficialSkillSource(
        "lzdev42",
        "${MederiIdentity.PRODUCT_NAME}-skills",
        "main",
    )
}
