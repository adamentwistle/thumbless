package dev.agentphone

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One step of a route. Things on screen are named, not numbered, so a route works another day. */
data class Step(val action: String, val target: String = "", val id: String = "", val value: String = "", val commits: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("action", action).apply {
        if (target.isNotEmpty()) put("target", target)
        if (id.isNotEmpty()) put("id", id)
        if (value.isNotEmpty()) put("value", value)
        if (commits) put("commits", true)
    }

    /** Whether a switch that is now [on] is already the way this step wants it. */
    fun leavesAlone(on: Boolean) = value.trim().lowercase() == if (on) "on" else "off"

    /** Whether this is about which way a switch should end up. */
    val turns get() = action == "tap" && value.trim().lowercase() in setOf("on", "off")

    companion object {
        val ACTIONS = listOf("open_app", "open_settings", "open_url", "tap", "long_press", "type", "paste", "enter", "scroll", "press", "wait")

        fun from(map: Map<*, *>): Step {
            fun text(name: String) = map[name]?.toString().orEmpty().trim()
            val step = Step(text("action"), text("target").take(200), text("id").take(100), map["value"]?.toString().orEmpty().take(4000), map["commits"] == true)
            if (step.action !in ACTIONS) throw ToolError("Unknown action \"${step.action}\". Use one of: ${ACTIONS.joinToString()}")
            return step
        }

        fun from(json: JSONObject): Step = from(json.keys().asSequence().associateWith { json.get(it) })
    }
}

/** A way of doing something that worked before, with {blanks} for what changes each time. */
data class Route(val name: String, val purpose: String, val say: String, val steps: List<Step>, val fails: Int = 0) {
    fun toJson(): JSONObject =
        JSONObject().put("name", name).put("purpose", purpose).put("say", say).put("steps", JSONArray(steps.map { it.toJson() }))
            .apply { if (fails > 0) put("fails", fails) }

    /** Whether all it does is turn one of the phone's own switches, which open_settings now does in one step. */
    val onlyTurnsASwitch get() = steps.none { it.action in setOf("type", "paste", "enter", "open_url") } &&
        steps.lastOrNull { it.action == "tap" }?.let { Direct.pageOf(Targets.clean(it.target)) }.let { it != null && it != "do_not_disturb" }

    /** Marks the presses that were final when this was done by hand, so a replay stops before them whatever they are called. */
    fun marking(final: Set<String>) = copy(
        steps = steps.map { if (it.action in PRESSES && Targets.clean(it.target) in final) it.copy(commits = true) else it },
    )

    companion object {
        private val PRESSES = setOf("tap", "long_press", "enter")

        /** Whether step [index] has to be left to the model, which asks the user: it is final, or is the last press after typing. */
        fun leaveToModel(steps: List<Step>, index: Int): Boolean {
            val step = steps[index]
            if (step.action !in PRESSES) return false
            val typed = steps.take(index).any { it.action == "type" || it.action == "paste" }
            return step.commits || (typed && steps.drop(index + 1).none { it.action != "wait" })
        }

        /** Leaves out any it can't read, such as one from a newer version. */
        fun list(json: String): List<Route> {
            val all = JSONArray(json)
            return (0 until all.length()).mapNotNull {
                try {
                    from(all.getJSONObject(it))
                } catch (e: ToolError) {
                    null
                } catch (e: JSONException) {
                    null
                }
            }
        }

        fun from(json: JSONObject): Route {
            val steps = json.getJSONArray("steps")
            return Route(json.getString("name"), json.getString("purpose"), json.optString("say"), List(steps.length()) { Step.from(steps.getJSONObject(it)) }, json.optInt("fails"))
        }
    }
}

object Targets {
    fun clean(text: String) = text.substringBefore(" | ").trim().removePrefix("hint: ").trim('"', ' ').lowercase()

    class Candidate(val label: String, val id: String, val editable: Boolean, val clickable: Boolean = false, val switch: Boolean = false)

    /**
     * Which candidate a step means, or null if none or more than one fits. Only the first part of a
     * row counts as its name: a chat row reads "Bob | Nadia says hi | 22:11", and that is not Nadia.
     */
    fun pick(all: List<Candidate>, target: String, id: String, field: Boolean, last: Boolean = false): Int? {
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
                if (found.isNotEmpty()) return only(found, all, field, last)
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
    private fun only(found: List<Int>, all: List<Candidate>, field: Boolean, last: Boolean): Int? {
        if (found.size == 1 || field) return found.singleOrNull()
        if (found.map { clean(all[it].label) }.distinct().size > 1) return null
        val results = found.filter { !all[it].editable }
        results.singleOrNull()?.let { return it }
        // Settings often shows a row that opens a page and, on the same line, a switch with the same name. The
        // end of a route is the thing to change; before that it is the way to somewhere else.
        val (switches, rest) = results.partition { all[it].switch }
        if (switches.size == 1 && rest.count { all[it].clickable } <= 1) return if (last) switches.single() else rest.singleOrNull { all[it].clickable }
        return results.filter { all[it].clickable }.singleOrNull()
    }
}
