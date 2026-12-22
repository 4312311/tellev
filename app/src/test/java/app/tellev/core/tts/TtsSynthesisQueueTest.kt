package app.tellev.core.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** 串行 TTS 合成队列：后台逐条 FIFO 去重，手动点播插队（打断在途后台任务并稍后重跑）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsSynthesisQueueTest {

    @Test
    fun backgroundTasksRunInOrderAndDedupeSameKey() = runTest {
        val queue = TtsSynthesisQueue(backgroundScope)
        val order = mutableListOf<String>()
        queue.prefetch("a") { order += "a"; File("a.wav") }
        queue.prefetch("a") { order += "a-dup"; File("a2.wav") }
        queue.prefetch("b") { order += "b"; File("b.wav") }
        runCurrent()
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun interactiveJumpsAheadAndPreemptedBackgroundIsRetried() = runTest {
        val queue = TtsSynthesisQueue(backgroundScope)
        val never = CompletableDeferred<Unit>()
        var bg1Attempts = 0
        val order = mutableListOf<String>()
        queue.prefetch("bg1") {
            bg1Attempts++
            if (bg1Attempts == 1) {
                order += "bg1"
                never.await()
            } else {
                order += "bg1-retry"
            }
            File("bg1.wav")
        }
        queue.prefetch("bg2") { order += "bg2"; File("bg2.wav") }
        runCurrent()
        assertEquals(listOf("bg1"), order)

        val manual = async { queue.runInteractive("user") { order += "user"; File("user.wav") } }
        runCurrent()
        // 手动任务打断 bg1 先跑；bg1 被放回后台队首重试，再轮到 bg2。
        assertEquals(listOf("bg1", "user", "bg1-retry", "bg2"), order)
        assertEquals("user.wav", manual.await().name)
    }

    @Test
    fun interactiveSameKeyJoinsRunningBackgroundTask() = runTest {
        val queue = TtsSynthesisQueue(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        queue.prefetch("k") { runs++; gate.await(); File("auto.wav") }
        runCurrent()

        val manual = async { queue.runInteractive("k") { runs++; File("manual.wav") } }
        runCurrent()
        // 同 key 在途：复用它，不重复跑 block，也不打断它。
        assertEquals(1, runs)
        assertFalse(manual.isCompleted)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, runs)
        assertEquals("auto.wav", manual.await().name)
    }

    @Test
    fun interactivePromotesPendingBackgroundTaskOfSameKey() = runTest {
        val queue = TtsSynthesisQueue(backgroundScope)
        val never = CompletableDeferred<Unit>()
        var bg1Attempts = 0
        val order = mutableListOf<String>()
        queue.prefetch("bg1") {
            bg1Attempts++
            if (bg1Attempts == 1) {
                order += "bg1"
                never.await()
            } else {
                order += "bg1-retry"
            }
            File("bg1.wav")
        }
        queue.prefetch("k") { order += "k-auto"; File("k.wav") }
        queue.prefetch("bg2") { order += "bg2"; File("bg2.wav") }
        runCurrent()
        assertEquals(listOf("bg1"), order)

        val manual = async { queue.runInteractive("k") { order += "k-manual"; File("k-manual.wav") } }
        runCurrent()
        // 排队中的后台任务 k 被手动点中：提到队首、打断 bg1、直接复用后台那条的结果。
        assertEquals(listOf("bg1", "k-auto", "bg1-retry", "bg2"), order)
        assertEquals("k.wav", manual.await().name)
    }

    @Test
    fun cancelledInteractiveTaskIsDroppedWithoutRequeue() = runTest {
        val queue = TtsSynthesisQueue(backgroundScope)
        val never = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val manual = async {
            queue.runInteractive("user") {
                order += "user-start"
                never.await()
                order += "user-done"
                File("user.wav")
            }
        }
        runCurrent()
        assertEquals(listOf("user-start"), order)

        manual.cancel()
        runCurrent()
        never.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("user-start"), order)
    }
}