package app.flick.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import de.faserf.updater.AutoUpdatePolicy
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateWorker

class FlickApplication : Application(), ImageLoaderFactory {
    val runtime: FlickRuntime by lazy { FlickRuntime(this) }
    val ecosystem: FaserfEcosystemHost by lazy { FaserfEcosystemHost(this) }

    override fun onCreate() {
        super.onCreate()
        ecosystem.ambilight = app.flick.tv.ambilight.AmbilightController(
            context = this,
            ecosystemStore = ecosystem.configStore,
            tuningStore = ecosystem.tuning,
        )
        ecosystem.startBridge()
        UpdateWorker.schedule(
            context = this,
            ownerRepo = "FaserF/smarthome-launcher",
            channel = UpdateChannel.STABLE,
            policy = AutoUpdatePolicy.AUTO_INSTALL,
            wifiOnly = true,
            flavor = if (BuildConfig.FULL_FLEET) "fullfleet" else null,
        )
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .allowRgb565(true)
        .crossfade(false)
        .bitmapFactoryMaxParallelism(2)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.12)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(32L * 1024L * 1024L)
                .build()
        }
        .build()
}
