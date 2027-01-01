package im.onecloud.onesdk.internal

import java.util.ArrayDeque
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal fun interface Cancelable {
    fun cancel()
}

/** 직렬 작업 실행기 — Android 는 단일 스레드 실행기, 시험은 수동 실행기 */
internal interface TaskRunner {
    fun post(task: () -> Unit)
    fun postDelayed(delayMs: Long, task: () -> Unit): Cancelable
}

internal class ExecutorRunner(
    name: String,
    private val log: Logger = SdkLog.logger,
) : TaskRunner {
    private val executor = ScheduledThreadPoolExecutor(1) { r ->
        Thread(r, name).apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

    override fun post(task: () -> Unit) {
        try {
            executor.execute { runSafely(task) }
        } catch (e: RejectedExecutionException) {
            log.w("작업을 실행하지 못했습니다", e)
        }
    }

    override fun postDelayed(delayMs: Long, task: () -> Unit): Cancelable = try {
        val future = executor.schedule({ runSafely(task) }, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        Cancelable { future.cancel(false) }
    } catch (e: RejectedExecutionException) {
        log.w("예약 작업을 실행하지 못했습니다", e)
        Cancelable { }
    }

    private fun runSafely(task: () -> Unit) {
        try {
            task()
        } catch (t: Throwable) {
            // SDK 오류가 앱을 죽이지 않게
            log.e("OneSDK 내부 오류", t)
        }
    }
}

/**
 * 초기화 전 호출을 쌓아 두는 문. `open` 되면 쌓인 것을 순서대로 실행기에 넘기고, 그 뒤 호출은 바로 넘긴다.
 * 예외를 던지지 않는다 — 너무 많이 쌓이면 가장 오래된 것을 버린다.
 */
internal class CallGate(
    private val maxPending: Int = 1_000,
    private val log: Logger = SdkLog.logger,
) {
    private val pending = ArrayDeque<() -> Unit>()
    private var runner: TaskRunner? = null
    private var warned = false

    val isOpen: Boolean
        @Synchronized get() = runner != null

    val pendingCount: Int
        @Synchronized get() = pending.size

    @Synchronized
    fun submit(task: () -> Unit) {
        val r = runner
        if (r != null) {
            r.post(task)
            return
        }
        if (pending.size >= maxPending) {
            pending.pollFirst()
            if (!warned) {
                warned = true
                log.w("OneSDK.init() 전에 너무 많이 호출했습니다 — 오래된 호출을 버립니다")
            }
        }
        pending.addLast(task)
    }

    @Synchronized
    fun open(runner: TaskRunner) {
        this.runner = runner
        while (true) {
            val task = pending.pollFirst() ?: break
            runner.post(task)
        }
    }
}
