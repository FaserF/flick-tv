package app.flick.tv.settings

import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileStartup
import app.flick.tv.weather.WeatherLocation
import app.flick.tv.themes.AppearanceSettings

enum class NavigationSound { Soft, System, Off }

data class LauncherSettings(
    val largeText: Boolean = false, val compactTiles: Boolean = true,
    val showHomeAssistant: Boolean = true, val showSettings: Boolean = true, val showWallpaper: Boolean = true,
    val showWeather: Boolean = true, val clock24: Boolean = true, val showContinue: Boolean = true,
    val navigationSound: NavigationSound = NavigationSound.Off,
    val weatherLocation: WeatherLocation? = null,
    val favorites: List<String>? = null, val removedContinue: Set<String> = emptySet(),
    val profiles: List<Profile> = listOf(Profile("home", "Home")), val activeProfileId: String = "home",
    val profileStartup: ProfileStartup? = null,
    val appearance: AppearanceSettings = AppearanceSettings(),
)
