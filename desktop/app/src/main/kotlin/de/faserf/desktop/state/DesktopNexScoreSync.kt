// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.nexscore.core.*
import de.faserf.nexscore.decks.DeckLanguage
import de.faserf.nexscore.gamification.*
import de.faserf.nexscore.sudoku.SudokuStats
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal data class PersistedNexScoreExtra(
    val backup: NexScoreBackup,
    val tombstones: List<NexScoreTombstone> = emptyList(),
    val activeSaves: List<NexScoreActiveSave> = emptyList(),
    val favoriteGameIds: Set<String> = emptySet(),
    val sudokuStats: SudokuStats = SudokuStats(),
    val completedCampaignLevels: Set<Int> = emptySet(),
    val gamificationProfiles: Map<String, PlayerGamificationProfile> = emptyMap(),
    val sfxEnabled: Boolean = false,
    val ttsEnabled: Boolean = true,
    val hubLastSyncMs: Long = 0L,
    val hubOptions: NexScoreHubOptions = NexScoreHubOptions(),
)

internal data class HubSyncOutcome(
    val ok: Boolean,
    val message: String,
    val serverTimeMs: Long,
    val players: List<Player>,
    val groups: List<PlayerGroup>,
    val sessions: List<GameSession>,
    val tombstones: List<NexScoreTombstone>,
    val activeSaves: List<NexScoreActiveSave>,
    val sudokuStats: SudokuStats,
    val gamificationProfiles: Map<String, PlayerGamificationProfile>,
)

