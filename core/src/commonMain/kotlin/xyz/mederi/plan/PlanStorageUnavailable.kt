package xyz.mederi.plan

/**
 * 无项目数据根（纯内存模式）时所有计划能力共用的诚实错误文案。
 *
 * 内存模式仍支持对话与子代理，但计划不可落盘；消费点一律显式报此错或跳过，绝不静默假成功。
 */
const val PLAN_STORAGE_UNAVAILABLE_MESSAGE: String = "当前运行模式未启用计划持久化（无项目数据根）"
