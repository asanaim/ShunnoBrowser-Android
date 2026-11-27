package io.github.asanaim.shunno.core

import java.net.URLEncoder

data class SearchEngine(val id: String, val name: String, val template: String) {

    fun searchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return template.replace("%s", encoded)
    }

    companion object {
        const val CUSTOM_ID = "custom"

        val BUILT_IN: List<SearchEngine> = listOf(
            SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
            SearchEngine("google", "Google", "https://www.google.com/search?q=%s"),
            SearchEngine("startpage", "Startpage", "https://www.startpage.com/do/search?q=%s"),
            SearchEngine("bing", "Bing", "https://www.bing.com/search?q=%s"),
            SearchEngine("youtube", "YouTube", "https://www.youtube.com/results?search_query=%s"),
        )

        val DEFAULT: SearchEngine = BUILT_IN.first()

        /**
         * A custom template is accepted only over https, with a host, and with exactly one `%s`
         * outside the host, so a search can never be sent in clear text or to a host chosen by
         * the query.
         */
        fun validateCustomTemplate(template: String): String? {
            val t = template.trim()
            if (!t.startsWith("https://", ignoreCase = true)) return null
            val host = Hosts.hostOf(t) ?: return null
            if (host.contains("%s") || !host.contains('.')) return null
            if (t.windowed(2).count { it == "%s" } != 1) return null
            if (t.any { it.isWhitespace() || it.code < 0x20 }) return null
            return t
        }

        fun resolve(id: String, customTemplate: String?): SearchEngine {
            if (id == CUSTOM_ID) {
                val valid = customTemplate?.let { validateCustomTemplate(it) }
                if (valid != null) return SearchEngine(CUSTOM_ID, "Custom", valid)
            }
            return BUILT_IN.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}
