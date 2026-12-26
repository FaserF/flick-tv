// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.util.Log
import de.faserf.nexscore.core.GameSession
import de.faserf.nexscore.core.Player
import de.faserf.nexscore.core.PlayerGroup
import de.faserf.nexscore.scoreboards.VolleyballMatchReport
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Hub LWW sync client covering:
 * - `GET/POST /api/v1/nexscore/sync` (tombstone deletes + monotonic gamification union merge)
 * - `DELETE /api/v1/nexscore/sync/{collection}/{item_id}`
 * - `POST /api/v1/nexscore/volleyball/pdf`
 * - `/api/v1/nexscore/gamification/{profile,session-complete,leaderboard,preferences}`
 */
class NexScoreSyncClient(
    private val okHttpClient: OkHttpClient = OkHttpClient(),
    private val hubUrlProvider: () -> String = { "" },
    private val authTokenProvider: () -> String = { "" },
) {
    private fun Request.Builder.withAuth(): Request.Builder {
        val tok = authTokenProvider().trim()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    fun buildSyncPayload(state: NexScoreUiState): JSONObject {
        val now = System.currentTimeMillis()
        val playersArr = JSONArray().apply {
            state.players.forEach { p ->
                val ts = state.updatedAtMsById["players:${p.id}"] ?: now
                put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("avatarColor", p.avatarColor)
                        .put("emoji", p.emoji ?: "")
                        .put("deleted", p.isDeleted)
                        .put("updated_at_ms", ts),
                )
            }
            state.syncTombstones.filterKeys { it.startsWith("players:") }.forEach { (key, ts) ->
                val id = key.removePrefix("players:")
                if (state.players.none { it.id == id }) {
                    put(JSONObject().put("id", id).put("deleted", true).put("updated_at_ms", ts))
                }
            }
        }
        val groupsArr = JSONArray().apply {
            state.groups.forEach { g ->
                val ts = state.updatedAtMsById["groups:${g.id}"] ?: now
                put(
                    JSONObject()
                        .put("id", g.id)
                        .put("name", g.name)
                        .put("playerIds", JSONArray(g.playerIds))
                        .put("updated_at_ms", ts),
                )
            }
            state.syncTombstones.filterKeys { it.startsWith("groups:") }.forEach { (key, ts) ->
                val id = key.removePrefix("groups:")
                if (state.groups.none { it.id == id }) {
                    put(JSONObject().put("id", id).put("deleted", true).put("updated_at_ms", ts))
                }
            }
        }
        val sessionsArr = JSONArray().apply {
            state.sessions.take(200).forEach { s ->
                put(
                    JSONObject()
                        .put("id", s.id)
                        .put("gameType", s.gameType)
                        .put("startTimeIso", s.startTimeIso)
                        .put("endTimeIso", s.endTimeIso ?: "")
                        .put("players", JSONArray(s.players))
                        .put("scores", JSONObject(s.scores))
                        .put("completed", s.completed)
                        .put("updated_at_ms", state.updatedAtMsById["sessions:${s.id}"] ?: now),
                )
            }
        }
        val gamificationArr = JSONArray().apply {
            state.gamificationProfiles.values.forEach { prof ->
                val ts = state.updatedAtMsById["gamification:${prof.playerId}"] ?: now
                put(NexScoreGamificationOps.profileToJson(prof, ts))
            }
        }
        val savesArr = JSONArray().apply {
            state.activeSave?.let { save ->
                put(
                    JSONObject()
                        .put("id", save.gameId)
                        .put("title", save.title)
                        .put("summary", save.summary)
                        .put("savedAtIso", save.savedAtIso)
                        .put("payloadJson", save.payloadJson)
                        .put("updated_at_ms", now),
                )
            }
        }
        val sudokuStatsArr = JSONArray().apply {
            put(state.sudokuStats.toJson().put("id", "default").put("updated_at_ms", now))
        }
        return JSONObject()
            .put("players", playersArr)
            .put("groups", groupsArr)
            .put("sessions", sessionsArr)
            .put("sudoku_stats", sudokuStatsArr)
            .put("gamification", gamificationArr)
            .put("active_saves", savesArr)
    }

    fun syncSnapshot(
        localState: NexScoreUiState,
        onComplete: (Result<JSONObject>) -> Unit,
    ) {
        val rawUrl = hubUrlProvider().trim()
        if (rawUrl.isBlank()) {
            onComplete(Result.failure(IllegalStateException("Hub URL not configured")))
            return
        }
        val httpBase = NexScoreRoomClient.toHttpBase(rawUrl)
        val payload = buildSyncPayload(localState)
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/sync")
            .withAuth()
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "Hub sync POST failed: ${e.message}")
                onComplete(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        onComplete(Result.failure(IOException("Hub sync HTTP ${resp.code}")))
                        return
                    }
                    runCatching { JSONObject(raw) }
                        .onSuccess { onComplete(Result.success(it)) }
                        .onFailure { err -> onComplete(Result.failure(err)) }
                }
            }
        })
    }

    fun deleteRecord(
        collection: String,
        itemId: String,
        updatedAtMs: Long,
        onComplete: (Boolean) -> Unit = {},
    ) {
        val rawUrl = hubUrlProvider().trim()
        if (rawUrl.isBlank()) {
            onComplete(false)
            return
        }
        val httpBase = NexScoreRoomClient.toHttpBase(rawUrl)
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/sync/$collection/$itemId?updated_at_ms=$updatedAtMs")
            .withAuth()
            .delete()
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "Hub tombstone DELETE failed ($collection/$itemId): ${e.message}")
                onComplete(false)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { onComplete(it.isSuccessful) }
            }
        })
    }

    fun uploadVolleyballPdfReport(
        report: VolleyballMatchReport,
        metadata: VolleyballMatchMetadata,
        onComplete: (Result<ByteArray>) -> Unit,
    ) {
        val rawUrl = hubUrlProvider().trim()
        if (rawUrl.isBlank()) {
            onComplete(Result.failure(IllegalStateException("Hub URL not configured")))
            return
        }
        val httpBase = NexScoreRoomClient.toHttpBase(rawUrl)
        val payload = JSONObject()
            .put("ruleset", report.ruleSet.name)
            .put("team_a", report.teamAName)
            .put("team_b", report.teamBName)
            .put("sets_score", report.setsScore)
            .put("set_scores", JSONArray(report.setScores))
            .put("competition", metadata.competition)
            .put("venue", metadata.venue)
            .put("referee", metadata.referee)
            .put("summary_text", report.summaryText)
            .put("signatures", JSONArray().apply {
                report.signatures.forEach { sig ->
                    put(JSONObject().put("role", sig.signerRole).put("name", sig.signerName))
                }
            })
        val req = Request.Builder()
            .url("$httpBase/api/v1/nexscore/volleyball/pdf")
            .withAuth()
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        okHttpClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(TAG, "Volleyball Hub PDF request failed: ${e.message}")
                onComplete(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        onComplete(Result.failure(IOException("Hub PDF HTTP ${resp.code}")))
                        return
                    }
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    onComplete(Result.success(bytes))
                }
            }
        })
    }

    companion object {
        private const val TAG = "NexScoreSyncClient"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Pure LWW merge applying remote snapshot onto local state with tombstone enforcement
         * and monotonic CRDT-style union merge for gamification profiles.
         */
        fun mergeRemoteSnapshot(local: NexScoreUiState, remote: JSONObject): NexScoreUiState {
            val tombs = local.syncTombstones.toMutableMap()
            val updatedMap = local.updatedAtMsById.toMutableMap()

            val playersById = local.players.associateBy { it.id }.toMutableMap()
            remote.optJSONArray("players")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").ifBlank { continue }
                    val ts = o.optLong("updated_at_ms", o.optLong("updatedAtMs", 0L))
                    val key = "players:$id"
                    val localTs = maxOf(updatedMap[key] ?: 0L, tombs[key] ?: 0L)
                    if (ts < localTs) continue
                    updatedMap[key] = ts
                    if (o.optBoolean("deleted", false)) {
                        tombs[key] = ts
                        playersById.remove(id)
                    } else {
                        tombs.remove(key)
                        playersById[id] = Player(
                            id = id,
                            name = o.optString("name", id),
                            avatarColor = o.optString("avatarColor", "#6366F1"),
                            emoji = o.optString("emoji").takeIf { it.isNotBlank() },
                        )
                    }
                }
            }

            val groupsById = local.groups.associateBy { it.id }.toMutableMap()
            remote.optJSONArray("groups")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").ifBlank { continue }
                    val ts = o.optLong("updated_at_ms", o.optLong("updatedAtMs", 0L))
                    val key = "groups:$id"
                    val localTs = maxOf(updatedMap[key] ?: 0L, tombs[key] ?: 0L)
                    if (ts < localTs) continue
                    updatedMap[key] = ts
                    if (o.optBoolean("deleted", false)) {
                        tombs[key] = ts
                        groupsById.remove(id)
                    } else {
                        tombs.remove(key)
                        val memberArr = o.optJSONArray("playerIds") ?: JSONArray()
                        val members = buildList { for (m in 0 until memberArr.length()) add(memberArr.getString(m)) }
                        groupsById[id] = PlayerGroup(id, o.optString("name", id), members)
                    }
                }
            }

            val sessionsById = local.sessions.associateBy { it.id }.toMutableMap()
            remote.optJSONArray("sessions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").ifBlank { continue }
                    if (id in sessionsById) continue
                    val scoresObj = o.optJSONObject("scores") ?: JSONObject()
                    val scores = buildMap {
                        val k = scoresObj.keys()
                        while (k.hasNext()) {
                            val pid = k.next()
                            put(pid, scoresObj.optInt(pid, 0))
                        }
                    }
                    sessionsById[id] = GameSession(
                        id = id,
                        gameType = o.optString("gameType", "generic"),
                        startTimeIso = o.optString("startTimeIso", ""),
                        endTimeIso = o.optString("endTimeIso").takeIf { it.isNotBlank() },
                        players = scores.keys.toList(),
                        scores = scores,
                        completed = o.optBoolean("completed", true),
                    )
                }
            }

            val mergedProfiles = local.gamificationProfiles.toMutableMap()
            remote.optJSONArray("gamification")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val remoteProf = NexScoreGamificationOps.profileFromJson(o)
                    if (remoteProf.playerId.isBlank()) continue
                    val existing = mergedProfiles[remoteProf.playerId]
                    mergedProfiles[remoteProf.playerId] = if (existing != null) {
                        NexScoreGamificationOps.engine.mergeProfiles(existing, remoteProf)
                    } else {
                        remoteProf
                    }
                }
            }

            return local.copy(
                players = playersById.values.toList(),
                groups = groupsById.values.toList(),
                sessions = sessionsById.values.sortedByDescending { it.startTimeIso },
                gamificationProfiles = mergedProfiles,
                syncTombstones = tombs,
                updatedAtMsById = updatedMap,
                lastSyncMs = maxOf(local.lastSyncMs, remote.optLong("server_time_ms", System.currentTimeMillis())),
                hubSyncStatus = "Synced",
            )
        }
    }
}
