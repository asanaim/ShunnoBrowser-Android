package io.github.asanaim.shunno.core.filter

/** Same catalog as the Windows edition. No free URL entry, so a list cannot point anywhere else. */
object FilterCatalog {
    data class ListInfo(val id: String, val name: String, val group: String, val url: String, val defaultOn: Boolean)

    val LISTS: List<ListInfo> = listOf(
        ListInfo("easylist", "EasyList", "Ads", "https://easylist.to/easylist/easylist.txt", true),
        ListInfo("ubo-filters", "uBlock filters", "Ads", "https://ublockorigin.github.io/uAssets/filters/filters.txt", false),
        ListInfo("peter-lowe", "Peter Lowe’s Ad and tracking server list", "Ads", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext", false),
        ListInfo("easyprivacy", "EasyPrivacy", "Privacy", "https://easylist.to/easylist/easyprivacy.txt", true),
        ListInfo("ubo-privacy", "uBlock filters: Privacy", "Privacy", "https://ublockorigin.github.io/uAssets/filters/privacy.txt", false),
        ListInfo("ubo-badware", "uBlock filters: Badware risks", "Security", "https://ublockorigin.github.io/uAssets/filters/badware.txt", false),
        ListInfo("cookies", "EasyList Cookie List", "Annoyances", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", false),
        ListInfo("social", "Fanboy’s Social Blocking List", "Annoyances", "https://easylist.to/easylist/fanboy-social.txt", false),
        ListInfo("annoyance", "Fanboy’s Annoyance List", "Annoyances", "https://easylist.to/easylist/fanboy-annoyance.txt", false),
        ListInfo("indianlist", "IndianList (Bengali, Hindi and more)", "Regional", "https://easylist-downloads.adblockplus.org/indianlist.txt", false),
        ListInfo("ubo-unbreak", "uBlock filters: Unbreak", "Fixes", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", false),
    )

    val UPDATE_INTERVALS_DAYS: List<Int> = listOf(1, 4, 7, 14)
    const val MAX_LIST_BYTES: Int = 30 * 1024 * 1024
    const val MAX_USER_BYTES: Int = 1024 * 1024

    fun byId(id: String): ListInfo? = LISTS.firstOrNull { it.id == id }

    /**
     * The enabled list that already contains [id], or null. Fanboy's Annoyance List includes the
     * EasyList Cookie List and Fanboy's Social Blocking List (easylist.to), so with it on those two
     * are neither downloaded nor compiled (Windows v2.45.0).
     */
    fun includedIn(id: String, enabled: Collection<String>): String? =
        if ((id == "cookies" || id == "social") && "annoyance" in enabled) "annoyance" else null
}
