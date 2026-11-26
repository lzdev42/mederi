package xyz.mederi.http

import kotlin.time.Duration.Companion.minutes

internal val SSE_IDLE_TIMEOUT = 5.minutes

/**
 * 等待首个或下一个 SSE 活动超过空闲阈值，客户端主动结束当前请求。
 */
class SseIdleTimeoutException(message: String) : Exception(message)
