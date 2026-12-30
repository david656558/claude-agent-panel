package io.github.david656558.agentpanel.usage

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import io.github.david656558.agentpanel.cli.ClaudeNotFoundException
import io.github.david656558.agentpanel.cli.ClaudeSession
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.io.IOException
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

fun interface UsageListener {
    /** Called on any thread after [UsageService.latest] or [UsageService.failed] has changed. */
    fun usageChanged()

    companion object {
        @Topic.AppLevel
        val TOPIC = Topic(UsageListener::class.java, Topic.BroadcastDirection.NONE)
    }
}

/** The limits of the user's Claude account, shared by all open projects. */
@Service(Service.Level.APP)
class UsageService : Disposable {
    class Usage(val plan: String?, val limits: List<UsageLimit>, val complete: Boolean, val receivedAt: Instant, val signedIn: Boolean = true)

    /** Null until the first answer. */
    @Volatile
    var latest: Usage? = null
        private set

    @Volatile
    var failed = false
        private set

    private var askedAt = Instant.EPOCH
    private var waiting = false

    /** When a claude of our own was last asked for the complete list. */
    private var completeAskedAt = Instant.EPOCH

    /** The limits of single models from the last complete answer, also from before the IDE was restarted. */
    private var ofModels = remembered()

    /** True until claude answers; one that stays silent is given up after a while. */
    val refreshing: Boolean
        get() = synchronized(this) { waiting && Duration.between(askedAt, Instant.now()).seconds < ANSWER_SECONDS }

    private val viewers = CopyOnWriteArrayList<() -> Boolean>()
    private val ticker = AppExecutorUtil.getAppScheduledExecutorService()
        .scheduleWithFixedDelay(::refreshIfOld, TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS)

    /**
     * Keeps the numbers up to date until [viewer] is disposed. [ask] makes the viewer get them from its own claude
     * and pass them to [update]; it returns false when it has none running.
     */
    fun watch(viewer: Disposable, ask: () -> Boolean = { false }) {
        viewers.add(ask)
        Disposer.register(viewer) { viewers.remove(ask) }
        refreshIfOld()
    }

    /** Asks for new numbers now, however old the present ones are. */
    fun refresh() {
        synchronized(this) {
            if (refreshing) return
            askedAt = Instant.now()
            waiting = true
        }
        askPanels()
        askComplete()
    }

    /** Takes the answer of a chat or of our own claude. Only the latter tells that nobody is signed in, see [checkSignIn]. */
    fun update(usage: JsonObject, signedIn: Boolean = true) {
        val now = Instant.now()
        val complete = UsageLimit.isComplete(usage)
        var limits = UsageLimit.parse(usage)
        if (limits.isEmpty() && UsageLimit.hasLimits(usage)) return fail(IOException("The answer has no limits"))
        val askAgain: Boolean
        synchronized(this) {
            askedAt = now
            if (complete) {
                completeAskedAt = now
                remember(limits.filter { it.model != null }, now)
            } else {
                limits = UsageLimit.withModelsOf(ofModels, limits, now)
            }
            limits = UsageLimit.steady(latest?.limits.orEmpty(), limits, now)
            latest = Usage(usage.string("subscription_type"), limits, complete, now, signedIn)
            askAgain = !complete && Duration.between(completeAskedAt, now) >= COMPLETE_EVERY
        }
        publish(failed = false)
        if (askAgain) askComplete()
    }

    /** A chat is not signed in. The user may have done that since it was started, which only a new claude can tell. */
    fun checkSignIn() {
        if (synchronized(this) { Duration.between(completeAskedAt, Instant.now()) >= COMPLETE_EVERY }) askComplete()
    }

    private fun remember(limits: List<UsageLimit>, now: Instant) {
        ofModels = limits
        PropertiesComponent.getInstance().setValue(REMEMBERED, JsonArray().apply { limits.forEach { add(it.toJson(now)) } }.toString())
    }

    private fun remembered(): List<UsageLimit> = try {
        JsonParser.parseString(PropertiesComponent.getInstance().getValue(REMEMBERED, "[]")).asJsonArray.map { UsageLimit.fromJson(it.asJsonObject) }
    } catch (e: RuntimeException) {
        LOG.warn("The remembered limits cannot be read", e)
        emptyList()
    }

    /**
     * Asks claude only when the numbers are older than the user wants, incomplete or from before a reset, when nobody was
     * signed in, or when the last try failed.
     */
    private fun refreshIfOld() {
        if (viewers.isEmpty()) return
        val now = Instant.now()
        val wrong = failed || latest?.let { usage -> !usage.complete || !usage.signedIn || usage.limits.any { it.resetsAt?.isBefore(now) == true } } == true
        val maxAge = Duration.ofMinutes(if (wrong) 1 else ClaudeSettings.getInstance().state.refreshMinutes.toLong())
        synchronized(this) {
            if (Duration.between(askedAt, now) < maxAge) return
            askedAt = now
        }
        if (askPanels()) return
        if (ClaudeSettings.getInstance().state.inStatusBar) askComplete()
        else synchronized(this) { askedAt = Instant.EPOCH } // Nobody can see the numbers now.
    }

    /** Every open panel shows the cost of its own chat, so each one asks. Without them a claude of our own does. */
    private fun askPanels() = viewers.count { it() } > 0

    private fun askComplete() {
        synchronized(this) { completeAskedAt = Instant.now() }
        AppExecutorUtil.getAppExecutorService().execute(::ask)
    }

    /** A claude that has not talked to the model yet nearly always reports every limit. */
    private fun ask() {
        try {
            val session = ClaudeSession(Path.of(System.getProperty("user.home")), ClaudeSession.Options(usageOnly = true), object : ClaudeSession.Listener {
                override fun onMessage(message: JsonObject) = Unit
                override fun onExit(exitCode: Int, errorOutput: String) = Unit
            })
            // The IDE may be closing.
            if (!Disposer.tryRegister(this, session)) return Disposer.dispose(session)
            try {
                val answer = session.usage().get(ANSWER_SECONDS, TimeUnit.SECONDS)
                val signedIn = UsageLimit.hasLimits(answer) || ClaudeSession.isSignedIn(session.initialize().get(ANSWER_SECONDS, TimeUnit.SECONDS))
                synchronized(this) { waiting = false }
                update(answer, signedIn)
            } finally {
                Disposer.dispose(session)
            }
        } catch (_: ClaudeNotFoundException) {
            publish(failed = true)
        } catch (e: ExecutionException) {
            fail(e)
        } catch (e: TimeoutException) {
            fail(e)
        } catch (e: IOException) {
            fail(e)
        }
    }

    fun fail(e: Throwable) {
        LOG.info("claude did not report its usage", e)
        publish(failed = true)
    }

    private fun publish(failed: Boolean) {
        this.failed = failed
        if (failed) synchronized(this) { waiting = false }
        val application = ApplicationManager.getApplication()
        if (!application.isDisposed) application.messageBus.syncPublisher(UsageListener.TOPIC).usageChanged()
    }

    override fun dispose() {
        ticker.cancel(false)
    }

    companion object {
        private val LOG = logger<UsageService>()
        private const val TICK_SECONDS = 15L
        private const val ANSWER_SECONDS = 30L
        private val COMPLETE_EVERY = Duration.ofMinutes(1)
        private const val REMEMBERED = "io.github.david656558.agentpanel.limitsOfModels"

        fun getInstance(): UsageService = service()
    }
}
