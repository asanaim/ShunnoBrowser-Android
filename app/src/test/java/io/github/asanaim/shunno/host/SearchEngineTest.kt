package io.github.asanaim.shunno.host

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bing is removed for good (1.0.8): never in the defaults, dropped from saved lists, never re-added. */
class SearchEngineTest {
    @Test fun defaultsHaveNoBing() {
        assertTrue(GlobalSettings().searchEngines.none { SearchEngineEntry.isBlocked(it.queryUrl) })
    }

    @Test fun blockedHosts() {
        assertTrue(SearchEngineEntry.isBlocked("https://www.bing.com/search?q=%s"))
        assertTrue(SearchEngineEntry.isBlocked("https://bing.com/?q=%s"))
        assertTrue(SearchEngineEntry.isBlocked("https://cn.BING.com/search?q=%s"))
        assertFalse(SearchEngineEntry.isBlocked("https://notbing.com/?q=%s"))
        assertFalse(SearchEngineEntry.isBlocked("https://duckduckgo.com/?q=%s"))
    }

    private fun saved(active: Int) = JSONObject().put("active_search_engine", active).put("search_engines", JSONArray().apply {
        listOf("DuckDuckGo" to "https://duckduckgo.com/?q=%s", "Bing" to "https://www.bing.com/search?q=%s", "YouTube" to "https://www.youtube.com/results?search_query=%s")
            .forEach { put(JSONObject().put("name", it.first).put("query_url", it.second)) }
    })

    @Test fun savedListLosesBingAndActiveFollowsItsEngine() {
        val g = GlobalSettings().apply { load(saved(2)) }
        assertEquals(listOf("DuckDuckGo", "YouTube"), g.searchEngines.map { it.name })
        assertEquals("YouTube", g.activeEngine.name)
    }

    @Test fun activeBingFallsBackToTheFirst() {
        val g = GlobalSettings().apply { load(saved(1)) }
        assertEquals(0, g.activeSearchEngine)
    }
}
