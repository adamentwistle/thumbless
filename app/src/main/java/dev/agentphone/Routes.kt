package dev.agentphone

import org.json.JSONArray
import org.json.JSONObject

/** One step of a route. Things on screen are named, not numbered, so a route works another day. */
data class Step(val action: String, val target: String = "", val id: String = "", val value: String = "") {
    fun toJson(): JSONObject = JSONObject().put("action", action).apply {
        if (target.isNotEmpty()) put("target", target)
        if (id.isNotEmpty()) put("id", id)
        if (value.isNotEmpty()) put("value", value)
    }

    companion object {
        val ACTIONS = listOf("open_app", "open_url", "tap", "long_press", "type", "paste", "enter", "scroll", "press", "wait")

        fun from(map: Map<*, *>): Step {
            fun text(name: String) = map[name]?.toString().orEmpty().trim()
            val step = Step(text("action"), text("target").take(200), text("id").take(100), map["value"]?.toString().orEmpty().take(4000))
            if (step.action !in ACTIONS) throw ToolError("Unknown action \"${step.action}\". Use one of: ${ACTIONS.joinToString()}")
            return step
        }

        fun from(json: JSONObject): Step = from(json.keys().asSequence().associateWith { json.get(it) })
    }
}

/** A way of doing something that worked before, with {blanks} for what changes each time. */
data class Route(val name: String, val purpose: String, val say: String, val steps: List<Step>) {
    fun toJson(): JSONObject =
        JSONObject().put("name", name).put("purpose", purpose).put("say", say).put("steps", JSONArray(steps.map { it.toJson() }))

    companion object {
        fun from(json: JSONObject): Route {
            val steps = json.getJSONArray("steps")
            return Route(json.getString("name"), json.getString("purpose"), json.optString("say"), List(steps.length()) { Step.from(steps.getJSONObject(it)) })
        }
    }
}

object Targets {
    class Candidate(val label: String, val id: String, val editable: Boolean)

    /**
     * Which candidate a step means, or null if none or more than one fits. Only the first part of a
     * row counts as its name: a chat row reads "Bob | Nadia says hi | 22:11", and that is not Nadia.
     */
    fun pick(all: List<Candidate>, target: String, id: String, field: Boolean): Int? {
        var pool = all.indices.filter { !field || all[it].editable }
        if (id.isNotEmpty()) pool.filter { all[it].id == id }.let { if (it.isNotEmpty()) pool = it }
        fun name(index: Int) = all[index].label.substringBefore(" | ").removePrefix("hint: ").trim().lowercase()
        val wanted = target.trim().lowercase()
        if (wanted.isNotEmpty()) {
            val tests = listOf<(String) -> Boolean>({ it == wanted }, { it.startsWith(wanted) }, { it.contains(wanted) })
            for (test in tests) {
                val found = pool.filter { test(name(it)) }
                if (found.isNotEmpty()) return found.singleOrNull()
            }
            // A text field's label is whatever is typed in it, so a lone field is safe to assume.
            if (!field) return null
        }
        return if (wanted.isEmpty() && id.isEmpty() && !field) null else pool.singleOrNull()
    }
}
