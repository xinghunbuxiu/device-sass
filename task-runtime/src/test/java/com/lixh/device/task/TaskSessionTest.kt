package com.lixh.device.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

class TaskSessionTest {
    private val directExecutor = Executor { command -> command.run() }

    @Test
    fun runsOnceAndClosesOwnedExecutorAfterCompletion() {
        var closeCount = 0
        val executor = object : TaskActionExecutor, AutoCloseable {
            override fun execute(action: TaskAction, timeoutMs: Long, control: TaskRunControl) =
                TaskActionResult.success()
            override fun close() { closeCount++ }
        }
        val session = TaskSession(executor, directExecutor)

        val result = session.start(script()).get()

        assertEquals(TaskState.SUCCEEDED, result.state)
        assertEquals(TaskSessionState.SUCCEEDED, session.state)
        assertEquals(1, closeCount)
        assertThrows(IllegalStateException::class.java) { session.start(script()) }
    }

    @Test
    fun closesResourcesWhenClosedBeforeStart() {
        var closeCount = 0
        val executor = object : TaskActionExecutor, AutoCloseable {
            override fun execute(action: TaskAction, timeoutMs: Long, control: TaskRunControl) =
                TaskActionResult.success()
            override fun close() { closeCount++ }
        }
        val session = TaskSession(executor, directExecutor)

        session.close()
        session.close()

        assertEquals(TaskSessionState.CLOSED, session.state)
        assertEquals(1, closeCount)
        assertThrows(IllegalStateException::class.java) { session.start(script()) }
    }

    @Test
    fun cancellationBeforeStartPreventsExecutionAndClosesResources() {
        var executed = false
        var closeCount = 0
        val executor = object : TaskActionExecutor, AutoCloseable {
            override fun execute(action: TaskAction, timeoutMs: Long, control: TaskRunControl): TaskActionResult {
                executed = true
                return TaskActionResult.success()
            }
            override fun close() { closeCount++ }
        }
        val session = TaskSession(executor, directExecutor)

        assertTrue(session.cancel())
        assertFalse(session.cancel())

        assertEquals(TaskSessionState.CANCELLED, session.state)
        assertFalse(executed)
        assertEquals(1, closeCount)
    }

    @Test
    fun reportsWorkerRejectionAndClosesResources() {
        var closeCount = 0
        val executor = object : TaskActionExecutor, AutoCloseable {
            override fun execute(action: TaskAction, timeoutMs: Long, control: TaskRunControl) =
                TaskActionResult.success()
            override fun close() { closeCount++ }
        }
        val rejectingWorker = Executor { throw RejectedExecutionException() }
        val session = TaskSession(executor, rejectingWorker)

        val result = session.start(script()).get()

        assertEquals(TaskState.FAILED, result.state)
        assertEquals("task_worker_rejected", result.resultCode)
        assertEquals(TaskSessionState.FAILED, session.state)
        assertEquals(1, closeCount)
    }


    @Test
    fun cancellationAfterSchedulingStopsBeforeFirstAction() {
        var scheduled: Runnable? = null
        var executed = false
        var closeCount = 0
        val worker = Executor { command -> scheduled = command }
        val executor = object : TaskActionExecutor, AutoCloseable {
            override fun execute(action: TaskAction, timeoutMs: Long, control: TaskRunControl): TaskActionResult {
                executed = true
                return TaskActionResult.success()
            }
            override fun close() { closeCount++ }
        }
        val session = TaskSession(executor, worker)

        val future = session.start(
            TaskScript(
                1, "cancel-running-test", 1,
                listOf(
                    TaskStep("wait", WaitAction(1)),
                    TaskStep("finish", FinishAction("complete"))
                )
            )
        )
        assertTrue(session.cancel())
        scheduled!!.run()

        assertEquals(TaskState.CANCELLED, future.get().state)
        assertEquals(TaskSessionState.CANCELLED, session.state)
        assertFalse(executed)
        assertEquals(1, closeCount)
    }

    private fun script() = TaskScript(
        1, "session-test", 1,
        listOf(TaskStep("finish", FinishAction("complete")))
    )
}
