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
    fun clean(text: String) = text.substringBefore(" | ").trim().removePrefix("hint: ").trim('"', ' ').lowercase()

    class Candidate(val label: String, val id: String, val editable: Boolean, val clickable: Boolean = false)

    /**
     * Which candidate a step means, or null if none or more than one fits. Only the first part of a
     * row counts as its name: a chat row reads "Bob | Nadia says hi | 22:11", and that is not Nadia.
     */
    fun pick(all: List<Candidate>, target: String, id: String, field: Boolean): Int? {
        var pool = all.indices.filter { !field || all[it].editable }
        if (id.isNotEmpty()) pool.filter { all[it].id == id }.let { if (it.isNotEmpty()) pool = it }
        val wanted = clean(target)
        if (wanted.isNotEmpty()) {
            val tests = listOf<(Int) -> Boolean>(
                { clean(all[it].label) == wanted },
                { clean(all[it].label).startsWith(wanted) },
                { clean(all[it].label).contains(wanted) },
                { all[it].id.lowercase() == wanted }, // The id was given where the name belongs.
            )
            for (test in tests) {
                val found = pool.filter(test)
                if (found.isNotEmpty()) return only(found, all, field)
            }
            // A text field's label is whatever is typed in it, so a lone field is safe to assume.
            if (!field) return null
        }
        return if (wanted.isEmpty() && id.isEmpty() && !field) null else pool.singleOrNull()
    }

    /**
     * Breaks ties only when one thing is plainly meant: a search result over the box the name was typed
     * in. Things with different names are never a tie to break: "Sam Lee" and "Sam Jones" are two people.
     */
    private fun only(found: List<Int>, all: List<Candidate>, field: Boolean): Int? {
        if (found.size == 1 || field) return found.singleOrNull()
        if (found.map { clean(all[it].label) }.distinct().size > 1) return null
        val results = found.filter { !all[it].editable }
        return results.singleOrNull() ?: results.filter { all[it].clickable }.singleOrNull()
    }
}
