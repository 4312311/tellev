package app.tellev.core.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

/**
 * 串行 TTS 合成队列（全 App 共用一份）：同一时刻只发一个合成请求，避免多个请求把 TTS
 * 服务压成一团、互相抢缓存写入。
 *
 * - [prefetch]：后台预生成（回复后自动生成开着的联系人），先进先出逐个跑；同 key 在途
 *   任务去重，不重复调接口。
 * - [runInteractive]：用户手动点的语音。命中已缓存时由调用方直接返回、不经过队列；
 *   需要合成时插队到最前面：排着队的后台任务会被提到队首，正在跑的后台任务会被让路
 *   （取消后放回后台队首，手动合成完再继续），保证手动点的不被预生成拖住。
 *   同 key 已有在途任务时直接复用它（手动与自动生成的是同一段语音）。
 */
class TtsSynthesisQueue(private val scope: CoroutineScope) {

    private class Task(
        val key: String,
        val block: suspend () -> File,
        val interactive: Boolean,
    ) {
        val result = CompletableDeferred<Result<File>>()
        /** 排队中被手动点中提升为优先（受 [lock] 保护）。 */
        var high = interactive
        /** 调用方取消（仅 interactive 任务）：取消后不再重排（受 [lock] 保护）。 */
        var callerCancelled = false
        /** 被插队的手动任务打断：当前这次取消，稍后回到后台队首重跑（受 [lock] 保护）。 */
        var preempted = false
    }

    private val lock = Any()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val highQueue = ArrayDeque<Task>()
    private val lowQueue = ArrayDeque<Task>()

    /** key → 在途（排队或正在跑）任务：去重与手动复用结果用。 */
    private val inFlight = HashMap<String, Task>()
    private var current: Task? = null
    private var currentJob: Job? = null

    init {
        scope.launch { workerLoop() }
    }

    /** 后台预生成：入队即返回；同 key 已有任务（不管优先级）时不再排。 */
    fun prefetch(key: String, block: suspend () -> File) {
        val added = synchronized(lock) {
            if (inFlight.containsKey(key)) return
            val task = Task(key, block, interactive = false)
            inFlight[key] = task
            lowQueue.addLast(task)
            true
        }
        if (added) wake.trySend(Unit)
    }

    /** 手动点播的合成：插队优先，返回合成结果；调用方取消时撤掉自己提交的任务。 */
    suspend fun runInteractive(key: String, block: suspend () -> File): File {
        val task = submitInteractive(key, block)
        return try {
            task.result.await().getOrThrow()
        } catch (e: CancellationException) {
            if (task.interactive) cancelTask(task)
            throw e
        }
    }

    private fun submitInteractive(key: String, block: suspend () -> File): Task {
        var added = false
        val task = synchronized(lock) {
            val found = inFlight[key]
            if (found != null) {
                // 同 key 已在途：排队中的提到优先级队首，正在跑的保持原样。
                if (current !== found) {
                    lowQueue.remove(found)
                    highQueue.remove(found)
                    found.high = true
                    highQueue.addFirst(found)
                    added = true
                }
                preemptLocked(except = found)
                found
            } else {
                val created = Task(key, block, interactive = true)
                inFlight[key] = created
                highQueue.addFirst(created)
                preemptLocked(except = created)
                added = true
                created
            }
        }
        if (added) wake.trySend(Unit)
        return task
    }

    /** 让正在跑的任务给插队的手动任务让路：取消当前这次执行，完成后放回后台队首重跑。 */
    private fun preemptLocked(except: Task) {
        val cur = current ?: return
        if (cur === except || cur.preempted || cur.callerCancelled) return
        cur.preempted = true
        currentJob?.cancel()
    }

    private fun cancelTask(task: Task) {
        var cancelJob = false
        synchronized(lock) {
            if (task.callerCancelled) return
            task.callerCancelled = true
            task.preempted = false
            highQueue.remove(task)
            lowQueue.remove(task)
            if (inFlight[task.key] === task) inFlight.remove(task.key)
            if (current === task) cancelJob = true
        }
        if (cancelJob) currentJob?.cancel()
        task.result.completeExceptionally(CancellationException("TTS synthesis cancelled"))
    }

    private suspend fun workerLoop() {
        while (true) {
            val picked = synchronized(lock) { pickLocked() }
            if (picked == null) {
                wake.receive()
                continue
            }
            val (task, job) = picked
            job.start()
            job.join()
            finish(task)
        }
    }

    private fun pickLocked(): Pair<Task, Job>? {
        while (true) {
            val task = highQueue.removeFirstOrNull() ?: lowQueue.removeFirstOrNull() ?: return null
            if (task.callerCancelled) continue
            current = task
            val job = scope.launch(start = CoroutineStart.LAZY) { execute(task) }
            currentJob = job
            return task to job
        }
    }

    private suspend fun execute(task: Task) {
        try {
            val file = task.block()
            task.result.complete(Result.success(file))
        } catch (e: CancellationException) {
            // 被打断（让路 / 调用方取消）：结果留到 finish 决定是重跑还是作废。
            throw e
        } catch (e: Throwable) {
            task.result.complete(Result.failure(e))
        }
    }

    private fun finish(task: Task) {
        var requeue = false
        var cancelled = false
        synchronized(lock) {
            if (current === task) {
                current = null
                currentJob = null
            }
            if (inFlight[task.key] === task) inFlight.remove(task.key)
            if (task.preempted && !task.callerCancelled) {
                task.preempted = false
                if (inFlight[task.key] == null) {
                    task.high = false
                    inFlight[task.key] = task
                    lowQueue.addFirst(task)
                    requeue = true
                } else {
                    // 期间同 key 已有新任务接管：这次被打断的结果作废。
                    cancelled = true
                }
            } else if (!task.result.isCompleted) {
                cancelled = true
            }
        }
        if (requeue) wake.trySend(Unit)
        if (cancelled) {
            task.result.complete(Result.failure(CancellationException("TTS synthesis cancelled")))
        }
    }
}