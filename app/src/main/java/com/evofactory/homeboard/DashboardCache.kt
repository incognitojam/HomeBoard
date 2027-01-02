package com.evofactory.homeboard

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

private const val TAG = "DashboardCache"

/**
 * The dashboards and their readings as last seen, so the launcher opens on them rather than on the
 * plain layout while Home Assistant connects. Kept in the app's private data, for one login.
 */
internal object DashboardCache {
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "dashboards.json"))

    @Synchronized
    fun restore(context: Context, server: HaServer, connection: HaConnection) {
        if (!server.isSet) return
        try {
            val saved = JSONObject(file(context).readFully().decodeToString())
            if (saved.optInt("login") == server.hashCode()) connection.restore(saved)
        } catch (_: IOException) {
            // None saved yet
        } catch (_: JSONException) {
            // Without the error, which quotes the file: it can hold a map of where home is
            AppLog.w(TAG, "Couldn't read the saved dashboards")
        }
    }

    /** Returns at once: the launcher is leaving the screen. No [configs] when Home Assistant builds the dashboards itself: then none are restored. */
    fun save(context: Context, server: HaServer, configs: Map<String, JSONObject>, connection: HaConnection) {
        val entities = connection.entities.toMap()
        val hourly = connection.hourly.toMap()
        val daily = connection.daily.toMap()
        thread(name = TAG) {
            synchronized(this) {
                val file = file(context)
                try {
                    val text = savedDashboards(configs, entities, hourly, daily).put("login", server.hashCode()).toString()
                    val stream = file.startWrite()
                    try {
                        stream.write(text.encodeToByteArray())
                        file.finishWrite(stream)
                    } catch (e: IOException) {
                        file.failWrite(stream)
                        throw e
                    }
                } catch (e: IOException) {
                    AppLog.w(TAG, "Couldn't save the dashboards", e)
                }
            }
        }
    }
}

internal fun savedDashboards(
    configs: Map<String, JSONObject>, entities: Map<String, HaEntity>,
    hourly: Map<String, List<HaForecast>>, daily: Map<String, List<HaForecast>>,
): JSONObject {
    fun forecasts(all: Map<String, List<HaForecast>>) = JSONObject(all.mapValues { (_, list) -> JSONArray(list.map { it.json }) })
    return JSONObject()
        .put("dashboards", JSONObject(configs))
        // Where people are isn't kept: it would be out of date, and it's private
        .put("entities", JSONObject(entities.filterValues { !it.attributes.has("travellers") }.mapValues { (_, entity) ->
            JSONObject().put("s", entity.state).put("a", entity.attributes).putOpt("name", entity.entityName).putOpt("area", entity.area)
        }))
        .put("hourly", forecasts(hourly))
        .put("daily", forecasts(daily))
}

internal fun HaConnection.restore(saved: JSONObject) {
    fun forecasts(key: String, into: MutableMap<String, List<HaForecast>>) {
        val all = saved.getJSONObject(key)
        for (id in all.keys()) {
            val list = all.getJSONArray(id)
            into[id] = List(list.length()) { HaForecast(list.getJSONObject(it)) }
        }
    }
    val states = saved.getJSONObject("entities")
    for (id in states.keys()) {
        val state = states.getJSONObject(id)
        entities[id] = HaEntity(id, state.getString("s"), state.getJSONObject("a"), state.opt("name") as? String, state.opt("area") as? String)
    }
    forecasts("hourly", hourly)
    forecasts("daily", daily)
    // Last, so a file that can't be read leaves no dashboard without its readings
    val configs = saved.getJSONObject("dashboards")
    for (key in configs.keys()) setDashboard(key, parseDashboard(configs.getJSONObject(key)))
}

/** The combined layout to start with, if the dashboard is already known */
internal fun HaConnection.overview(display: HaDisplay): DashboardOverview? {
    val source = dashboard(display.dashboard) ?: return null
    val board = source.visible(source.conditionIds.associateWith { entities[it]?.state })
    return board.viewsLedBy(display.leadView).firstOrNull()?.overview()
}
