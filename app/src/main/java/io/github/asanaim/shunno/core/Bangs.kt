package io.github.asanaim.shunno.core

import java.net.URLEncoder

/**
 * Bang shortcuts in the address field, resolved on the device (Windows v2.42.0): `!yt cats`,
 * `cats !yt` or `!gh` alone (opens the site). The query is percent encoded and goes only to the
 * site the bang names, never to the search engine. An unknown bang, or one in the middle of the
 * text, is an ordinary search. Windows' `!b` (Bing) is left out: Bing is not offered on Android.
 */
object Bangs {
    /** Bang, search URL with %s, home page for the bang typed alone. */
    val ALL: List<Triple<String, String, String>> = listOf(
        Triple("g", "https://www.google.com/search?q=%s", "https://www.google.com/"),
        Triple("ddg", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/"),
        Triple("sp", "https://www.startpage.com/sp/search?query=%s", "https://www.startpage.com/"),
        Triple("yt", "https://www.youtube.com/results?search_query=%s", "https://www.youtube.com/"),
        Triple("w", "https://en.wikipedia.org/w/index.php?search=%s", "https://en.wikipedia.org/"),
        Triple("wbn", "https://bn.wikipedia.org/w/index.php?search=%s", "https://bn.wikipedia.org/"),
        Triple("wt", "https://en.wiktionary.org/w/index.php?search=%s", "https://en.wiktionary.org/"),
        Triple("gh", "https://github.com/search?q=%s", "https://github.com/"),
        Triple("so", "https://stackoverflow.com/search?q=%s", "https://stackoverflow.com/"),
        Triple("r", "https://www.reddit.com/search/?q=%s", "https://www.reddit.com/"),
        Triple("maps", "https://www.google.com/maps/search/%s", "https://www.google.com/maps"),
        Triple("osm", "https://www.openstreetmap.org/search?query=%s", "https://www.openstreetmap.org/"),
        Triple("a", "https://www.amazon.com/s?k=%s", "https://www.amazon.com/"),
        Triple("imdb", "https://www.imdb.com/find/?q=%s", "https://www.imdb.com/"),
        Triple("npm", "https://www.npmjs.com/search?q=%s", "https://www.npmjs.com/"),
        Triple("crates", "https://crates.io/search?q=%s", "https://crates.io/"),
        Triple("docsrs", "https://docs.rs/releases/search?query=%s", "https://docs.rs/"),
        Triple("pypi", "https://pypi.org/search/?q=%s", "https://pypi.org/"),
        Triple("mdn", "https://developer.mozilla.org/en-US/search?q=%s", "https://developer.mozilla.org/"),
        Triple("ia", "https://archive.org/search?query=%s", "https://archive.org/"),
        Triple("wb", "https://web.archive.org/web/*/%s", "https://web.archive.org/"),
        Triple("tr", "https://translate.google.com/?sl=auto&tl=en&text=%s&op=translate", "https://translate.google.com/"),
        Triple("scholar", "https://scholar.google.com/scholar?q=%s", "https://scholar.google.com/"),
        Triple("ud", "https://www.urbandictionary.com/define.php?term=%s", "https://www.urbandictionary.com/"),
    )

    /** The URL for a bang input, or null when the input has no known bang at its start or end. */
    fun url(input: String): String? {
        val t = input.trim()
        val name: String
        val rest: String
        if (t.startsWith("!")) {
            val after = t.substring(1)
            val sp = after.indexOfFirst { it.isWhitespace() }
            name = if (sp < 0) after else after.substring(0, sp)
            rest = if (sp < 0) "" else after.substring(sp + 1)
        } else {
            val sp = t.indexOfLast { it.isWhitespace() }
            if (sp < 0) return null
            val last = t.substring(sp + 1)
            if (!last.startsWith("!")) return null
            name = last.substring(1)
            rest = t.substring(0, sp)
        }
        val b = ALL.firstOrNull { it.first == name.lowercase() } ?: return null
        val q = rest.trim()
        return if (q.isEmpty()) b.third else b.second.replace("%s", URLEncoder.encode(q, "UTF-8"))
    }
}
