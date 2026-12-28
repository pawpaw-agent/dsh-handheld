package com.dshhandheld.protocol

/**
 * 事件流重连退避状态机（纯 Kotlin，便于 JVM 单测）。
 *
 * 节奏与旧循环一致：第一次失败后等 [initialMs]（3s），之后每次失败翻倍，封顶 [maxMs]（60s）。
 * 收到 `ready` 帧必须调用 [onReady] 把档位归零，否则短暂连上再断开也会从长退避开始。
 */
class EventBackoff(
    private val initialMs: Long = DEFAULT_INITIAL_MS,
    private val maxMs: Long = DEFAULT_MAX_MS,
) {
    init {
        require(initialMs > 0L) { "initialMs must be > 0" }
        require(maxMs >= initialMs) { "maxMs must be >= initialMs" }
    }

    private var nextMs: Long = initialMs

    /** 下次失败将等待的时长（测试/日志观测用）。 */
    val nextDelayMs: Long get() = nextMs

    /** 本次尝试失败：返回本次应等待时长，并把下一档翻倍（封顶 [maxMs]）。 */
    fun nextFailureDelay(): Long {
        val delay = nextMs
        nextMs = if (nextMs > maxMs / 2L) maxMs else nextMs * 2L
        return delay
    }

    /** 事件流收到 `ready` 帧：退避归零，下次断线重新从 [initialMs] 开始。 */
    fun onReady() = reset()

    /** 手动重置档位（nudge 立即重试时调用）。 */
    fun reset() {
        nextMs = initialMs
    }

    companion object {
        const val DEFAULT_INITIAL_MS = 3_000L
        const val DEFAULT_MAX_MS = 60_000L
    }
}
