package dev.junta.firmamobile.network

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Response

internal interface BoundedCallHandle {
    /** Called when the awaiting coroutine is cancelled; cancels the call and suppresses further callbacks. */
    fun abandon()

    /** Called on external revocation while the caller is still awaiting a terminal result. */
    fun cancelCall(reason: IOException = IOException("HTTP request cancelled"))
}

internal interface PreparedBoundedCall : BoundedCallHandle {
    /** Dispatches the call if not already abandoned or externally cancelled before start. */
    fun start()
}

internal class BoundedHttpLane(
    maxRunning: Int,
    maxPerHost: Int,
    maxAdmitted: Int,
    executor: ExecutorService = BoundedPublicDns.HTTP_EXECUTOR,
    private val deadlineScheduler: (Long, Runnable) -> () -> Unit = { delayMillis, task ->
        val future = BoundedPublicDns.HTTP_DEADLINE_EXECUTOR.schedule(
            task,
            delayMillis,
            TimeUnit.MILLISECONDS,
        )
        val cancel: () -> Unit = { future.cancel(false) }
        cancel
    },
) {
    init {
        require(maxRunning > 0) { "maxRunning must be positive" }
        require(maxPerHost in 1..maxRunning) { "maxPerHost must be in 1..maxRunning" }
        require(maxAdmitted >= maxRunning) { "maxAdmitted must be >= maxRunning" }
    }

    val dispatcher: Dispatcher = Dispatcher(executor).apply {
        maxRequests = maxRunning
        maxRequestsPerHost = maxPerHost
    }

    private val admission = Semaphore(maxAdmitted)

    internal fun availablePermitsForTest(): Int = admission.availablePermits()

    /**
     * Prepares [call] so cancellation and authorization watchers can be registered before dispatch.
     * Calling [PreparedBoundedCall.abandon] or [PreparedBoundedCall.cancelCall] before [PreparedBoundedCall.start]
     * prevents [call] from ever acquiring an admission permit or starting network I/O.
     */
    fun prepare(
        call: Call,
        deadlineMillis: Long,
        callback: Callback,
    ): PreparedBoundedCall {
        val stateLock = Any()
        var state = STATE_PENDING
        val callbackDelivered = AtomicBoolean(false)
        val permitReleased = AtomicBoolean(false)
        fun releasePermitOnce() {
            if (permitReleased.compareAndSet(false, true)) {
                admission.release()
            }
        }
        return object : PreparedBoundedCall {
            @Suppress("LongMethod", "TooGenericExceptionCaught")
            override fun start() {
                val immediateFailure: IOException? = synchronized(stateLock) {
                    if (state != STATE_PENDING) return
                    when {
                        deadlineMillis <= 0L -> {
                            state = STATE_TERMINATED
                            SocketTimeoutException("HTTP request timed out")
                        }
                        !admission.tryAcquire() -> {
                            state = STATE_TERMINATED
                            IOException("HTTP request admission saturated")
                        }
                        else -> {
                            state = STATE_STARTED
                            null
                        }
                    }
                }
                if (immediateFailure != null) {
                    if (callbackDelivered.compareAndSet(false, true)) {
                        callback.onFailure(call, immediateFailure)
                    }
                    return
                }
                var cancelDeadline: () -> Unit = {}
                try {
                    cancelDeadline = deadlineScheduler(
                        deadlineMillis,
                        Runnable {
                            // Claim delivery before cancel() so synchronous cancel onFailure cannot mask timeout.
                            val wonDelivery = callbackDelivered.compareAndSet(false, true)
                            // Always cancel the underlying call even if response body consumption is in progress.
                            call.cancel()
                            if (wonDelivery) {
                                callback.onFailure(call, SocketTimeoutException("HTTP request timed out"))
                            }
                        },
                    )
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            try {
                                if (callbackDelivered.compareAndSet(false, true)) {
                                    callback.onFailure(call, e)
                                }
                            } finally {
                                cancelDeadline()
                                releasePermitOnce()
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            try {
                                if (callbackDelivered.compareAndSet(false, true)) {
                                    // Keep deadline active until callback.onResponse finishes reading the body.
                                    callback.onResponse(call, response)
                                } else {
                                    response.close()
                                }
                            } finally {
                                cancelDeadline()
                                releasePermitOnce()
                            }
                        }
                    })
                } catch (error: Throwable) {
                    cancelDeadline()
                    releasePermitOnce()
                    throw error
                }
            }

            override fun abandon() {
                synchronized(stateLock) {
                    if (state == STATE_PENDING) {
                        state = STATE_TERMINATED
                    }
                }
                callbackDelivered.set(true)
                call.cancel()
            }

            override fun cancelCall(reason: IOException) {
                synchronized(stateLock) {
                    if (state == STATE_PENDING) {
                        state = STATE_TERMINATED
                    }
                }
                val wonDelivery = callbackDelivered.compareAndSet(false, true)
                call.cancel()
                if (wonDelivery) {
                    callback.onFailure(call, reason)
                }
            }
        }
    }

    /**
     * Enqueues [call] under an explicit admission cap (covering both running and queued calls)
     * and enforces an end-to-end deadline spanning queue wait, headers, and response body consumption.
     * Admission permits are released only when the underlying OkHttp call actually retires.
     */
    fun enqueueWithDeadline(
        call: Call,
        deadlineMillis: Long,
        callback: Callback,
    ): BoundedCallHandle = prepare(call, deadlineMillis, callback).apply { start() }

    private companion object {
        const val STATE_PENDING = 0
        const val STATE_STARTED = 1
        const val STATE_TERMINATED = 2
    }
}