/** Hub REST sync, options loading, gamification API calls, and extended local JSON codec. */
internal object DesktopNexScoreSync {
    private const val TAG = "DesktopNexScoreSync"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    fun fetchHubOptions(http: OkHttpClient, baseUrl: String, token: String): NexScoreHubOptions? {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return null }
        val req = Request.Builder().url("$clean/api/v1/nexscore/status").get()
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    DesktopLog.w(TAG) { "Hub status returned HTTP ${resp.code}" }
                    return null
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val opt = root.optJSONObject("options") ?: return null
                val lang = if (opt.optString("default_language", "en").equals("de", ignoreCase = true)) {
                    DeckLanguage.DE
                } else {
                    DeckLanguage.EN
                }
                NexScoreHubOptions(
                    adultModeEnabled = opt.optBoolean("adult_mode_enabled", false),
                    defaultLanguage = lang,
                    enableTts = opt.optBoolean("enable_tts", true),
                    enableMultiplayerSync = opt.optBoolean("enable_multiplayer_sync", true),
                    hubWsUrl = opt.optString("hub_ws_url", "").trim(),
                    gamificationEnabled = opt.optBoolean(
                        "gamification_enabled",
                        root.optBoolean("gamification_enabled", true),
                    ),
                )
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to fetch NexScore Hub options" }
            null
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Invalid NexScore Hub status JSON" }
            null
        }
    }

    fun pushDeleteTombstone(
        http: OkHttpClient,
        baseUrl: String,
        token: String,
        collection: String,
        itemId: String,
        updatedAtMs: Long,
    ): Boolean {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return false }
        val url = "$clean/api/v1/nexscore/sync/$collection/$itemId?updated_at_ms=$updatedAtMs"
        val req = Request.Builder().url(url).delete()
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) DesktopLog.w(TAG) { "DELETE $url failed: HTTP ${resp.code}" }
                resp.isSuccessful
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to push delete tombstone for $collection/$itemId" }
            false
        }
    }

    fun syncWithHub(
        http: OkHttpClient,
        baseUrl: String,
        token: String,
        local: DesktopNexScoreState,
        gamEngine: NexScoreGamificationEngine,
    ): HubSyncOutcome {
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isEmpty()) {
            return HubSyncOutcome(false, "Configure Hub URL in Settings", local.hubLastSyncMs, local.players, local.groups, local.sessions, local.tombstones, local.activeSaves, local.sudokuStats, local.gamificationProfiles)
        }
        val nowMs = System.currentTimeMillis()
        val payload = buildSyncPayload(local, nowMs)
        val postReq = Request.Builder().url("$clean/api/v1/nexscore/sync")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        val getReq = Request.Builder().url("$clean/api/v1/nexscore/sync?include_deleted=true").get()
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(postReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return HubSyncOutcome(false, "Sync push failed: HTTP ${resp.code}", local.hubLastSyncMs, local.players, local.groups, local.sessions, local.tombstones, local.activeSaves, local.sudokuStats, local.gamificationProfiles)
                }
            }
            val remoteJson = http.newCall(getReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return HubSyncOutcome(false, "Sync pull failed: HTTP ${resp.code}", local.hubLastSyncMs, local.players, local.groups, local.sessions, local.tombstones, local.activeSaves, local.sudokuStats, local.gamificationProfiles)
                }
                JSONObject(resp.body?.string().orEmpty())
            }
            mergeRemoteSnapshot(remoteJson, local, gamEngine, nowMs)
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Hub sync I/O failure" }
            HubSyncOutcome(false, "Sync offline: ${ex.message}", local.hubLastSyncMs, local.players, local.groups, local.sessions, local.tombstones, local.activeSaves, local.sudokuStats, local.gamificationProfiles)
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Hub sync JSON error" }
            HubSyncOutcome(false, "Sync parse error: ${ex.message}", local.hubLastSyncMs, local.players, local.groups, local.sessions, local.tombstones, local.activeSaves, local.sudokuStats, local.gamificationProfiles)
        }
    }

    fun listHubRooms(http: OkHttpClient, baseUrl: String, token: String): List<String> {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return emptyList() }
        val req = Request.Builder().url("$clean/api/v1/nexscore/rooms").get()
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("rooms") ?: JSONArray()
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("code")?.takeIf(String::isNotBlank) }
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to list Hub rooms" }
            emptyList()
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Invalid Hub rooms response" }
            emptyList()
        }
    }

    fun deleteHubRoom(http: OkHttpClient, baseUrl: String, token: String, code: String): Boolean {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return false }
        val req = Request.Builder().url("$clean/api/v1/nexscore/rooms/$code").delete()
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { it.isSuccessful }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to close Hub room $code" }
            false
        }
    }

    fun postGamificationSessionComplete(http: OkHttpClient, baseUrl: String, token: String, payload: JSONObject): JSONObject? {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return null }
        val req = Request.Builder().url("$clean/api/v1/nexscore/gamification/session-complete")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string().orEmpty())
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Hub gamification session-complete failed" }
            null
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Invalid Hub gamification response" }
            null
        }
    }

    fun patchGamificationPreferences(
        http: OkHttpClient,
        baseUrl: String,
        token: String,
        playerId: String,
        gamificationOptIn: Boolean,
        leaderboardOptIn: Boolean,
    ): Boolean {
        val clean = baseUrl.trim().trimEnd('/').ifEmpty { return false }
        val body = JSONObject().put("gamification_opted_in", gamificationOptIn).put("leaderboard_opted_in", leaderboardOptIn)
        val req = Request.Builder().url("$clean/api/v1/nexscore/gamification/preferences/$playerId")
            .patch(body.toString().toRequestBody(JSON_MEDIA))
            .apply { token.takeIf(String::isNotBlank)?.let { addHeader("Authorization", "Bearer $it") } }.build()
        return try {
            http.newCall(req).execute().use { it.isSuccessful }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Hub gamification preferences PATCH failed" }
            false
        }
    }

    private fun buildSyncPayload(state: DesktopNexScoreState, nowMs: Long): JSONObject {
        val playersArr = JSONArray()
        state.players.forEach { p ->
            playersArr.put(JSONObject().put("id", p.id).put("name", p.name).put("avatarColor", p.avatarColor).put("emoji", p.emoji ?: JSONObject.NULL).put("deleted", p.isDeleted).put("updated_at_ms", nowMs))
        }
        state.tombstones.filter { it.collection == "players" }.forEach { t ->
            playersArr.put(JSONObject().put("id", t.id).put("deleted", true).put("updated_at_ms", t.deletedAtMs))
        }
        val groupsArr = JSONArray()
        state.groups.forEach { g -> groupsArr.put(JSONObject().put("id", g.id).put("name", g.name).put("playerIds", JSONArray(g.playerIds)).put("updated_at_ms", nowMs)) }
        state.tombstones.filter { it.collection == "groups" }.forEach { t ->
            groupsArr.put(JSONObject().put("id", t.id).put("deleted", true).put("updated_at_ms", t.deletedAtMs))
        }
        val sessionsArr = JSONArray()
        state.sessions.forEach { s ->
            sessionsArr.put(
                JSONObject().put("id", s.id).put("gameType", s.gameType).put("startTimeIso", s.startTimeIso)
                    .put("endTimeIso", s.endTimeIso ?: JSONObject.NULL).put("durationSeconds", s.durationSeconds)
                    .put("players", JSONArray(s.players)).put("scores", JSONObject(s.scores))
                    .put("gameDataJson", s.gameDataJson).put("completed", s.completed).put("updated_at_ms", nowMs),
            )
        }
        state.tombstones.filter { it.collection == "sessions" }.forEach { t ->
            sessionsArr.put(JSONObject().put("id", t.id).put("deleted", true).put("updated_at_ms", t.deletedAtMs))
        }
        val savesArr = JSONArray()
        state.activeSaves.forEach { sv ->
            savesArr.put(JSONObject().put("id", sv.id).put("gameType", sv.gameType).put("label", sv.label).put("savedAtIso", sv.savedAtIso).put("payloadJson", sv.payloadJson).put("updated_at_ms", sv.updatedAtMs))
        }
        val sudokuStatsArr = JSONArray().put(state.sudokuStats.toJson().put("id", "desktop_main").put("updated_at_ms", nowMs))
        val gamArr = JSONArray()
        state.gamificationProfiles.values.forEach { gamArr.put(encodeGamProfile(it, nowMs)) }
        return JSONObject()
            .put("players", playersArr).put("groups", groupsArr).put("sessions", sessionsArr)
            .put("active_saves", savesArr).put("sudoku_stats", sudokuStatsArr).put("gamification", gamArr)
    }

    private fun mergeRemoteSnapshot(
        remote: JSONObject,
        local: DesktopNexScoreState,
        gamEngine: NexScoreGamificationEngine,
        nowMs: Long,
    ): HubSyncOutcome {
        val tombstones = local.tombstones.associateBy { "${it.collection}:${it.id}" }.toMutableMap()
        fun isTombstoned(col: String, id: String): Boolean = tombstones.containsKey("$col:$id")

        val playersById = local.players.associateBy { it.id }.toMutableMap()
        remote.optJSONArray("players")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val ts = obj.optLong("updated_at_ms", 0L)
                if (obj.optBoolean("deleted", false)) {
                    tombstones["players:$id"] = NexScoreTombstone("players", id, if (ts > 0) ts else nowMs)
                    playersById.remove(id)
                } else if (!isTombstoned("players", id)) {
                    playersById[id] = Player(id, obj.optString("name", id), obj.optString("avatarColor", "#4F46E5"), obj.optString("emoji").takeUnless { obj.isNull("emoji") || it.isBlank() })
                }
            }
        }
        val groupsById = local.groups.associateBy { it.id }.toMutableMap()
        remote.optJSONArray("groups")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val ts = obj.optLong("updated_at_ms", 0L)
                if (obj.optBoolean("deleted", false)) {
                    tombstones["groups:$id"] = NexScoreTombstone("groups", id, if (ts > 0) ts else nowMs)
                    groupsById.remove(id)
                } else if (!isTombstoned("groups", id)) {
                    val mArr = obj.optJSONArray("playerIds") ?: JSONArray()
                    groupsById[id] = PlayerGroup(id, obj.optString("name", id), List(mArr.length()) { mArr.getString(it) })
                }
            }
        }
        val sessionsById = local.sessions.associateBy { it.id }.toMutableMap()
        remote.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val ts = obj.optLong("updated_at_ms", 0L)
                if (obj.optBoolean("deleted", false)) {
                    tombstones["sessions:$id"] = NexScoreTombstone("sessions", id, if (ts > 0) ts else nowMs)
                    sessionsById.remove(id)
                } else if (!isTombstoned("sessions", id)) {
                    val scoresObj = obj.optJSONObject("scores") ?: JSONObject()
                    val scores = buildMap { val ks = scoresObj.keys(); while (ks.hasNext()) { val k = ks.next(); put(k, scoresObj.optInt(k, 0)) } }
                    val pArr = obj.optJSONArray("players") ?: JSONArray()
                    sessionsById[id] = GameSession(id, obj.optString("gameType", "generic"), obj.optString("startTimeIso", ""), obj.optString("endTimeIso").takeUnless { obj.isNull("endTimeIso") || it.isBlank() }, obj.optLong("durationSeconds", 0L), List(pArr.length()) { pArr.getString(it) }, scores, obj.optString("gameDataJson", "{}"), null, obj.optBoolean("completed", true))
                }
            }
        }
        val savesById = local.activeSaves.associateBy { it.id }.toMutableMap()
        remote.optJSONArray("active_saves")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val ts = obj.optLong("updated_at_ms", 0L)
                if (obj.optBoolean("deleted", false)) { savesById.remove(id); continue }
                val existing = savesById[id]
                if (existing == null || ts >= existing.updatedAtMs) {
                    savesById[id] = NexScoreActiveSave(id, obj.optString("gameType", "generic"), obj.optString("label", id), obj.optString("savedAtIso", ""), obj.optString("payloadJson", "{}"), ts)
                }
            }
        }
        var mergedStats = local.sudokuStats
        remote.optJSONArray("sudoku_stats")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rStats = SudokuStats.fromJson(obj)
                if (rStats.gamesPlayed >= mergedStats.gamesPlayed) mergedStats = rStats
            }
        }
        val gamProfiles = local.gamificationProfiles.toMutableMap()
        remote.optJSONArray("gamification")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("deleted", false)) continue
                val rp = decodeGamProfile(obj) ?: continue
                val existing = gamProfiles[rp.playerId]
                gamProfiles[rp.playerId] = if (existing == null) rp else gamEngine.mergeProfiles(existing, rp)
            }
        }
        val serverMs = remote.optLong("server_time_ms", nowMs)
        return HubSyncOutcome(
            ok = true, message = "Synced ${playersById.size}P/${sessionsById.size}S/${gamProfiles.size}G",
            serverTimeMs = serverMs, players = playersById.values.toList(), groups = groupsById.values.toList(),
            sessions = sessionsById.values.toList(), tombstones = tombstones.values.toList(),
            activeSaves = savesById.values.sortedByDescending { it.updatedAtMs },
            sudokuStats = mergedStats, gamificationProfiles = gamProfiles,
        )
    }

    fun encodeLocal(state: DesktopNexScoreState, exportedAtIso: String): String {
        val base = JSONObject(
            NexScoreJsonCodec.encodeBackup(
                NexScoreBackup(exportedAtIso = exportedAtIso, players = state.players, groups = state.groups, sessions = state.sessions, leaderboards = state.leaderboards),
            ),
        )
        val ext = JSONObject()
            .put("tombstones", JSONArray(state.tombstones.map { JSONObject().put("collection", it.collection).put("id", it.id).put("deletedAtMs", it.deletedAtMs) }))
            .put("activeSaves", JSONArray(state.activeSaves.map { JSONObject().put("id", it.id).put("gameType", it.gameType).put("label", it.label).put("savedAtIso", it.savedAtIso).put("payloadJson", it.payloadJson).put("updatedAtMs", it.updatedAtMs) }))
            .put("favoriteGameIds", JSONArray(state.favoriteGameIds.sorted()))
            .put("sudokuStats", state.sudokuStats.toJson())
            .put("completedCampaignLevels", JSONArray(state.sudokuCompletedCampaignLevels.sorted()))
            .put("gamificationProfiles", JSONArray(state.gamificationProfiles.values.map { encodeGamProfile(it, state.hubLastSyncMs) }))
            .put("sfxEnabled", state.sfxEnabled)
            .put("ttsEnabled", state.ttsEnabled)
            .put("hubLastSyncMs", state.hubLastSyncMs)
            .put("hubOptions", JSONObject().put("adult_mode_enabled", state.hubOptions.adultModeEnabled).put("default_language", state.hubOptions.defaultLanguage.name.lowercase()).put("enable_tts", state.hubOptions.enableTts).put("enable_multiplayer_sync", state.hubOptions.enableMultiplayerSync).put("hub_ws_url", state.hubOptions.hubWsUrl).put("gamification_enabled", state.hubOptions.gamificationEnabled))
        base.put("desktopExt", ext)
        return base.toString(2)
    }

    fun decodeLocal(raw: String): PersistedNexScoreExtra {
        val backup = NexScoreJsonCodec.decodeBackup(raw)
        val root = JSONObject(raw)
        val ext = root.optJSONObject("desktopExt") ?: return PersistedNexScoreExtra(backup)
        val tombs = ext.optJSONArray("tombstones")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> NexScoreTombstone(o.optString("collection"), o.optString("id"), o.optLong("deletedAtMs")) } } }.orEmpty()
        val saves = ext.optJSONArray("activeSaves")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> NexScoreActiveSave(o.optString("id"), o.optString("gameType"), o.optString("label"), o.optString("savedAtIso"), o.optString("payloadJson", "{}"), o.optLong("updatedAtMs")) } } }.orEmpty()
        val favs = ext.optJSONArray("favoriteGameIds")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.filter(String::isNotBlank).toSet() }.orEmpty()
        val stats = ext.optJSONObject("sudokuStats")?.let(SudokuStats::fromJson) ?: SudokuStats()
        val levels = ext.optJSONArray("completedCampaignLevels")?.let { arr -> (0 until arr.length()).map { arr.optInt(it) }.filter { it > 0 }.toSet() }.orEmpty()
        val gam = ext.optJSONArray("gamificationProfiles")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::decodeGamProfile) }.associateBy { it.playerId } }.orEmpty()
        val optObj = ext.optJSONObject("hubOptions")
        val opts = if (optObj == null) NexScoreHubOptions() else NexScoreHubOptions(
            adultModeEnabled = optObj.optBoolean("adult_mode_enabled", false),
            defaultLanguage = if (optObj.optString("default_language", "en").equals("de", true)) DeckLanguage.DE else DeckLanguage.EN,
            enableTts = optObj.optBoolean("enable_tts", true),
            enableMultiplayerSync = optObj.optBoolean("enable_multiplayer_sync", true),
            hubWsUrl = optObj.optString("hub_ws_url", ""),
            gamificationEnabled = optObj.optBoolean("gamification_enabled", true),
        )
        return PersistedNexScoreExtra(backup, tombs, saves, favs, stats, levels, gam, ext.optBoolean("sfxEnabled", false), ext.optBoolean("ttsEnabled", true), ext.optLong("hubLastSyncMs", 0L), opts)
    }

    fun encodeGamProfile(p: PlayerGamificationProfile, tsMs: Long): JSONObject = JSONObject()
        .put("id", p.playerId).put("player_id", p.playerId).put("display_name", p.displayName)
        .put("xp", p.totalXp).put("season_xp", p.seasonXp).put("recent_30d_xp", p.recent30dXp).put("level", p.level)
        .put("games_played", p.gamesPlayed).put("games_won", p.gamesWon)
        .put("current_win_streak", p.currentWinStreak).put("best_win_streak", p.bestWinStreak)
        .put("current_play_streak", p.currentPlayStreak).put("best_play_streak", p.bestPlayStreak)
        .put("last_play_date", p.lastPlayDate ?: JSONObject.NULL)
        .put("account_days_active", p.accountDaysActive)
        .put("level_tracking_date", p.levelTrackingDate).put("day_start_level", p.dayStartLevel).put("level_ups_today", p.levelUpsToday)
        .put("daily_quest_date", p.dailyQuestDate).put("daily_quest_ids", JSONArray(p.dailyQuestIds))
        .put("completed_daily_quest_ids", JSONArray(p.completedDailyQuestIds.toList()))
        .put("stats", JSONObject(p.stats)).put("daily_stats", JSONObject(p.dailyStats))
        .put("unlocked_achievements", JSONArray(p.unlockedAchievements.toList()))
        .put("processed_sessions", JSONArray(p.processedSessionIds.toList()))
        .put("unlocked_titles", JSONArray(p.unlockedTitles.toList()))
        .put("unlocked_frames", JSONArray(p.unlockedFrames.toList()))
        .put("selected_title_id", p.selectedTitleId).put("selected_frame_id", p.selectedFrameId)
        .put("gamification_opted_in", p.gamificationOptedIn).put("leaderboard_opted_in", p.leaderboardOptedIn)
        .put("updated_at_ms", tsMs)

    fun decodeGamProfile(obj: JSONObject): PlayerGamificationProfile? {
        val pid = obj.optString("player_id").ifBlank { obj.optString("id") }.ifBlank { return null }
        fun strSet(vararg keys: String): Set<String> {
            for (k in keys) {
                val arr = obj.optJSONArray(k)
                if (arr != null) return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
                val map = obj.optJSONObject(k)
                if (map != null) return buildSet { val ks = map.keys(); while (ks.hasNext()) add(ks.next()) }
            }
            return emptySet()
        }
        fun intMap(key: String): Map<String, Int> {
            val o = obj.optJSONObject(key) ?: return emptyMap()
            return buildMap { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); put(k, o.optInt(k, 0)) } }
        }
        val dqArr = obj.optJSONArray("daily_quest_ids") ?: JSONArray()
        return PlayerGamificationProfile(
            playerId = pid, displayName = obj.optString("display_name", pid),
            totalXp = obj.optInt("xp", obj.optInt("totalXp", 0)),
            seasonXp = obj.optInt("season_xp", 0), recent30dXp = obj.optInt("recent_30d_xp", 0),
            level = obj.optInt("level", 1).coerceAtLeast(1),
            gamesPlayed = obj.optInt("games_played", 0), gamesWon = obj.optInt("games_won", 0),
            currentWinStreak = obj.optInt("current_win_streak", 0), bestWinStreak = obj.optInt("best_win_streak", 0),
            currentPlayStreak = obj.optInt("current_play_streak", 0), bestPlayStreak = obj.optInt("best_play_streak", 0),
            lastPlayDate = obj.optString("last_play_date").takeUnless { obj.isNull("last_play_date") || it.isBlank() },
            accountDaysActive = obj.optInt("account_days_active", 1).coerceAtLeast(1),
            levelTrackingDate = obj.optString("level_tracking_date", ""),
            dayStartLevel = obj.optInt("day_start_level", 1).coerceAtLeast(1),
            levelUpsToday = obj.optInt("level_ups_today", 0),
            dailyQuestDate = obj.optString("daily_quest_date", ""),
            dailyQuestIds = List(dqArr.length()) { dqArr.optString(it) }.filter(String::isNotBlank),
            completedDailyQuestIds = strSet("completed_daily_quest_ids"),
            stats = intMap("stats"), dailyStats = intMap("daily_stats"),
            unlockedAchievements = strSet("unlocked_achievements", "achievements"),
            processedSessionIds = strSet("processed_sessions", "processedSessionIds"),
            unlockedTitles = strSet("unlocked_titles").ifEmpty { setOf("rookie") },
            unlockedFrames = strSet("unlocked_frames").ifEmpty { setOf("default") },
            selectedTitleId = obj.optString("selected_title_id", "rookie").ifBlank { "rookie" },
            selectedFrameId = obj.optString("selected_frame_id", "default").ifBlank { "default" },
            gamificationOptedIn = obj.optBoolean("gamification_opted_in", true),
            leaderboardOptedIn = obj.optBoolean("leaderboard_opted_in", true),
        )
    }
}
