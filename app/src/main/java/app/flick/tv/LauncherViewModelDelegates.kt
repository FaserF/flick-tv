// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.net.Uri
import app.flick.tv.home.HomeState
import app.flick.tv.homeassistant.HaControlSpec
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileSecurity
import app.flick.tv.settings.LauncherSettings
import app.flick.tv.themes.ThemeCatalog
import app.flick.tv.themes.ThemeDefinition
import app.flick.tv.themes.ThemeDocuments
import app.flick.tv.wallpaper.WallpaperRepository
import app.flick.tv.wallpaper.WallpaperSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Extracted coroutine/task and privileged-mutation helpers keeping [LauncherViewModel]
 * compact and cohesive while preserving exact locking and cancellation semantics.
 */
internal class LauncherViewModelDelegates(
    private val scope: CoroutineScope,
    private val runtime: FlickRuntime,
    private val mutable: MutableStateFlow<HomeState>,
    private val wallpapers: WallpaperRepository,
    private val themeDocuments: ThemeDocuments,
) {
    private val store get() = runtime.store
    private val profileLock get() = runtime.profileLock
    private val privilegedJobs get() = runtime.privilegedJobs

    fun adult(): Boolean = runtime.canManage()

    fun message(value: String) {
        mutable.update { it.copy(message = value) }
    }

    fun task(start: CoroutineStart = CoroutineStart.DEFAULT, block: suspend () -> Unit): Job =
        scope.launch(start = start) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message(error.message?.take(160) ?: "This action could not be completed")
            }
        }

    fun privilegedTask(block: suspend () -> Unit): Job? {
        if (!adult() || runtime.switchingProfile) return null
        val job = task(start = CoroutineStart.LAZY) {
            check(adult() && !runtime.switchingProfile) { "Choose an adult profile first" }
            block()
        }
        privilegedJobs.add(job)
        job.invokeOnCompletion { privilegedJobs.remove(job) }
        job.start()
        return job
    }

    fun haTask(block: suspend () -> Unit) {
        if (mutable.value.haBusy) return
        privilegedTask {
            mutable.update { it.copy(haBusy = true) }
            try {
                block()
            } finally {
                mutable.update { it.copy(haBusy = false) }
            }
        }
    }

    fun editSettings(transform: (LauncherSettings) -> LauncherSettings) = privilegedTask {
        profileLock.withLock {
            store.update { current ->
                check(adult()) { "Choose an adult profile first" }
                transform(current)
            }
        }
    }

    fun saveWallpaperSettings(
        before: WallpaperSettings,
        settings: WallpaperSettings,
        onComplete: (Result<Unit>) -> Unit,
    ) {
        val completed = AtomicBoolean()
        fun complete(result: Result<Unit>) {
            if (!completed.compareAndSet(false, true)) return
            result.onFailure { message(it.message?.take(160) ?: "Wallpaper settings could not be saved") }
            onComplete(result)
        }
        val job = scope.launch(Dispatchers.Main.immediate) {
            val owner = currentCoroutineContext().job
            privilegedJobs.add(owner)
            val result = try {
                check(adult() && !runtime.switchingProfile) { "Choose an adult profile first" }
                wallpapers.saveChanges(before, settings)
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                privilegedJobs.remove(owner)
            }
            complete(result)
        }
        job.invokeOnCompletion { failure ->
            if (failure != null) {
                complete(Result.failure(IllegalStateException("Saving was interrupted. Check your photo selection.")))
            }
        }
    }

    fun setHomeControl(control: HaControlSpec, enabled: Boolean, onComplete: (Result<Unit>) -> Unit) {
        scope.launch(Dispatchers.Main.immediate) {
            if (!adult() || runtime.switchingProfile) {
                onComplete(Result.failure(IllegalStateException("Choose an adult profile first")))
                return@launch
            }
            if (mutable.value.haBusy) {
                onComplete(Result.failure(IllegalStateException("Wait for the current Home Assistant action to finish")))
                return@launch
            }
            val job = currentCoroutineContext().job
            privilegedJobs.add(job)
            val result = try {
                runtime.homeAssistant.setControlEnabled(control, enabled)
                mutable.update { it.copy(haConfiguration = runtime.homeAssistant.configuration.value) }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                onComplete(Result.failure(IllegalStateException("Saving was interrupted. Check your selected controls.")))
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                privilegedJobs.remove(job)
            }
            onComplete(result)
        }
    }

    fun profileEdit(onComplete: (Result<Unit>) -> Unit, edit: suspend (LauncherSettings) -> LauncherSettings) {
        val job = privilegedTask {
            val owner = currentCoroutineContext().job
            val generation = runtime.profileSession.state.value.generation
            runtime.switchingProfile = true
            val result = try {
                privilegedJobs.toList().filterNot { it === owner }.forEach { it.cancelAndJoin() }
                profileLock.withLock {
                    check(adult()) { "Choose an adult profile first" }
                    val updated = edit(store.state.value)
                    currentCoroutineContext().ensureActive()
                    check(adult() && generation == runtime.profileSession.state.value.generation) { "Choose an adult profile first" }
                    store.save(updated)
                    check(runtime.profileSession.renewAfterEdit(store.state.value, generation)) { "Choose a profile again" }
                }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                onComplete(Result.failure(IllegalStateException("Saving was cancelled. Try again.")))
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                privilegedJobs.remove(owner)
                runtime.switchingProfile = false
                runtime.reconcileProfileSession()
            }
            onComplete(result)
        }
        if (job == null) onComplete(Result.failure(IllegalStateException("Choose an adult profile first")))
    }

    suspend fun buildSavedProfileSettings(settings: LauncherSettings, profile: Profile, pin: String): LauncherSettings {
        val previous = settings.profiles.firstOrNull { it.id == profile.id }
        val candidate = profile.copy(
            pinSalt = previous?.pinSalt,
            pinHash = previous?.pinHash,
            allowedApps = previous?.allowedApps ?: profile.allowedApps,
            avatar = if (previous != null) previous.avatar else profile.avatar,
            wallpaperUri = if (previous != null) previous.wallpaperUri else profile.wallpaperUri,
            appOrder = previous?.appOrder ?: profile.appOrder,
        )
        val protected = if (!candidate.child && pin.isNotEmpty()) {
            withContext(Dispatchers.Default) { ProfileSecurity.protect(candidate, pin) }
        } else candidate
        val people = if (previous == null) settings.profiles + protected
        else settings.profiles.map { if (it.id == profile.id) protected else it }
        require(people.any { !it.child }) { "Keep at least one adult profile" }
        return settings.copy(profiles = people)
    }

    fun importTheme(uri: Uri) {
        privilegedTask {
            val theme = themeDocuments.read(uri)
            profileLock.withLock {
                store.update {
                    check(adult()) { "Choose an adult profile first" }
                    it.copy(appearance = ThemeCatalog.addImported(it.appearance, theme))
                }
            }
            message("Theme imported")
        }
    }

    fun exportTheme(theme: ThemeDefinition, uri: Uri) {
        privilegedTask {
            themeDocuments.write(theme, uri)
            message("Theme saved")
        }
    }
}
