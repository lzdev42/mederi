package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** In-memory transitions for one preview conversation. These simulated tools use fixed results. */
internal class ArFakeConversationRun(private val playbackScope: CoroutineScope) {
    private enum class Mode { REPLY, INTERRUPT, RESUME }

    private class Attempt(val turnId: String, val mode: Mode) {
        lateinit var job: Job
        var steering: String? = null
    }

    private val transitions = Mutex()
    private val status = MutableStateFlow(ArConversationRun())
    val state = status.asStateFlow()

    private var active: Attempt? = null
    private var interruptedTurnId: String? = null
    private val rollbackTargets = mutableMapOf<String, String>()

    @OptIn(ExperimentalUuidApi::class)
    suspend fun send(messages: MutableStateFlow<List<ArMessageItem>>, input: ChatPromptInput): Result<Unit> =
        coroutineScope {
            val attempt = transitions.withLock {
                val messageId = input.messageId ?: "demo-user-${Uuid.random()}"
                if (messages.value.any { it.id == messageId }) return@withLock null
                val running = active
                if (running != null) {
                    messages.update { it + userMessage(messageId, running.turnId, input.text) }
                    running.steering = input.text
                    return@withLock null
                }

                val resumeTurnId = interruptedTurnId.takeIf { input.text.trim().equals("Continue", ignoreCase = true) }
                val mode = when {
                    resumeTurnId != null -> Mode.RESUME
                    input.text.trim() == "/demo interrupt" -> Mode.INTERRUPT
                    else -> Mode.REPLY
                }
                val attempt = createAttempt(this, messages, resumeTurnId ?: "demo-turn-${Uuid.random()}", mode)
                messages.update { it + userMessage(messageId, attempt.turnId, input.text) }
                activate(attempt)
                attempt
            }

            if (attempt != null) {
                try {
                    attempt.job.start()
                    attempt.job.join()
                } finally {
                    // A caller can be cancelled before the lazy playback has entered its own cleanup.
                    clearUnfinished(messages, attempt)
                }
            }
            Result.success(Unit)
        }

    @OptIn(ExperimentalCoroutinesApi::class, ExperimentalUuidApi::class)
    suspend fun rollbackAndSend(
        messages: MutableStateFlow<List<ArMessageItem>>,
        targetMessageId: String,
        input: ChatPromptInput,
    ): Result<Unit> = transitions.withLock {
        if (input.text.isBlank()) return@withLock Result.failure(IllegalArgumentException("Replacement is blank"))
        val messageId = input.messageId ?: "demo-user-${Uuid.random()}"
        val turnId = "demo-turn-${Uuid.random()}"
        val replacement = userMessage(messageId, turnId, input.text)
        while (true) {
            val snapshot = messages.value
            val priorMessage = snapshot.firstOrNull { it.id == messageId }
            if (priorMessage != null) {
                return@withLock if (rollbackTargets[messageId] == targetMessageId && priorMessage.content == input.text) {
                    Result.success(Unit)
                } else Result.failure(IllegalArgumentException("Message ID already exists"))
            }
            if (active != null || !playbackScope.isActive) {
                return@withLock Result.failure(IllegalStateException("Conversation is not ready to roll back"))
            }
            val index = snapshot.indexOfFirst { it.id == targetMessageId && it.isUser }
            if (index < 0) return@withLock Result.failure(IllegalArgumentException("User message not found"))

            // Other demo events may append to the timeline. Validate again if the snapshot changed.
            if (messages.compareAndSet(snapshot, snapshot.take(index) + replacement)) {
                snapshot.subList(index, snapshot.size).forEach { rollbackTargets.remove(it.id) }
                rollbackTargets[messageId] = targetMessageId
                break
            }
        }
        val mode = if (input.text.trim() == "/demo interrupt") Mode.INTERRUPT else Mode.REPLY
        // Enter the playback cleanup even if its owning scope is cancelled just after acceptance.
        val attempt = createAttempt(playbackScope, messages, turnId, mode, start = CoroutineStart.ATOMIC)
        activate(attempt)
        Result.success(Unit)
    }

    suspend fun abort(messages: MutableStateFlow<List<ArMessageItem>>) {
        transitions.withLock {
            active?.let { stop(messages, it) }
        }
    }

    suspend fun dismiss(feedbackId: String): Result<Unit> = transitions.withLock {
        if (status.value.feedback?.id != feedbackId) {
            Result.failure(IllegalArgumentException("Conversation feedback not found"))
        } else {
            status.value = status.value.copy(feedback = null)
            Result.success(Unit)
        }
    }

    private fun createAttempt(
        scope: CoroutineScope,
        messages: MutableStateFlow<List<ArMessageItem>>,
        turnId: String,
        mode: Mode,
        start: CoroutineStart = CoroutineStart.LAZY,
    ): Attempt {
        val attempt = Attempt(turnId, mode)
        attempt.job = scope.launch(start = start) {
            try {
                play(messages, attempt)
            } finally {
                clearUnfinished(messages, attempt)
            }
        }
        return attempt
    }

    private fun activate(attempt: Attempt) {
        active = attempt
        interruptedTurnId = null
        status.value = ArConversationRun(isRunning = true)
    }

