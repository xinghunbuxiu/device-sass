package com.lixh.device.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskExecutionEngineTest {
    @Test
    fun executesStepsInOrderAndReturnsSuccess() {
        val calls = mutableListOf<TaskActionType>()
        val engine = TaskExecutionEngine(
            TaskActionExecutor { action, _, _ ->
                calls += action.type
                TaskActionResult.success()
            }
        )
        val events = mutableListOf<TaskStepEvent>()

        val result = engine.run(
            script(
                TaskStep("wait", WaitAction(10)),
                TaskStep("capture", CaptureScreenAction),
                TaskStep("finish", FinishAction("done"))
            ),
            onEvent = events::add
        )

        assertEquals(TaskState.SUCCEEDED, result.state)
        assertEquals(2, result.completedStepCount)
        assertEquals(listOf(TaskActionType.WAIT, TaskActionType.CAPTURE_SCREEN), calls)
        assertEquals(TaskStepEventType.SUCCEEDED, events.last().type)
    }

    @Test
    fun retriesFailedActionWithinDeclaredLimit() {
        var attempts = 0
        val engine = TaskExecutionEngine(
            TaskActionExecutor { _, _, _ ->
                attempts += 1
                if (attempts < 3) TaskActionResult.failure("not_ready")
                else TaskActionResult.success()
            }
        )
        val events = mutableListOf<TaskStepEvent>()

        val result = engine.run(
            script(
                TaskStep("capture", CaptureScreenAction, retryLimit = 2),
                TaskStep("finish", FinishAction())
            ),
            onEvent = events::add
        )

        assertEquals(TaskState.SUCCEEDED, result.state)
        assertEquals(3, attempts)
        assertEquals(2, events.count { it.type == TaskStepEventType.RETRYING })
    }

    @Test
    fun failsAfterRetryLimitIsExhausted() {
        var attempts = 0
        val result = TaskExecutionEngine(
            TaskActionExecutor { _, _, _ ->
                attempts += 1
                TaskActionResult.failure("ocr_unavailable")
            }
        ).run(
            script(
                TaskStep("recognize", FindTextAction("Continue"), retryLimit = 1),
                TaskStep("finish", FinishAction())
            )
        )

        assertEquals(TaskState.FAILED, result.state)
        assertEquals("recognize", result.failedStepId)
        assertEquals("ocr_unavailable", result.resultCode)
        assertEquals(2, attempts)
    }

    @Test
    fun observesCancellationBeforeStartingNextStep() {
        lateinit var control: TaskRunControl
        var executed = 0
        val engine = TaskExecutionEngine(
            TaskActionExecutor { _, _, runControl ->
                executed += 1
                runControl.cancel()
                TaskActionResult.success()
            }
        )
        control = TaskRunControl()

        val result = engine.run(
            script(
                TaskStep("first", CaptureScreenAction),
                TaskStep("second", CaptureScreenAction),
                TaskStep("finish", FinishAction())
            ),
            control
        )

        assertEquals(TaskState.CANCELLED, result.state)
        assertEquals(1, executed)
        assertEquals(1, result.completedStepCount)
        assertTrue(control.isCancellationRequested())
    }

    @Test
    fun mapsExecutorExceptionToStableFailureCode() {
        val result = TaskExecutionEngine(
            TaskActionExecutor { _, _, _ -> error("private platform detail") }
        ).run(
            script(
                TaskStep("capture", CaptureScreenAction),
                TaskStep("finish", FinishAction())
            )
        )

        assertEquals(TaskState.FAILED, result.state)
        assertEquals("action_provider_exception", result.resultCode)
    }

    @Test
    fun marksStepTimedOutWhenExecutorReturnsAfterDeadline() {
        var now = 100L
        val clock = TaskMonotonicClock { now }
        val result = TaskExecutionEngine(
            executor = TaskActionExecutor { _, _, _ ->
                now += 501
                TaskActionResult.success()
            },
            clock = clock
        ).run(
            script(
                TaskStep("slow", CaptureScreenAction, timeoutMs = 500),
                TaskStep("finish", FinishAction())
            )
        )

        assertEquals(TaskState.FAILED, result.state)
        assertEquals("step_timeout", result.resultCode)
    }

    @Test
    fun passesTimeoutToActionProvider() {
        var receivedTimeout = 0L
        TaskExecutionEngine(
            TaskActionExecutor { _, timeoutMs, _ ->
                receivedTimeout = timeoutMs
                TaskActionResult.success()
            }
        ).run(
            script(
                TaskStep("capture", CaptureScreenAction, timeoutMs = 2_000),
                TaskStep("finish", FinishAction())
            )
        )

        assertEquals(2_000L, receivedTimeout)
    }

    @Test
    fun cancellationSignalIsIdempotent() {
        val control = TaskRunControl()

        assertTrue(control.cancel())
        assertFalse(control.cancel())
        assertTrue(control.isCancellationRequested())
    }


    @Test
    fun eventSinkFailureDoesNotInterruptTaskExecution() {
        var executed = 0
        val result = TaskExecutionEngine(
            TaskActionExecutor { _, _, _ ->
                executed += 1
                TaskActionResult.success()
            }
        ).run(
            script(
                TaskStep("capture", CaptureScreenAction),
                TaskStep("finish", FinishAction())
            ),
            onEvent = { error("event sink unavailable") }
        )

        assertEquals(TaskState.SUCCEEDED, result.state)
        assertEquals(1, executed)
    }

    @Test
    fun capsEachActionTimeoutToRemainingTaskRuntime() {
        var now = 100L
        val receivedTimeouts = mutableListOf<Long>()
        var calls = 0
        val result = TaskExecutionEngine(
            executor = TaskActionExecutor { _, timeoutMs, _ ->
                receivedTimeouts += timeoutMs
                calls += 1
                if (calls == 1) now += 400
                TaskActionResult.success()
            },
            clock = TaskMonotonicClock { now }
        ).run(
            script(
                TaskStep("first", CaptureScreenAction, timeoutMs = 800),
                TaskStep("second", CaptureScreenAction, timeoutMs = 800),
                TaskStep("finish", FinishAction())
            ),
            maxRuntimeMs = 1_000
        )

        assertEquals(TaskState.SUCCEEDED, result.state)
        assertEquals(listOf(800L, 600L), receivedTimeouts)
    }

    @Test
    fun expiresTaskWhenAnActionConsumesTheOverallRuntimeBudget() {
        var now = 100L
        val result = TaskExecutionEngine(
            executor = TaskActionExecutor { _, _, _ ->
                now += 1_001
                TaskActionResult.success()
            },
            clock = TaskMonotonicClock { now }
        ).run(
            script(
                TaskStep("slow", CaptureScreenAction, timeoutMs = 5_000),
                TaskStep("finish", FinishAction())
            ),
            maxRuntimeMs = 1_000
        )

        assertEquals(TaskState.EXPIRED, result.state)
        assertEquals("task_runtime_exceeded", result.resultCode)
        assertEquals(0, result.completedStepCount)
    }

    @Test
    fun rejectsInvalidOverallRuntimeBudget() {
        val engine = TaskExecutionEngine(TaskActionExecutor { _, _, _ -> TaskActionResult.success() })
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            engine.run(script(TaskStep("finish", FinishAction())), maxRuntimeMs = 999)
        }
    }

    private fun script(vararg steps: TaskStep) =
        TaskScript(1, "engine-test", 1, steps.toList())
}
