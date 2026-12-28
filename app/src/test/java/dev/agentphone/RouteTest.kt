package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private fun c(label: String, id: String = "", field: Boolean = false) = Targets.Candidate(label, id, field)

    @Test fun picksByNameNotByMessagePreview() {
        val chats = listOf(c("Bob | Nadia says hi | 22:11"), c("Nadia Z | see you | 21:00"), c("Search"))
        assertEquals(1, Targets.pick(chats, "nadia", "", false))
        assertNull(Targets.pick(chats, "says", "", false))
    }

    @Test fun aSwitchThatIsRightIsLeftAlone() {
        assertTrue(Step("tap", "Dark theme", value = "on").leavesAlone(true))
        assertTrue(Step("tap", "Dark theme", value = "Off ").leavesAlone(false))
        assertFalse(Step("tap", "Dark theme", value = "on").leavesAlone(false))
        assertFalse(Step("tap", "Dark theme").leavesAlone(true))
        assertFalse(Step("tap", "Dark theme").leavesAlone(false))
    }

    @Test fun knowsWhichRoutesAreNoLongerNeeded() {
        fun route(vararg steps: Step) = Route("a", "a", "a", steps.toList())
        assertTrue(route(Step("press", value = "notifications"), Step("tap", "Bluetooth.", value = "on"), Step("press", value = "back")).onlyTurnsASwitch)
        assertFalse(route(Step("open_app", value = "Clock"), Step("tap", "Timers")).onlyTurnsASwitch)
        assertFalse(route(Step("open_app", value = "Messages"), Step("tap", "Location"), Step("type", "Text", value = "{message}")).onlyTurnsASwitch)
    }

    @Test fun aRouteFromANewerVersionIsLeftOut() {
        val good = Route("a", "Open the clock", "Open the clock", listOf(Step("open_app", value = "Clock"), Step("tap", "Timer"))).toJson()
        val strange = """{"name":"b","purpose":"b","steps":[{"action":"think_hard"}]}"""
        assertEquals(listOf("a"), Route.list("[$good,$strange,{}]").map { it.name })
        assertEquals(emptyList<Route>(), Route.list("[]"))
    }

    @Test fun refusesToGuess() {
        val two = listOf(c("Nadia Work"), c("Nadia Home"))
        assertNull(Targets.pick(two, "Nadia", "", false))
        assertEquals(1, Targets.pick(two + c("Nadia"), "Nadia Home", "", false))
        assertEquals(2, Targets.pick(two + c("Nadia"), "Nadia", "", false))
        assertNull(Targets.pick(two, "", "", false))
    }

    @Test fun findsFieldsWhateverIsTypedInThem() {
        val screen = listOf(c("Send", "send"), c("old draft", "entry", true))
        assertEquals(1, Targets.pick(screen, "Message", "", true))
        assertEquals(0, Targets.pick(screen, "", "send", false))
        assertNull(Targets.pick(screen + c("hint: Search", "find", true), "Message", "", true))
    }

    @Test fun forgivesHowModelsNameThings() {
        val search = listOf(c("Nadia", "ContactSearchField", true), Targets.Candidate("Nadia | 555 0123", "row", false, true), c("Start chat"))
        assertEquals(1, Targets.pick(search, "Nadia", "", false))
        assertEquals(0, Targets.pick(search, "ContactSearchField", "", true))
        assertEquals(2, Targets.pick(search, "\"Start chat\"", "", false))
        assertEquals(0, Targets.pick(listOf(c("hint: Text message", "m", true), c("hint: Subject", "s", true)), "hint: Text message", "", true))
        // Two real people called Sam are still a question for the user.
        val sams = listOf(Targets.Candidate("Sam Lee", "", false, true), Targets.Candidate("Sam Jones", "", false, true))
        assertNull(Targets.pick(sams, "Sam", "", false))
    }

    @Test fun routesSurviveSaving() {
        val route = Route("send", "Send a message", "Text {person}: {text}", listOf(Step("open_app", value = "WhatsApp"), Step("tap", "{person}"), Step("type", "Message", "entry", "{text}")))
        assertEquals(route, Route.from(org.json.JSONObject(route.toJson().toString())))
    }

    @Test(expected = ToolError::class) fun unknownActionsAreRefused() {
        Step.from(mapOf("action" to "shell"))
    }
}
