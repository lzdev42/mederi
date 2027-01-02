package xyz.mederi.skills

import xyz.mederi.config.MederiIdentity

/** 内置 skill 仓库来源：只描述仓库与分支；技能名单与版本由仓库 skills.json 声明。 */
data class OfficialSkillSource(
    val owner: String,
    val repo: String,
    val branch: String = "main",
) {
    val slug: String get() = "$owner/$repo"
}

/** 唯一内置技能仓库（仓库名按产品身份唯一真理源派生，改名时仓库同步改名）。 */
object OfficialSkillSources {
    val MEDERI_SKILLS = OfficialSkillSource(
        "lzdev42",
        "${MederiIdentity.PRODUCT_NAME}-skills",
        "main",
    )
}
