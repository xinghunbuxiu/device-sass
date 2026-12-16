package com.lixh.device.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskScriptTest {
    @Test
    fun acceptsBoundedScriptEndingWithFinish() {
        val script = TaskScript(
            schemaVersion = 1,
            scriptId = "open-settings",
            version = 1,
            steps = listOf(
                TaskStep("capture", CaptureScreenAction),
                TaskStep("finish", FinishAction())
            )
        )

        assertEquals(2, script.steps.size)
    }

    @Test
    fun rejectsDuplicateStepIds() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskScript(
                1,
                "duplicate-steps",
                1,
                listOf(
                    TaskStep("same", CaptureScreenAction),
                    TaskStep("same", FinishAction())
                )
            )
        }
    }

    @Test
    fun rejectsScriptWithoutFinalFinishAction() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskScript(1, "missing-finish", 1, listOf(TaskStep("capture", CaptureScreenAction)))
        }
    }

    @Test
    fun rejectsUnsupportedSchemaVersion() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskScript(2, "future-schema", 1, listOf(TaskStep("finish", FinishAction())))
        }
    }

    @Test
    fun rejectsOutOfRangeWait() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskStep("long-wait", WaitAction(60_001))
        }
    }

    @Test
    fun rejectsInvalidOcrConfidence() {
        assertThrows(IllegalArgumentException::class.java) {
            TaskStep("find", FindTextAction("Continue", 1.5f))
        }
    }

    @Test
    fun exposesDefensiveStepCopy() {
        val source = mutableListOf(TaskStep("finish", FinishAction()))
        val script = TaskScript(1, "immutable", 1, source)
        source.clear()

        assertEquals(1, script.steps.size)
    }
}

class TaskStateTransitionsTest {
    @Test
    fun allowsNormalExecutionPath() {
        val path = listOf(
            TaskState.CREATED,
            TaskState.VALIDATED,
            TaskState.QUEUED,
            TaskState.DELIVERED,
            TaskState.ACCEPTED,
            TaskState.RUNNING,
            TaskState.SUCCEEDED
        )

        path.zipWithNext().forEach { (from, to) ->
            assertTrue(TaskStateTransitions.canTransition(from, to))
        }
    }

    @Test
    fun rejectsSkippingDeliveryAcknowledgement() {
        assertFalse(TaskStateTransitions.canTransition(TaskState.QUEUED, TaskState.RUNNING))
    }

    @Test
    fun terminalStatesCannotTransitionAgain() {
        assertFalse(TaskStateTransitions.canTransition(TaskState.SUCCEEDED, TaskState.RUNNING))
        assertFalse(TaskStateTransitions.canTransition(TaskState.FAILED, TaskState.CANCELLED))
    }

    @Test
    fun permitsCancellationBeforeExecution() {
        assertTrue(TaskStateTransitions.canTransition(TaskState.QUEUED, TaskState.CANCELLED))
    }

    @Test
    fun permitsFailureBeforeExecutionStarts() {
        assertTrue(TaskStateTransitions.canTransition(TaskState.DELIVERED, TaskState.FAILED))
    }
}
