package app.flick.tv.homeassistant

import android.content.Context
import app.flick.tv.platform.closeAsync
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.*
import org.json.JSONObject

/** Selected Home Assistant controls with live state updates and private credentials. */
class HomeAssistantRepository(context: Context, scope: CoroutineScope) {
    private val worker = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.IO)
    private val store = HaCredentialStore(context.applicationContext)
    private val client = FaserfHttpPool.client(
        connectTimeoutMs = 1500L,
        readTimeoutMs = 2500L,
        writeTimeoutMs = 2500L,
        callTimeoutMs = 4000L,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
    )
    private val eventsClient = FaserfHttpPool.client(
        connectTimeoutMs = 1500L,
        readTimeoutMs = 0L,
        writeTimeoutMs = 2500L,
        callTimeoutMs = 0L,
        pingIntervalMs = 20_000L,
        followRedirects = false,
        followSslRedirects = false,
        retryOnConnectionFailure = false,
    )
    private val transport = HaTransport(client)
    private val initialized = CompletableDeferred<Unit>()
    private val settingsLock = Mutex()
    private val reads = Semaphore(4)
    private val actionLocks = ConcurrentHashMap<String, Mutex>()
    private val actions = ConcurrentHashMap<Job, String>()
    private val versions = ConcurrentHashMap<String, AtomicLong>()
    private val generation = AtomicLong()
    private val observations = MutableSharedFlow<HaControl>(extraBufferCapacity = 32)
    private val mutableConfiguration = MutableStateFlow(HaConfiguration())
    private val mutableControls = MutableStateFlow<List<HaControl>>(emptyList())
    private val mutableConnectionState = MutableStateFlow(HaConnectionState.Unknown)
    private val mutableCredentialRevision = MutableStateFlow(0L)
    private var health = HaConnectionHealth()
    private val displayMonitor = HaDisplayPowerMonitor()
    private val mutableDisplayPower = MutableStateFlow(HaDisplayPower.Disabled)
    val displayPower: StateFlow<HaDisplayPower> = mutableDisplayPower.asStateFlow()
    private val mutableDisplayPowerInterruptions = MutableStateFlow(0L)
    /** Durable across rapid Off→On events; StateFlow conflation must not lose a session boundary. */
    val displayPowerInterruptions: StateFlow<Long> = mutableDisplayPowerInterruptions.asStateFlow()
    val connectionState: StateFlow<HaConnectionState> = mutableConnectionState.asStateFlow()
    val credentialRevision: StateFlow<Long> = mutableCredentialRevision.asStateFlow()
    val configuration: StateFlow<HaConfiguration> = mutableConfiguration.asStateFlow()
    val controls: StateFlow<List<HaControl>> = mutableControls.asStateFlow()
    @Volatile private var credentials: HaCredentials? = null
    @Volatile private var closed = false
    @Volatile private var paused = false
    private var session: Job? = null
    private var stream: HaEventStream? = null

    init {
        worker.launch {
            try {
                credentials = store.credentials()
                val selected = store.controls()
                mutableConfiguration.value = HaConfiguration(store.url(), credentials != null, selected, store.displayPowerEntity())
                mutableControls.value = selected.map(::haInitialControl)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                FaserfLogger.w(TAG, "Failed restoring Home Assistant credentials", error)
                credentials = null; mutableConfiguration.value = HaConfiguration(); mutableControls.value = emptyList()
            } finally { initialized.complete(Unit) }
            restartSession()
        }
    }

    suspend fun configure(url: String, token: String) = withContext(Dispatchers.IO) {
        ready()
        settingsLock.withLock {
            if (url.isBlank() && token.isBlank()) {
                store.clear()
                synchronized(this@HomeAssistantRepository) {
                    actions.keys.forEach { it.cancel() }; credentials = null; generation.incrementAndGet()
                    mutableConfiguration.value = HaConfiguration(); mutableControls.value = emptyList()
                    mutableConnectionState.value = HaConnectionState.NotConfigured; mutableCredentialRevision.value++
                }
                restartSession(); return@withLock
            }
            val address = HaPolicy.canonicalUrl(url)
            val secret = token.trim().ifEmpty { credentials?.takeIf { it.url == address }?.token.orEmpty() }
            if (!HaPolicy.validToken(secret)) throw HaException("Enter a Home Assistant access token")
            val replacement = HaCredentials(address, secret)
            validateHaApiEndpoint(transport, replacement)
            val selected = if (configuration.value.url == address) configuration.value.controls else emptyList()
            val displayEntity = configuration.value.displayPowerEntity.takeIf { configuration.value.url == address }
            try { store.save(replacement, selected, displayEntity) } catch (error: Exception) {
                FaserfLogger.w(TAG, "Failed saving Home Assistant sign-in", error)
                throw HaException("Home Assistant sign-in could not be saved")
            }
            synchronized(this@HomeAssistantRepository) {
                actions.keys.forEach { it.cancel() }; credentials = replacement; generation.incrementAndGet()
                mutableConfiguration.value = HaConfiguration(address, true, selected, displayEntity)
                mutableControls.value = selected.map(::haInitialControl); mutableCredentialRevision.value++
            }
            restartSession(authenticatedHttp = true)
        }
    }

    suspend fun discover(): List<HaEntity> = discoverInternal(HaPolicy::domain) { true }

    suspend fun discoverDisplayPlayers(): List<HaEntity> =
        discoverInternal({ id -> HaDisplayPowerPolicy.entityId(id)?.let { "media_player" } }, HaDisplayPowerPolicy::isTelevision)

    private suspend fun discoverInternal(domainFor: (String) -> String?, include: (JSONObject) -> Boolean): List<HaEntity> =
        withContext(Dispatchers.IO) {
            ready()
            val (connection, epoch) = snapshot()
            val items = discoverHaEntities(transport, connection, domainFor, include) { ok, rej -> reportHttp(epoch, ok, rej) }
            if (epoch != generation.get()) throw HaException("Home Assistant changed; refresh the entity list")
            items
        }

    suspend fun setControlEnabled(control: HaControlSpec, enabled: Boolean) {
        ready()
        settingsLock.withLock {
            withContext(Dispatchers.IO) {
                val connection = requireCredentials()
                val current = configuration.value
                val selected = changeControlSelection(current.controls, control, enabled)
                if (selected == current.controls) return@withContext
                try { store.saveControls(selected) } catch (error: Exception) {
                    FaserfLogger.w(TAG, "Failed saving Home Assistant controls", error)
                    throw HaException("The controls could not be saved")
                }
                val updated = current.copy(controls = selected)
                val restart = current.observedEntityIds.isEmpty() != updated.observedEntityIds.isEmpty()
                synchronized(this@HomeAssistantRepository) {
                    if (!enabled) actions.forEach { (job, entityId) -> if (entityId == control.entityId) job.cancel() }
                    advance(control.entityId); if (restart) generation.incrementAndGet()
                    val previous = controls.value.associateBy { it.id }
                    mutableConfiguration.value = updated
                    mutableControls.value = selected.map { spec -> previous[spec.entityId] ?: haInitialControl(spec) }
                }
                if (restart) restartSession(keepHttp = true)
                else if (enabled) worker.launch { reads.withPermit { readOne(connection, selected.first { it.entityId == control.entityId }, generation.get()) } }
            }
        }
    }

    suspend fun saveDisplayPowerEntity(value: HaControlSpec?) = withContext(Dispatchers.IO) {
        ready()
        val selected = HaDisplayPowerPolicy.selection(value)
        settingsLock.withLock {
            requireCredentials()
            if (selected == configuration.value.displayPowerEntity) return@withContext
            try { store.saveDisplayPowerEntity(selected) } catch (error: Exception) {
                FaserfLogger.w(TAG, "Failed saving display power entity", error)
                throw HaException("The physical TV selection could not be saved")
            }
            synchronized(this@HomeAssistantRepository) {
                actions.keys.forEach { it.cancel() }; generation.incrementAndGet()
                mutableConfiguration.value = configuration.value.copy(displayPowerEntity = selected)
                mutableControls.update { list -> list.map { it.copy(pending = false, requestedOn = null) } }
            }
            restartSession(keepHttp = true)
        }
    }

    suspend fun retry() = withContext(Dispatchers.IO) {
        ready()
        settingsLock.withLock {
            synchronized(this@HomeAssistantRepository) {
                if (credentials == null) return@withLock
                actions.keys.forEach { it.cancel() }; generation.incrementAndGet()
                mutableControls.update { list -> list.map { it.copy(pending = false, requestedOn = null) } }
            }
            restartSession()
        }
    }

    internal suspend fun cameraStream(camera: String): String {
        ready(); val (connection, epoch) = snapshot()
        return requestCameraStream(client, connection, camera).also { if (epoch != generation.get()) throw HaException("Home Assistant changed") }
    }

    internal suspend fun cameraWebRtc(camera: String, play: suspend (CameraWebRtcSignaling) -> Unit) {
        ready(); val (connection, epoch) = snapshot()
        withCameraWebRtc(eventsClient, connection, camera) { signaling ->
            if (epoch != generation.get()) throw HaException("Home Assistant changed"); play(signaling)
        }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        ready()
        val (connection, epoch) = synchronized(this@HomeAssistantRepository) { credentials?.let { it to generation.get() } } ?: return@withContext
        coroutineScope { configuration.value.controls.map { spec -> async { reads.withPermit { readOne(connection, spec, epoch) } } }.awaitAll() }
        Unit
    }

    suspend fun setPower(id: String, on: Boolean) = runEntityAction(id, powerTarget = on) { connection, spec, epoch ->
        val domain = HaPolicy.domain(id) ?: throw HaException("Invalid entity ID: $id")
        if (domain !in HaPolicy.powerDomains) throw HaException("This control does not support switching")
        advance(id)
        withTimeout(6500) {
            HaCommandConfirmation.await(
                reported = observations,
                matches = { it.id == id && HaPolicy.confirms(it.state, on) },
                send = { sendHaServiceRequest(transport, connection, domain, if (on) "turn_on" else "turn_off", id); reportHttp(epoch, true) },
                readConfirmed = {
                    readOne(connection, spec, epoch)
                    val actual = controls.value.firstOrNull { it.id == id }
                    actual?.error == null && HaPolicy.confirms(actual?.state, on)
                },
            )
        }
    }

    suspend fun runScene(id: String) = runEntityAction(id, powerTarget = null) { connection, _, epoch ->
        val domain = HaPolicy.domain(id) ?: throw HaException("Invalid entity ID: $id")
        if (domain !in HaPolicy.actionDomains) throw HaException("This control is not a scene or script")
        sendHaServiceRequest(transport, connection, domain, "turn_on", id)
        reportHttp(epoch, available = true)
    }

    private suspend fun runEntityAction(id: String, powerTarget: Boolean?, block: suspend (HaCredentials, HaControlSpec, Long) -> Unit) = coroutineScope {
        val job = currentCoroutineContext().job
        actions[job] = id
        try {
            ready()
            actionLocks.getOrPut(id) { Mutex() }.withLock {
                val spec = configuration.value.controls.firstOrNull { it.entityId == id } ?: throw HaException("This control is not selected")
                val (connection, epoch) = snapshot()
                pending(id, true, epoch = epoch, targetOn = powerTarget)
                try { block(connection, spec, epoch); pending(id, false, epoch = epoch) }
                catch (_: TimeoutCancellationException) { pending(id, false, "The new state was not confirmed", epoch); throw HaException("The new state was not confirmed") }
                catch (cancelled: CancellationException) { pending(id, false, if (closed || powerTarget == null) null else "The new state was not confirmed", epoch); throw cancelled }
                catch (error: Exception) {
                    if ((error as? HaException)?.authenticationRejected == true) reportHttp(epoch, false, true)
                    val msg = haErrorMessage(error); pending(id, false, msg, epoch); throw HaException(msg)
                }
            }
        } finally { actions.remove(job) }
    }

    private suspend fun readOne(connection: HaCredentials, spec: HaControlSpec, epoch: Long) {
        versions.getOrPut(spec.entityId) { AtomicLong() }
        readHaControlOnce(
            transport, connection, spec, versions,
            onHttpResult = { ok, rej -> reportHttp(epoch, ok, rej) },
            onObserved = { state, ver -> observed(spec.entityId, state, epoch, ver) },
            onError = { msg, ver ->
                synchronized(this@HomeAssistantRepository) {
                    if (generation.get() == epoch && ver == versions[spec.entityId]?.get()) {
                        mutableControls.update { list -> list.map { if (it.id == spec.entityId) it.copy(error = msg) else it } }
                    }
                }
            },
        )
    }

    @Synchronized
    private fun observed(id: String, value: JSONObject?, epoch: Long, expectedVersion: Long? = null) {
        if (closed || generation.get() != epoch) return
        if (id == configuration.value.displayPowerEntity?.entityId && expectedVersion == null) {
            displayMonitor.observe(id, value?.optString("state")); publishDisplayPower()
        }
        if (expectedVersion != null && versions[id]?.get() != expectedVersion) return
        val spec = configuration.value.controls.firstOrNull { it.entityId == id } ?: return
        versions.getOrPut(id) { AtomicLong() }.incrementAndGet()
        val next = mapHaStateObservation(spec, controls.value.firstOrNull { it.id == id }, value)
        mutableControls.update { list -> list.map { if (it.id == id) next else it } }
        observations.tryEmit(next)
    }

    @Synchronized private fun advance(id: String) { versions.getOrPut(id) { AtomicLong() }.incrementAndGet() }

    @Synchronized
    private fun restartSession(authenticatedHttp: Boolean = false, keepHttp: Boolean = false) {
        session?.cancel(); stream = null
        displayMonitor.select(configuration.value.displayPowerEntity?.entityId); publishDisplayPower()
        val connection = credentials ?: run { mutableConnectionState.value = HaConnectionState.NotConfigured; return }
        if (closed) { mutableConnectionState.value = HaConnectionState.NotConfigured; return }
        if (paused) return
        val epoch = generation.get()
        health = HaConnectionHealth(httpAvailable = authenticatedHttp || (keepHttp && health.httpAvailable))
        mutableConnectionState.value = health.state
        session = worker.launch {
            val events = if (configuration.value.observedEntityIds.isNotEmpty()) HaEventStream(
                eventsClient, this, connection,
                selected = { configuration.value.observedEntityIds },
                observed = { id, value -> observed(id, value, epoch) },
                ready = { reportEvents(epoch, true); refreshDisplayPower(connection, epoch); refresh() },
                unavailable = { rejected -> reportEvents(epoch, false, rejected) },
            ) else null
            val current = synchronized(this@HomeAssistantRepository) { if (closed || epoch != generation.get()) false else { stream = events; true } }
            if (!current) { events?.close(); return@launch }
            events?.let { launch { it.run() } }
            if (!health.httpAvailable) checkConnection(connection, epoch)
            if (connectionState.value == HaConnectionState.Connected) refresh()
            while (isActive) {
                delay(15_000)
                if (events?.connected == true) continue
                checkConnection(connection, epoch)
                if (connectionState.value == HaConnectionState.Connected) refresh()
            }
        }
    }

    private suspend fun refreshDisplayPower(connection: HaCredentials, epoch: Long) {
        val sel = synchronized(this@HomeAssistantRepository) {
            if (closed || epoch != generation.get()) null
            else configuration.value.displayPowerEntity?.let { s -> displayMonitor.snapshotRevision()?.let { s.entityId to it } }
        } ?: return
        try {
            val response = fetchHaEntityStateJson(transport, connection, sel.first)
            synchronized(this@HomeAssistantRepository) {
                if (!closed && epoch == generation.get()) { displayMonitor.observe(sel.first, response.optString("state"), sel.second); publishDisplayPower() }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if ((error as? HaException)?.authenticationRejected == true) reportHttp(epoch, false, true)
            FaserfLogger.d(TAG, "Display power refresh skipped: ${haErrorMessage(error)}")
        }
    }

    private suspend fun checkConnection(connection: HaCredentials, epoch: Long) {
        try { validateHaApiEndpoint(transport, connection); reportHttp(epoch, true) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { reportHttp(epoch, false, (error as? HaException)?.authenticationRejected == true) }
    }

    @Synchronized private fun reportHttp(epoch: Long, available: Boolean, rejected: Boolean = false) {
        if (closed || epoch != generation.get()) return
        health = health.httpResult(available, rejected)
        if (rejected) { displayMonitor.connection(false); publishDisplayPower() }
        mutableConnectionState.value = health.state
    }

    @Synchronized private fun reportEvents(epoch: Long, available: Boolean, rejected: Boolean = false) {
        if (closed || epoch != generation.get()) return
        health = health.eventsResult(available, rejected)
        displayMonitor.connection(available); publishDisplayPower(); mutableConnectionState.value = health.state
    }

    private fun publishDisplayPower() { mutableDisplayPower.value = displayMonitor.state; mutableDisplayPowerInterruptions.value = displayMonitor.interruptions }

    @Synchronized private fun pending(id: String, value: Boolean, error: String? = null, epoch: Long? = null, targetOn: Boolean? = null) {
        if (closed || (epoch != null && epoch != generation.get())) return
        mutableControls.update { list -> list.map { if (it.id == id) it.withRequest(value, targetOn, error) else it } }
    }

    private fun requireCredentials() = credentials ?: throw HaException("Connect Home Assistant first")
    @Synchronized private fun snapshot() = requireCredentials() to generation.get()
    private suspend fun ready() { if (closed) throw HaException("Home Assistant is closed"); initialized.await(); if (closed) throw HaException("Home Assistant is closed") }

    @Synchronized fun pause() {
        if (closed || paused) return
        paused = true
        session?.cancel()
        session = null
        stream?.close()
        stream = null
    }

    @Synchronized fun resume() {
        if (closed || !paused) return
        paused = false
        restartSession(keepHttp = true)
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true; initialized.complete(Unit); credentials = null; generation.incrementAndGet()
        mutableConnectionState.value = HaConnectionState.NotConfigured
        mutableControls.update { list -> list.map { it.copy(pending = false, requestedOn = null) } }
        displayMonitor.connection(false); publishDisplayPower()
        client.closeAsync { actions.keys.forEach { it.cancel() }; session?.cancel(); stream?.close(); worker.cancel() }
    }

    companion object { private const val TAG = "HomeAssistantRepo" }
}
