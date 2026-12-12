package journal.training

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalAssistantTest {
    @Test
    fun periodUsesCompletedEntriesAndKeepsPrivateFieldsLocal() {
        fun entry(id: String, date: String, completed: Boolean, count: Int) =
            HistoryEntry(TrainingRow(id, date, "Private title", note = "Private note", completed = completed), count)
        val history = listOf(
            entry("id-a", "2026-12-10", true, 2),
            entry("id-b", "2026-12-10", true, 4),
            entry("id-draft", "2026-12-11", false, 8),
            entry("id-outside", "2026-12-14", true, 9),
        )
        val range = ProgressPeriod.Week.range(LocalDate.parse("2026-12-10"))
        val period = requireNotNull(assistantFacts(history, range, AssistantQuestion.Period))
        assertEquals(listOf("id-a", "id-b"), period.sourceIds)
        assertTrue(period.payload.contains("Completed sessions: 2. Active days: 1. Logged series: 6."))
        assertFalse(period.payload.contains("Private"))
        assertFalse(period.payload.contains("id-a"))
        val comparison = requireNotNull(assistantFacts(history, range, AssistantQuestion.Compare))
        assertEquals(period.sourceIds, comparison.sourceIds)
        assertTrue(comparison.payload.contains("time not recorded"))
        assertNull(assistantFacts(history.take(1), range, AssistantQuestion.Compare))
    }

    @Test
    fun oauthIsCachedAndRefreshedAfterRejectedToken() {
        var oauth = 0
        var completions = 0
        val client = GigaChatClient(post = { url, headers, body ->
            if (url.endsWith("/oauth")) {
                oauth++
                assertEquals("Basic demo", headers["Authorization"])
                assertNotNull(headers["RqUID"])
                assertEquals("scope=GIGACHAT_API_PERS", body)
                JSONObject().put("access_token", "token-$oauth").put("expires_at", 1_800_000_000L)
            } else {
                completions++
                assertTrue(url.startsWith("https://api.giga.chat/"))
                assertEquals("Bearer token-$oauth", headers["Authorization"])
                assertTrue(JSONObject(body).getJSONArray("messages").getJSONObject(1).getString("content").contains("Two sessions"))
                assertFalse(body.contains("demo"))
                if (completions == 2) throw GigaChatHttpError(401)
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "Answer"))))
            }
        }, now = { 1_700_000_000_000L })
        val credentials = GigaChatCredentials("demo", GigaChatScope.Personal)
        assertEquals("Answer", client.answer(credentials, "en", AssistantQuestion.Period, "Two sessions"))
        assertEquals("Answer", client.answer(credentials, "en", AssistantQuestion.Period, "Two sessions"))
        assertEquals(2, oauth)
        assertEquals(3, completions)
    }
}
