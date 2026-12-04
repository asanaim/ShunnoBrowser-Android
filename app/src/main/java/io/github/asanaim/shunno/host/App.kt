package io.github.asanaim.shunno.host

import android.app.Application
import android.os.Handler
import android.os.Looper
import io.github.asanaim.shunno.core.HttpsPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.lang.ref.WeakReference
import java.security.SecureRandom

/** Process wide services shared by every window (as the Windows host shares them across windows). */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    lateinit var store: Store private set
    lateinit var blocker: Blocker private set
    lateinit var downloads: Downloads private set
    lateinit var passwords: Passwords private set
    lateinit var permissions: Permissions private set
    lateinit var scripts: UserScripts private set
    lateinit var updater: Updater private set
    val https = HttpsPolicy()

    /** Per launch secret the page script prefixes to its messages (Windows `ipc_token`). */
    val ipcToken: String = randomHex(16)
    /** Per launch seed for fingerprint noise (Windows `fp_session_key`). */
    val fpSession: String = randomHex(8)

    private val windows = ArrayList<WeakReference<MainActivity>>()
    private var nextWindowKey = 1L

    override fun onCreate() {
        super.onCreate()
        Diag.init(this)
        MediaJobs.appContext = this
        YouTubeResolver.solver = JsSolver(this)
        store = Store(this)
        blocker = Blocker(this, scope, ::refreshAll)
        downloads = Downloads(this, store, scope, ::refreshAll)
        passwords = Passwords(this)
        permissions = Permissions(filesDir)
        scripts = UserScripts(filesDir)
        updater = Updater(this, scope, ::refreshAll)
        https.enabled = store.global.httpsOnly
        downloads.setSpeedLimit(store.global.speedLimitBps)
        blocker.start()
        // Automatic update check at most once a day (docs/DEPLOYMENT.md), not on every start.
        val prefs = getSharedPreferences("updater", MODE_PRIVATE)
        if (store.global.autoUpdate && System.currentTimeMillis() - prefs.getLong("last_check", 0) > 24 * 3600_000L) {
            main.postDelayed({
                prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
                updater.check()
            }, 20_000)
        }
    }

    fun register(a: MainActivity): Long {
        windows.removeAll { it.get() == null }
        windows.add(WeakReference(a))
        return nextWindowKey++
    }

    fun unregister(a: MainActivity) {
        windows.removeAll { it.get() == null || it.get() === a }
    }

    fun liveWindows(): List<MainActivity> = windows.mapNotNull { it.get() }.filter { !it.isFinishing && !it.isDestroyed }

    /** Re-renders every window's toolbar (coalesced per window). */
    fun refreshAll() {
        main.post { liveWindows().forEach { it.requestRender() } }
    }

    companion object {
        fun randomHex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
