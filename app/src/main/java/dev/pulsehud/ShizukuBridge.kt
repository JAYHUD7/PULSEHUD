package dev.pulsehud

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArraySet

/** Process-wide link to the Shizuku shell service. All methods are thread-safe. */
object ShizukuBridge {
    enum class State { NOT_RUNNING, UNSUPPORTED, NEEDS_PERMISSION, CONNECTING, CONNECTED }

    const val REQUEST_CODE = 7301

    @Volatile private var shell: IShellService? = null
    @Volatile private var binding = false
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) shell = IShellService.Stub.asInterface(binder)
            notifyChanged()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shell = null; binding = false
            notifyChanged()
        }
    }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky { notifyChanged() }
        Shizuku.addBinderDeadListener { shell = null; binding = false; notifyChanged() }
        Shizuku.addRequestPermissionResultListener { _, _ -> notifyChanged() }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun notifyChanged() = main.post { listeners.forEach { it() } }

    private fun binderAlive() = try { Shizuku.pingBinder() } catch (_: Throwable) { false }

    fun state(): State {
        if (!binderAlive()) return State.NOT_RUNNING
        return try {
            when {
                Shizuku.isPreV11() -> State.UNSUPPORTED
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.NEEDS_PERMISSION
                shell != null -> State.CONNECTED
                else -> State.CONNECTING
            }
        } catch (_: Throwable) { State.NOT_RUNNING }
    }

    fun requestPermission() {
        try { if (binderAlive()) Shizuku.requestPermission(REQUEST_CODE) } catch (_: Throwable) {}
    }

    fun isConnected() = shell != null

    /** Binds the shell service if Shizuku is up and permission is granted. Cheap no-op otherwise. */
    fun ensureBound() {
        if (shell != null || binding) return
        if (state() != State.CONNECTING) return
        binding = true
        main.post {
            try { Shizuku.bindUserService(args, conn) } catch (_: Throwable) { binding = false }
        }
    }

    fun unbind() {
        val wasBound = shell != null || binding
        shell = null; binding = false
        if (wasBound) main.post {
            try { Shizuku.unbindUserService(args, conn, true) } catch (_: Throwable) {}
        }
    }

    /** Runs a shell command as the shell uid, or returns null if not connected. */
    fun exec(cmd: String): String? {
        val s = shell ?: return null
        return try { s.exec(cmd) } catch (_: Throwable) { shell = null; null }
    }
}
