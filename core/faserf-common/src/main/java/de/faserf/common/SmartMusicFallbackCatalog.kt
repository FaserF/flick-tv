package de.faserf.common

import java.util.Locale

internal object SmartMusicFallbackCatalog {
    fun build(hourOfDay: Int, mood: String = ""): SmartMusicDiscovery {
        val windowMood = SmartMusicRecommendationEngine.moodForHour(hourOfDay)
        val primaryMood = mood.trim().ifBlank { windowMood }
        val moodTracks = when (windowMood) {
            "Morning Focus" -> listOf(
                track("mf1", "Weightless", "Marconi Union", "Weightless", "Ambient opener for calm morning focus", primaryMood),
                track("mf2", "Avril 14th", "Aphex Twin", "Drukqs", "Gentle piano motif to ease into the day", primaryMood),
                track("mf3", "Experience", "Ludovico Einaudi", "In a Time Lapse", "Rising strings for deep work momentum", primaryMood),
                track("mf4", "Kiara", "Bonobo", "Black Sands", "Crisp downtempo pulse for bright mornings", primaryMood),
            )
            "Afternoon Flow" -> listOf(
                track("af1", "Midnight City", "M83", "Hurry Up, We're Dreaming", "High-energy synth hook for afternoon drive", primaryMood),
                track("af2", "Genesis", "Grimes", "Visions", "Upbeat dream-pop tempo keeps flow steady", primaryMood),
                track("af3", "Tadow", "Masego & FKJ", "Lady Lady", "Groovy live instrumentation for easy rhythm", primaryMood),
                track("af4", "Losing It", "Fisher", "Losing It", "Punchy house drop for midday energy", primaryMood),
            )
            "Evening Chill" -> listOf(
                track("ec1", "Sunset Lover", "Petit Biscuit", "Presence", "Warm guitar chops tuned for golden hour", primaryMood),
                track("ec2", "Teardrop", "Massive Attack", "Mezzanine", "Hypnotic trip-hop texture to wind down", primaryMood),
                track("ec3", "Holocene", "Bon Iver", "Bon Iver", "Acoustic stillness for quiet evenings", primaryMood),
                track("ec4", "Breathe Me", "Sia", "Colour the Small One", "Reflective vocal ballad as lights dim", primaryMood),
            )
            else -> listOf(
                track("ln1", "Nightcall", "Kavinsky", "OutRun", "Analog synthwave classic for late hours", primaryMood),
                track("ln2", "Resonance", "HOME", "Odyssey", "Nostalgic chillwave glow for night owls", primaryMood),
                track("ln3", "A Real Hero", "College & Electric Youth", "Drive OST", "Slow nocturnal pulse under neon skies", primaryMood),
                track("ln4", "Space Song", "Beach House", "Depression Cherry", "Dreamy organ swell built for midnight", primaryMood),
            )
        }
        val forYouTracks = listOf(
            track("fy1", "Blinding Lights", "The Weeknd", "After Hours", "Top-rated synth-pop favorite across moods", primaryMood),
            track("fy2", "Instant Crush", "Daft Punk", "Random Access Memories", "Melodic vocoder hooks for smart rotation", primaryMood),
            track("fy3", "Redbone", "Childish Gambino", "Awaken, My Love!", "Velvety bassline suited for TV speakers", primaryMood),
            track("fy4", "Everything In Its Right Place", "Radiohead", "Kid A", "Atmospheric staple for immersive listening", primaryMood),
        )
        val spotifyMix = listOf(
            track("sp1", "Time", "Hans Zimmer", "Inception OST", "Spotify Discovery · cinematic tension build", "Discovery"),
            track("sp2", "Flashing Lights", "Kanye West", "Graduation", "Spotify Discovery · wide stereo production", "Discovery"),
            track("sp3", "Electric Feel", "MGMT", "Oracular Spectacular", "Spotify Discovery · buoyant indie groove", "Discovery"),
            track("sp4", "Feel It Still", "Portugal. The Man", "Woodstock", "Spotify Discovery · tight upbeat crossover", "Discovery"),
        )
        val slug = primaryMood.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "mood" }
        val shelves = listOf(
            MusicRecShelf("for_you_ai", "For You · AI Picks", "Curated", forYouTracks),
            MusicRecShelf("spotify_discovery", "Spotify Discovery Mix", "Mix", spotifyMix),
            MusicRecShelf("mood_$slug", primaryMood, "Time of Day", moodTracks),
        )
        return SmartMusicDiscovery(hero = moodTracks.first(), shelves = shelves, source = "fallback")
    }

    private fun track(id: String, title: String, artist: String, album: String, reason: String, mood: String) = MusicRecItem(
        id = id, title = title, artist = artist, album = album, reason = reason, mood = mood, source = "fallback", spotifyQuery = "$artist $title",
    )
}