internal object BoundedPublicDns {
    const val DEFAULT_DNS_TIMEOUT_MILLIS = 5_000L
    private const val MAX_DNS_THREADS = 4
    private const val MAX_HTTP_THREADS = 32
    private const val LANE_MAX_RUNNING = 8
    private const val LANE_MAX_PER_HOST = 4
    private const val LANE_MAX_ADMITTED = 12
    private const val THREAD_KEEP_ALIVE_SECONDS = 30L
    private val dnsThreadCounter = AtomicInteger(1)
    private val httpThreadCounter = AtomicInteger(1)

    private val DNS_EXECUTOR = ThreadPoolExecutor(
        0,
        MAX_DNS_THREADS,
        THREAD_KEEP_ALIVE_SECONDS,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        { task -> Thread(task, "firmamobile-dns-${dnsThreadCounter.getAndIncrement()}").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    internal val HTTP_EXECUTOR: ThreadPoolExecutor = ThreadPoolExecutor(
        0,
        MAX_HTTP_THREADS,
        THREAD_KEEP_ALIVE_SECONDS,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        { task -> Thread(task, "firmamobile-http-${httpThreadCounter.getAndIncrement()}").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    internal val HTTP_DEADLINE_EXECUTOR: ScheduledThreadPoolExecutor = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "firmamobile-http-deadline").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
    }

    val AFIRMA_SERVLET_LANE: BoundedHttpLane = BoundedHttpLane(
        maxRunning = LANE_MAX_RUNNING,
        maxPerHost = LANE_MAX_PER_HOST,
        maxAdmitted = LANE_MAX_ADMITTED,
    )

    val NATIVE_SIGNING_LANE: BoundedHttpLane = BoundedHttpLane(
        maxRunning = LANE_MAX_RUNNING,
        maxPerHost = LANE_MAX_PER_HOST,
        maxAdmitted = LANE_MAX_ADMITTED,
    )

    val DOCUMENT_DOWNLOAD_LANE: BoundedHttpLane = BoundedHttpLane(
        maxRunning = LANE_MAX_RUNNING,
        maxPerHost = LANE_MAX_PER_HOST,
        maxAdmitted = LANE_MAX_ADMITTED,
    )

    val SHARED_EPHEMERAL_CONNECTION_POOL: ConnectionPool = ConnectionPool(0, 1, TimeUnit.MILLISECONDS)

    @Suppress("SwallowedException")
    fun resolveWithDeadline(
        host: String,
        timeoutMillis: Long = DEFAULT_DNS_TIMEOUT_MILLIS,
        cancellation: ProfileHttpCancellation? = null,
        resolver: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    ): List<InetAddress> {
        if (timeoutMillis <= 0L) failDns("DNS lookup timed out")
        val future = try {
            DNS_EXECUTOR.submit(Callable { resolver(host) })
        } catch (error: RejectedExecutionException) {
            failDns("DNS resolver busy", error)
        }
        val registration = cancellation?.register { future.cancel(true) }
        return try {
            future.get(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (error: TimeoutException) {
            future.cancel(true)
            failDns("DNS lookup timed out", error)
        } catch (error: CancellationException) {
            failDns("DNS lookup cancelled", error)
        } catch (error: ExecutionException) {
            val cause = error.cause
            if (cause is UnknownHostException) throw cause else failDns("DNS lookup failed", cause ?: error)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            future.cancel(true)
            failDns("DNS lookup interrupted", error)
        } finally {
            registration?.close()
        }
    }

    private fun failDns(message: String, cause: Throwable? = null): Nothing {
        val error = UnknownHostException(message)
        if (cause != null) error.initCause(cause)
        throw error
    }

    internal fun orderIpv4First(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.size <= 1) return addresses
        val (ipv4, other) = addresses.partition { it is Inet4Address }
        return if (ipv4.isEmpty() || other.isEmpty()) addresses else ipv4 + other
    }

    fun publicDns(
        failureMessage: String,
        timeoutMillis: Long = DEFAULT_DNS_TIMEOUT_MILLIS,
        resolver: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    ): Dns = Dns { hostname ->
        val addresses = resolveWithDeadline(hostname, timeoutMillis = timeoutMillis, resolver = resolver)
        if (addresses.isEmpty() || addresses.any { !PublicIpAddressPolicy.isPublicRoutable(it) }) {
            throw UnknownHostException(failureMessage)
        }
        orderIpv4First(addresses)
    }
}
