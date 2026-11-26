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
}

/** Projects the snapshot in insertion order, folding completed work in place at each boundary. */
internal fun projectArConversationTimeline(messages: List<ArMessageItem>): List<ArTimelineItem> = buildList {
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
        if (pending.firstOrNull()?.turnId != turnId || message.isUser || isLateReport || isDelivery || isPendingExecution) {
            flushPending(index)
        }

        when {
            isDelivery -> {
                add(ArTimelineItem.Message(message))
                if (turnId != null) deliveredTurns.add(turnId)
            }
            message.isUser || isLateReport || isPendingExecution -> add(ArTimelineItem.Message(message))
            else -> pending.add(message)
        }
    }
    flushPending(messages.size)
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
}
