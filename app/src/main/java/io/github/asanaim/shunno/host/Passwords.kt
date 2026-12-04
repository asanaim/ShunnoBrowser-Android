package io.github.asanaim.shunno.host

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.github.asanaim.shunno.core.Hosts
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Windows `passwords.rs` on Android. The vault is AES-256-GCM encrypted with a key held in the
 * Android Keystore (non exportable; Windows uses DPAPI). Showing or copying a password needs the
 * device lock (fingerprint, face or PIN), then stays unlocked for 120 seconds, as on Windows.
 */
class Passwords(context: Context) {
    class Cred(val id: Long, val origin: String, var username: String, var password: String)
    class Offer(val origin: String, val username: String, val password: String, val kind: String)

    private val file = AtomicFile(File(context.filesDir, "vault.bin"))
    private val creds = ArrayList<Cred>()
    private val never = HashSet<String>()
    private var nextId = 1L
    @Volatile var offer: Offer? = null
    @Volatile var status = ""
    @Volatile var csvPending = false
    @Volatile private var unlockedUntil = 0L
    /** The vault exists but could not be read: never overwrite it with an empty list. */
    private var loadFailed = false

    init {
        load()
    }

    fun isUnlocked() = unlockedUntil > System.currentTimeMillis()
    fun unlockFor(secs: Int) {
        unlockedUntil = System.currentTimeMillis() + secs * 1000L
    }

    fun views(): JSONArray = synchronized(this) {
        JSONArray().apply { creds.forEach { put(JSONObject().put("id", it.id).put("origin", it.origin).put("username", it.username)) } }
    }

    fun offerJson(): Any = offer?.let { JSONObject().put("origin", it.origin).put("username", it.username).put("kind", it.kind) } ?: JSONObject.NULL

    fun offerKind(origin: String, user: String, pass: String): String? = synchronized(this) {
        if (pass.isEmpty() || never.any { sameSite(it, origin) }) return null
        val c = creds.firstOrNull { sameSite(it.origin, origin) && it.username == user }
        when {
            c == null -> "Save"
            c.password == pass -> null
            else -> "Update"
        }
    }

    fun accountsFor(origin: String): JSONArray = synchronized(this) {
        JSONArray().apply { creds.filter { sameSite(it.origin, origin) }.forEach { put(JSONObject().put("id", it.id).put("u", it.username)) } }
    }

    fun get(id: Long): Cred? = synchronized(this) { creds.firstOrNull { it.id == id } }

    fun upsert(origin: String, user: String, pass: String) = synchronized(this) {
        val c = creds.firstOrNull { sameSite(it.origin, origin) && it.username == user }
        if (c != null) c.password = pass else creds.add(Cred(nextId++, origin, user, pass))
        save()
    }

    fun addNever(origin: String) = synchronized(this) {
        never.add(origin)
        save()
    }

    fun remove(id: Long) = synchronized(this) {
        if (creds.removeAll { it.id == id }) save()
    }

    fun edit(id: Long, user: String, pass: String): Boolean = synchronized(this) {
        val c = creds.firstOrNull { it.id == id } ?: return false
        if (pass.isEmpty() || creds.any { it.id != id && sameSite(it.origin, c.origin) && it.username == user }) return false
        c.username = user.take(256)
        c.password = pass
        save()
        true
    }

    /** Chrome, Edge, Firefox and Bitwarden CSV exports (header row with url, username, password). */
    fun importCsv(text: String): Triple<Int, Int, Int> = synchronized(this) {
        val rows = parseCsv(text)
        if (rows.isEmpty()) throw IllegalArgumentException("That file is not a password CSV.")
        val head = rows[0].map { it.trim().lowercase() }
        val iu = head.indexOfFirst { it == "url" || it == "login_uri" || it == "website" }
        val iuser = head.indexOfFirst { it == "username" || it == "login_username" || it == "user" }
        val ip = head.indexOfFirst { it == "password" || it == "login_password" }
        if (iu < 0 || iuser < 0 || ip < 0) throw IllegalArgumentException("The CSV needs url, username and password columns.")
        var a = 0
        var u = 0
        var sk = 0
        for (r in rows.drop(1)) {
            val origin = originOf(r.getOrNull(iu) ?: "")
            val pass = r.getOrNull(ip) ?: ""
            if (origin == null || pass.isEmpty()) {
                sk++
                continue
            }
            val user = (r.getOrNull(iuser) ?: "").take(256)
            val c = creds.firstOrNull { sameSite(it.origin, origin) && it.username == user }
            when {
                c == null -> { creds.add(Cred(nextId++, origin, user, pass)); a++ }
                c.password != pass -> { c.password = pass; u++ }
                else -> sk++
            }
        }
        save()
        Triple(a, u, sk)
    }

