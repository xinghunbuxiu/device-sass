package com.lixh.device.task

import java.util.Collections

enum class TaskActionType {
    WAIT,
    CAPTURE_SCREEN,
    FIND_TEXT,
    TAP_TEXT,
    ASSERT_TEXT,
    FINISH
}

sealed interface TaskAction {
    val type: TaskActionType
}

data class WaitAction(val durationMs: Long) : TaskAction {
    override val type = TaskActionType.WAIT
}

data object CaptureScreenAction : TaskAction {
    override val type = TaskActionType.CAPTURE_SCREEN
}

data class FindTextAction(
    val text: String,
    val minimumConfidence: Float = 0.8f
) : TaskAction {
    override val type = TaskActionType.FIND_TEXT
}

data class TapTextAction(
    val text: String,
    val minimumConfidence: Float = 0.8f
) : TaskAction {
    override val type = TaskActionType.TAP_TEXT
}

data class AssertTextAction(
    val text: String,
    val minimumConfidence: Float = 0.8f
) : TaskAction {
    override val type = TaskActionType.ASSERT_TEXT
}

data class FinishAction(val resultCode: String = "success") : TaskAction {
    override val type = TaskActionType.FINISH
}

data class TaskStep(
    val id: String,
    val action: TaskAction,
    val timeoutMs: Long = DEFAULT_STEP_TIMEOUT_MS,
    val retryLimit: Int = 0
) {
    init {
        require(ID_PATTERN.matches(id)) { "Invalid step ID." }
        require(timeoutMs in MIN_STEP_TIMEOUT_MS..MAX_STEP_TIMEOUT_MS) {
            "Step timeout is outside the permitted range."
        }
        require(retryLimit in 0..MAX_RETRY_LIMIT) { "Retry limit is outside the permitted range." }
        when (action) {
            is WaitAction -> require(action.durationMs in 0..MAX_WAIT_MS) {
                "Wait duration is outside the permitted range."
            }
            is FindTextAction -> validateTextMatch(action.text, action.minimumConfidence)
            is TapTextAction -> validateTextMatch(action.text, action.minimumConfidence)
            is AssertTextAction -> validateTextMatch(action.text, action.minimumConfidence)
            is FinishAction -> require(action.resultCode.isNotBlank() && action.resultCode.length <= 64) {
                "Finish result code is invalid."
            }
            CaptureScreenAction -> Unit
        }
    }

    private companion object {
        const val ID_PATTERN_STRING = "[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}"
        val ID_PATTERN = Regex(ID_PATTERN_STRING)

        fun validateTextMatch(text: String, confidence: Float) {
            require(text.isNotBlank() && text.length <= MAX_MATCH_TEXT_LENGTH) {
                "Text match query is invalid."
            }
            require(confidence.isFinite() && confidence in 0f..1f) {
                "Confidence must be between zero and one."
            }
        }
    }
}

class TaskScript(
    val schemaVersion: Int,
    val scriptId: String,
    val version: Int,
    steps: List<TaskStep>
) {
    val steps: List<TaskStep> = Collections.unmodifiableList(steps.toList())

    init {
        require(schemaVersion == CURRENT_SCHEMA_VERSION) { "Unsupported task schema version." }
        require(SCRIPT_ID_PATTERN.matches(scriptId)) { "Invalid script ID." }
        require(version > 0) { "Script version must be positive." }
        require(this.steps.isNotEmpty() && this.steps.size <= MAX_STEP_COUNT) {
            "Script must contain between one and $MAX_STEP_COUNT steps."
        }
        require(this.steps.map { it.id }.toSet().size == this.steps.size) {
            "Step IDs must be unique."
        }
        require(this.steps.last().action is FinishAction) {
            "The final step must explicitly finish the task."
        }
        require(this.steps.dropLast(1).none { it.action is FinishAction }) {
            "Finish action may only appear as the final step."
        }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_STEP_COUNT = 100
        private val SCRIPT_ID_PATTERN = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")
    }
}

enum class TaskState {
    CREATED,
    VALIDATED,
    QUEUED,
    DELIVERED,
    ACCEPTED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED;

    val isTerminal: Boolean
        get() = this in TERMINAL_STATES

    companion object {
        private val TERMINAL_STATES = setOf(SUCCEEDED, FAILED, CANCELLED, EXPIRED)
    }
}

object TaskStateTransitions {
    private val allowed = mapOf(
        TaskState.CREATED to setOf(TaskState.VALIDATED, TaskState.FAILED, TaskState.CANCELLED, TaskState.EXPIRED),
        TaskState.VALIDATED to setOf(TaskState.QUEUED, TaskState.FAILED, TaskState.CANCELLED, TaskState.EXPIRED),
        TaskState.QUEUED to setOf(TaskState.DELIVERED, TaskState.FAILED, TaskState.CANCELLED, TaskState.EXPIRED),
        TaskState.DELIVERED to setOf(TaskState.ACCEPTED, TaskState.FAILED, TaskState.CANCELLED, TaskState.EXPIRED),
        TaskState.ACCEPTED to setOf(TaskState.RUNNING, TaskState.FAILED, TaskState.CANCELLED, TaskState.EXPIRED),
        TaskState.RUNNING to setOf(
            TaskState.SUCCEEDED,
            TaskState.FAILED,
            TaskState.CANCELLED,
            TaskState.EXPIRED
        )
    )

    fun canTransition(from: TaskState, to: TaskState): Boolean =
        to in allowed[from].orEmpty()

    fun requireTransition(from: TaskState, to: TaskState) {
        require(canTransition(from, to)) {
            "Task state transition $from -> $to is not allowed."
        }
    }
}

private const val MIN_STEP_TIMEOUT_MS = 1L
private const val DEFAULT_STEP_TIMEOUT_MS = 15_000L
private const val MAX_STEP_TIMEOUT_MS = 120_000L
private const val MAX_WAIT_MS = 60_000L
private const val MAX_RETRY_LIMIT = 3
private const val MAX_MATCH_TEXT_LENGTH = 256
