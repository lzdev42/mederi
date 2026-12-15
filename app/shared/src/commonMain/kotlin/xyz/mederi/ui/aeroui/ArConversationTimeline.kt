package xyz.mederi.ui.aeroui

import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

sealed interface ArTimelineItem {
    val key: String

    data class Message(val message: ArMessageItem) : ArTimelineItem {
        override val key: String = "message:${message.id}"
    }

    data class Tools(val messages: List<ArMessageItem>) : ArTimelineItem {
        override val key: String = "tools:${messages.first().id}"
    }

    data class Process(val items: List<ArTimelineItem>) : ArTimelineItem {
        override val key: String = "process:${items.first().firstMessageId()}"
    }

    /** 一轮对话（一条用户消息 → 下一条用户消息之前）的生成物组；[turnKey] = 起始用户消息 id / [LEAD_TURN_KEY]。 */
    data class Artifacts(val turnKey: String, val artifacts: List<ArTurnArtifact>) : ArTimelineItem {
        override val key: String = "artifacts:$turnKey"
    }
}

/** Projects the snapshot in insertion order, folding completed work in place at each boundary. */
internal fun projectArConversationTimeline(rawMessages: List<ArMessageItem>): List<ArTimelineItem> {
    // 同一轮对话（两条用户消息之间）只展示最新一份 Diff 摘要：核心会为本轮每次交付累计全部文件改动，
    // 阶段交付上的旧摘要不应在时间线里重复成多张 Diff 卡。
    val messages = keepLatestTurnDiffPerUserTurn(rawMessages)
    val artifactsByTurn = collectTurnArtifacts(messages)
    val base = buildList {
        val lastDeliveryByTurn = mutableMapOf<String, Int>()
        messages.forEachIndexed { index, message ->
            if (message.turnId != null && message.isConfirmedDelivery()) {
                lastDeliveryByTurn[message.turnId] = index
            }
        }

        val pending = mutableListOf<ArMessageItem>()
        val deliveredTurns = mutableSetOf<String>()

        fun flushPending(boundaryIndex: Int) {
            if (pending.isEmpty()) return
            val items = groupAdjacentTools(pending)
            val deliveryIndex = pending.first().turnId?.let(lastDeliveryByTurn::get)
            if (deliveryIndex != null && deliveryIndex >= boundaryIndex) {
                add(ArTimelineItem.Process(items))
            } else {
                addAll(items)
            }
            pending.clear()
        }

        for ((index, message) in messages.withIndex()) {
            val turnId = message.turnId
            val isLateReport = message.subagentEvent is ArSubagentEvent.Reported &&
                turnId != null && turnId in deliveredTurns
            val isPendingExecution = (message.interaction as? ArConversationInteraction.Execution)?.let {
                it.decision == null
            } == true
            val isDelivery = message.isConfirmedDelivery()
            // 带本轮 Diff 摘要的条目（含中止/无正式交付的轮次）必须独立可见，不能被折进默认折叠的工作过程。
            val isDiffCarrier = message.turnDiffSummary != null
            if (pending.firstOrNull()?.turnId != turnId || message.isUser || isLateReport || isDelivery ||
                isPendingExecution || isDiffCarrier
            ) {
                flushPending(index)
            }

            when {
                isDelivery -> {
                    add(ArTimelineItem.Message(message))
                    if (turnId != null) deliveredTurns.add(turnId)
                }
                message.isUser || isLateReport || isPendingExecution || isDiffCarrier ->
                    add(ArTimelineItem.Message(message))
                else -> pending.add(message)
            }
        }
        flushPending(messages.size)
    }
    if (artifactsByTurn.isEmpty()) return base

    // 生成物组与本轮 Diff 卡同理：收口在本轮「最后一次正式交付」之后，而不是始终挂在时间线末尾。
    // 一轮还在工作时（尚无交付）不渲染卡组，避免它被钉在对话最底部随流式输出往下走；
    // 交付后卡组进入历史，后续工作/新消息都在它下面，自然随会话滚动上去。
    // 没有交付就被下一条用户消息打断的轮次（插话），退而在该用户消息之前收口上一轮的组。
    val lastDeliveryIndexByTurn = mutableMapOf<String, Int>()
    val closedTurnKeyByUserIndex = mutableMapOf<Int, String>()
    var turnKey = LEAD_TURN_KEY
    base.forEachIndexed { index, item ->
        if (item is ArTimelineItem.Message && item.message.isUser) {
            closedTurnKeyByUserIndex[index] = turnKey
            turnKey = item.message.id
        } else if (item is ArTimelineItem.Message && item.message.isConfirmedDelivery()) {
            // 同一轮可能有多条阶段交付：锚点始终取最后一条。
            lastDeliveryIndexByTurn[turnKey] = index
        }
    }
    val deliveredTurnByIndex = lastDeliveryIndexByTurn.entries.associate { (deliveredTurn, index) -> index to deliveredTurn }

    return buildList {
        base.forEachIndexed { index, item ->
            // 无交付且已被下一条用户消息结束的轮次：组的落点是下一条用户消息之前。
            closedTurnKeyByUserIndex[index]?.let { closedTurn ->
                if (closedTurn !in lastDeliveryIndexByTurn) {
                    artifactsByTurn[closedTurn]?.let { add(ArTimelineItem.Artifacts(closedTurn, it)) }
                }
            }
            add(item)
            // 有交付的轮次：组的落点是本轮最后一次正式交付（含 Diff 卡）之后。
            deliveredTurnByIndex[index]?.let { deliveredTurn ->
                artifactsByTurn[deliveredTurn]?.let { add(ArTimelineItem.Artifacts(deliveredTurn, it)) }
            }
        }
    }
}

