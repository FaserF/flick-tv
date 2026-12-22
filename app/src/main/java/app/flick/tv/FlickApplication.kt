package app.flick.tv

import android.app.Application

class FlickApplication : Application() {
    val runtime: FlickRuntime by lazy { FlickRuntime(this) }
    val ecosystem: FaserfEcosystemHost by lazy { FaserfEcosystemHost(this) }

    override fun onCreate() {
        super.onCreate()
        ecosystem.startBridge()
    }
}