    private suspend fun clearUnfinished(messages: MutableStateFlow<List<ArMessageItem>>, attempt: Attempt) {
        withContext(NonCancellable) {
            transitions.withLock {
                if (active === attempt) stop(messages, attempt)
            }
        }
    }

    private fun stop(messages: MutableStateFlow<List<ArMessageItem>>, attempt: Attempt) {
        active = null
        attempt.job.cancel()
        messages.update { snapshot ->
            snapshot.map { message ->
                if (message.turnId == attempt.turnId) {
                    val call = message.toolCall
                    val input = when (val state = call?.state) {
                        is ToolCallState.Running -> state.input
                        is ToolCallState.Pending -> state.input
                        else -> null
                    }
                    val stoppedCall = if (call != null && input != null) {
                        call.copy(state = ToolCallState.Failed(input, "已停止"), isFailed = true)
                    } else call
                    message.copy(isStreaming = false, toolCall = stoppedCall)
                } else message
            }
        }
        status.value = ArConversationRun()
    }

    private suspend fun play(messages: MutableStateFlow<List<ArMessageItem>>, attempt: Attempt) {
        val turnId = attempt.turnId
        val reply = assistantMessage("$turnId-reply", turnId, "项目说明和文档目录已检查。")
        val delivery = if (attempt.mode == Mode.RESUME) reply.copy(id = "$turnId-resume") else reply

        delay(450)
        if (attempt.mode != Mode.RESUME) playTools(messages, attempt)

        show(attempt) {
            messages.update { it + delivery.copy(isStreaming = true) }
        }
        delay(650)
        show(attempt) {
            if (attempt.mode == Mode.INTERRUPT) {
                replace(messages, delivery.copy(isStreaming = false))
                interruptedTurnId = turnId
                status.value = ArConversationRun(
                    feedback = ArConversationFeedback(
                        id = "$turnId-interrupted",
                        summary = "流式回复中断",
                        diagnostic = "演示 SSE 在收到结束帧前关闭。已收到的正文仍在对话中。",
                        isStreamInterrupted = true,
                    ),
                )
            } else {
                val answer = buildString {
                    append(delivery.content)
                    append("建议先核对现有设计，再确定实现范围和验证方式。")
                    attempt.steering?.let { append("\n\n已收到补充：「$it」。") }
                }
                val finalMessage = delivery.copy(content = answer, isFinalAnswer = true)
                // A steering message may arrive after the first chunk. Keep the delivery after it.
                messages.update { snapshot -> snapshot.filterNot { it.id == delivery.id } + finalMessage }
                status.value = ArConversationRun()
            }
            active = null
        }
    }

    private suspend fun playTools(messages: MutableStateFlow<List<ArMessageItem>>, attempt: Attempt) {
        val turnId = attempt.turnId
        val interim = assistantMessage("$turnId-interim", turnId, "我先查看项目说明和文档目录，再整理这项任务的建议。")
        show(attempt) { messages.update { it + interim } }

        delay(450)
        val readInput = mapOf("path" to "README.md")
        val listInput = mapOf("path" to "docs/")
        val readCall = ToolCallUi("$turnId-read", "read_file", ToolCallState.Running(readInput), "README.md")
        val listCall = ToolCallUi("$turnId-list", "list_directory", ToolCallState.Pending(listInput), "docs/")
        val readMessage = interim.copy(id = readCall.id, content = "", toolCall = readCall)
        val listMessage = interim.copy(id = listCall.id, content = "", toolCall = listCall)
        show(attempt) { messages.update { it + listOf(readMessage, listMessage) } }

        delay(750)
        val readFinished = readCall.copy(
            state = ToolCallState.Completed(readInput, "# 项目说明\n文档和原型位于 docs/ 目录。"),
        )
        val listRunning = listCall.copy(state = ToolCallState.Running(listInput))
        show(attempt) {
            val updated = mapOf(
                readCall.id to readMessage.copy(toolCall = readFinished),
                listCall.id to listMessage.copy(toolCall = listRunning),
            )
            messages.update { snapshot -> snapshot.map { updated[it.id] ?: it } }
        }

        delay(750)
        val listFinished = listCall.copy(state = ToolCallState.Completed(listInput, "architecture/\ndesign/"))
        show(attempt) { replace(messages, listMessage.copy(toolCall = listFinished)) }
    }

    private suspend fun show(attempt: Attempt, transition: () -> Unit) {
        transitions.withLock {
            if (active === attempt) transition()
        }
    }

    private fun replace(messages: MutableStateFlow<List<ArMessageItem>>, replacement: ArMessageItem) {
        messages.update { snapshot -> snapshot.map { if (it.id == replacement.id) replacement else it } }
    }

    private fun userMessage(id: String, turnId: String, content: String) =
        ArMessageItem(id, isUser = true, authorName = "You", content = content, timestamp = "刚刚", turnId = turnId)

    private fun assistantMessage(id: String, turnId: String, content: String) =
        ArMessageItem(
            id,
            isUser = false,
            authorName = "Mederi",
            content = content,
            timestamp = "刚刚",
            turnId = turnId,
            isFinalAnswer = false,
        )
}