private fun keepLatestTurnDiffPerUserTurn(messages: List<ArMessageItem>): List<ArMessageItem> {
    if (messages.none { it.turnDiffSummary != null }) return messages
    val lastSummaryIndexByTurn = mutableMapOf<String, Int>()
    var turnKey = LEAD_TURN_KEY
    messages.forEachIndexed { index, message ->
        if (message.isUser) {
            turnKey = message.id
        } else if (message.turnDiffSummary != null) {
            lastSummaryIndexByTurn[turnKey] = index
        }
    }
    var currentTurn = LEAD_TURN_KEY
    return messages.mapIndexed { index, message ->
        if (message.isUser) {
            currentTurn = message.id
            message
        } else if (message.turnDiffSummary != null && lastSummaryIndexByTurn[currentTurn] != index) {
            message.copy(turnDiffSummary = null)
        } else {
            message
        }
    }
}

private fun groupAdjacentTools(messages: List<ArMessageItem>): List<ArTimelineItem> = buildList {
    var start = 0
    while (start < messages.size) {
        val first = messages[start]
        var end = start + 1
        if (first.isToolOnly()) {
            while (end < messages.size && messages[end].turnId == first.turnId && messages[end].isToolOnly()) {
                end++
            }
        }
        if (end - start > 1) {
            add(ArTimelineItem.Tools(messages.subList(start, end).toList()))
        } else {
            add(ArTimelineItem.Message(first))
        }
        start = end
    }
}

private fun ArMessageItem.isConfirmedDelivery(): Boolean =
    isFinalAnswer == true && !isStreaming && !isUser && interaction == null && subagentEvent == null && toolCall == null

private fun ArMessageItem.isToolOnly(): Boolean =
    toolCall != null && !isUser && interaction == null && subagentEvent == null && !isTimelineEvent &&
        content.isBlank()

private fun ArTimelineItem.firstMessageId(): String = when (this) {
    is ArTimelineItem.Message -> message.id
    is ArTimelineItem.Tools -> messages.first().id
    is ArTimelineItem.Process -> items.first().firstMessageId()
    is ArTimelineItem.Artifacts -> artifacts.firstOrNull()?.key ?: turnKey
}
