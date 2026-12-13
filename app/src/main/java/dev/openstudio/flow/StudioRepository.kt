package dev.openstudio.flow

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object StudioRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private lateinit var prefsName: String

    fun init(context: Context) {
        prefsName = context.packageName
        dev.openstudio.frontdesk.DeskSettings.init(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply()
        app = context.applicationContext
    }

    private lateinit var app: Context

    fun graph(): FlowGraph {
        val raw = prefs().getString(KEY_GRAPH, null) ?: return defaultGraph()
        return runCatching { json.decodeFromString(FlowGraph.serializer(), raw) }.getOrDefault(defaultGraph())
    }

    fun saveGraph(graph: FlowGraph) {
        prefs().edit().putString(KEY_GRAPH, json.encodeToString(FlowGraph.serializer(), graph)).apply()
    }

    fun rules(): Rules {
        val raw = prefs().getString(KEY_RULES, null) ?: return Rules()
        return runCatching { json.decodeFromString(Rules.serializer(), raw) }.getOrDefault(Rules())
    }

    fun saveRules(rules: Rules) {
        prefs().edit().putString(KEY_RULES, json.encodeToString(Rules.serializer(), rules)).apply()
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "openstudio"
    private const val KEY_GRAPH = "graph"
    private const val KEY_RULES = "rules"
}
