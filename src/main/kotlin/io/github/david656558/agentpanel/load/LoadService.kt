package io.github.david656558.agentpanel.load

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

fun interface LoadListener {
    /** Called on a background thread after [LoadService.latest] has changed. */
    fun loadChanged()

    companion object {
        @Topic.AppLevel
        val TOPIC = Topic(LoadListener::class.java, Topic.BroadcastDirection.NONE)
    }
}

/** Measures the load of the computer every two seconds, but only while somebody can see it. */
@Service(Service.Level.APP)
class LoadService : Disposable {
    /** Null until something has been measured. */
    @Volatile
    var latest: ComputerLoad? = null
        private set

    private val processor = ProcessorSensor()
    private val graphics = GpuSensor()
    private val viewers = CopyOnWriteArrayList<() -> Boolean>()
    private val ticker = AppExecutorUtil.getAppScheduledExecutorService()
        .scheduleWithFixedDelay(::measure, 0, SECONDS, TimeUnit.SECONDS)

    /** What the user wants to see of the last measurement. */
    val parts: List<LoadPart> get() = latest?.parts().orEmpty()

    /** Goes on until [viewer] is disposed. [isVisible] is asked before each measurement, on any thread. */
    fun watch(viewer: Disposable, isVisible: () -> Boolean) {
        viewers.add(isVisible)
        Disposer.register(viewer) { viewers.remove(isVisible) }
    }

    private fun measure() {
        val wanted = ClaudeSettings.getInstance().state
        if (!wanted.showCpu && !wanted.showGpu && !wanted.showMemory || viewers.none { it() }) return
        try {
            latest = ComputerLoad(
                if (wanted.showCpu) processor.read() else null,
                Runtime.getRuntime().availableProcessors(),
                if (wanted.showMemory) MemorySensor.read() else null,
                if (wanted.showGpu) graphics.read() else null,
            )
        } catch (e: RuntimeException) {
            // Without this the ticker would stop for good.
            LOG.error("The load of the computer cannot be measured", e)
            return
        }
        val application = ApplicationManager.getApplication()
        if (!application.isDisposed) application.messageBus.syncPublisher(LoadListener.TOPIC).loadChanged()
    }

    override fun dispose() {
        ticker.cancel(false)
    }

    companion object {
        private val LOG = logger<LoadService>()
        private const val SECONDS = 2L

        fun getInstance(): LoadService = service()
    }
}