    private fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val f = StringBuilder()
        var q = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (q) {
                if (ch == '"' && i + 1 < text.length && text[i + 1] == '"') { f.append('"'); i++ } else if (ch == '"') q = false else f.append(ch)
            } else when (ch) {
                '"' -> q = true
                ',' -> { row.add(f.toString()); f.clear() }
                '\n' -> { row.add(f.toString()); f.clear(); rows.add(row); row = ArrayList() }
                '\r' -> Unit
                else -> f.append(ch)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row.add(f.toString()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    // ---- storage ----

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun load() {
        loadFailed = false
        if (!file.baseFile.exists()) return
        creds.clear()
        never.clear()
        try {
            val data = file.readFully()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            val o = JSONObject(String(c.doFinal(data, 12, data.size - 12)))
            val a = o.getJSONArray("creds")
            for (i in 0 until a.length()) a.getJSONObject(i).let { creds.add(Cred(it.getLong("id"), it.getString("origin"), it.getString("u"), it.getString("p"))) }
            o.optJSONArray("never")?.let { n -> for (i in 0 until n.length()) never.add(n.getString(i)) }
            nextId = (creds.maxOfOrNull { it.id } ?: 0) + 1
        } catch (e: Exception) {
            creds.clear()
            never.clear()
            loadFailed = true
            status = "The password vault could not be opened on this device."
        }
    }

    /**
     * Before writing: a vault that failed to open (for example a passing key store error at start)
     * is read again. If it still cannot be read it is moved aside as vault-unreadable-<time>.bin, never
     * overwritten, and the new vault starts with what is being saved now.
     */
    private fun prepareWrite(): Boolean {
        if (!loadFailed) return true
        val pending = creds.toList() to never.toSet()
        load()
        if (!loadFailed) {
            // The old vault opened after all: keep its entries and add the new ones.
            pending.first.filter { p -> creds.none { it.origin == p.origin && it.username == p.username } }.forEach { creds.add(Cred(nextId++, it.origin, it.username, it.password)) }
            never.addAll(pending.second)
            return true
        }
        val aside = File(file.baseFile.parentFile, "vault-unreadable-${System.currentTimeMillis()}.bin")
        if (!file.baseFile.renameTo(aside)) return false
        creds.clear()
        creds.addAll(pending.first)
        never.addAll(pending.second)
        loadFailed = false
        status = "The old password vault could not be opened; it was kept as ${aside.name} and a new vault was started."
        return true
    }

    private fun save() {
        if (!prepareWrite()) return
        val o = JSONObject()
            .put("creds", JSONArray().apply { creds.forEach { put(JSONObject().put("id", it.id).put("origin", it.origin).put("u", it.username).put("p", it.password)) } })
            .put("never", JSONArray(never.toList()))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val body = c.doFinal(o.toString().toByteArray())
        val out = file.startWrite()
        try {
            out.write(c.iv)
            out.write(body)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    companion object {
        private const val ALIAS = "shunno-vault"

        fun originOf(url: String): String? {
            val s = Hosts.schemeOf(url.trim()) ?: return null
            if (s != "http" && s != "https") return null
            val host = Hosts.hostOf(url.trim()) ?: return null
            // A non default port is part of the origin (localhost:3000 and localhost:8080 are different apps).
            // The port from the authority alone: an unescaped character in the query or fragment
            // would make the whole address unparsable and the port would be lost.
            val authority = url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
            val port = Regex(":(\\d{1,5})$").find(authority)?.groupValues?.get(1)?.toInt() ?: -1
            val h = if (host.contains(':')) "[$host]" else host
            return if (port == -1 || (s == "https" && port == 443) || (s == "http" && port == 80)) "$s://$h" else "$s://$h:$port"
        }

        fun sameSite(a: String, b: String) = a.replaceFirst("://www.", "://") == b.replaceFirst("://www.", "://")
    }
}
