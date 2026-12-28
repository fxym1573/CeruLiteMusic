package com.cerulite.music.data.plugin.v3

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object V3SandboxManager {
    private var appContext: Context? = null
    private val sandboxes = ConcurrentHashMap<String, V3Sandbox>()
    // 启动时有播放解析和界面数据加载并发激活同一个插件；必须串行化并复用结果，
    // 否则会反复 destroy/activate，出现“很久才开始注册插件”和界面卡死。
    private val activationMutex = Mutex()

    // 激活是进程级单例资源，绝不能随任何界面（Compose/PlayerService）协程销毁而取消。
    // 整个“读文件+解析 descriptor+activate”都在这个应用级 scope 里跑，调用方取消不影响它。
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // 按 pluginId 去重进行中的激活：十几个界面数据加载同时进来时只读一次 2MB 源码、只激活一次。
    private val pendingActivations = ConcurrentHashMap<String, Deferred<V3Sandbox>>()

    fun initialize(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /**
     * 确保插件沙箱已激活，且激活过程完全脱离调用方作用域。
     *
     * @param loader 负责读源码、解析 descriptor 并完成沙箱激活的挂起块（在 appScope 内执行）。
     * 同一 pluginId 的并发调用共享同一个 Deferred，避免重复读取 2MB 源码导致疯狂 GC。
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun ensureActivated(pluginId: String, loader: suspend () -> V3Sandbox): V3Sandbox {
        sandboxes[pluginId]?.let { return it }
        pendingActivations[pluginId]?.let { return it.await() }
        // LAZY：只有成功占位的那个协程才真正启动，避免败者 finally 误删胜者的记录。
        lateinit var self: Deferred<V3Sandbox>
        val created = appScope.async(start = CoroutineStart.LAZY) {
            try {
                loader()
            } finally {
                pendingActivations.remove(pluginId, self)
            }
        }
        self = created
        val existing = pendingActivations.putIfAbsent(pluginId, created)
        // 等待激活完成不能随调用方(Compose/PlayerService)作用域取消，否则界面一重组
        // await() 就抛 ForgottenCoroutineScopeException，刷「激活失败 随界面销毁而取消」日志。
        // 激活本身是全局资源，调用方取消后仍应拿到已完成的结果（或真实错误）。
        return withContext(NonCancellable) {
            if (existing != null) existing.await() else {
                created.start()
                created.await()
            }
        }
    }

    suspend fun activate(descriptor: PluginDescriptor, code: String): V3Sandbox =
        // 界面销毁会取消调用方协程；激活是全局单例资源，不能被单个界面的生命周期取消，
        // 否则会出现「随界面销毁而取消」后沙箱被反复 destroy/重建，启动卡几十秒。
        withContext(NonCancellable) {
            activationMutex.withLock {
                // 已经有可用沙箱就直接复用；更新流程会先显式 destroy()，不会被这里挡住。
                sandboxes[descriptor.id]?.let { return@withLock it }
                val context = requireContext()
                val sandbox = V3Sandbox(context)
                sandboxes[descriptor.id] = sandbox
                try {
                    sandbox.activate(descriptor, code)
                    sandbox
                } catch (e: Exception) {
                    sandboxes.remove(descriptor.id, sandbox)
                    sandbox.destroy()
                    throw e
                }
            }
        }

    fun get(pluginId: String): V3Sandbox? = sandboxes[pluginId]

    suspend fun callProvider(pluginId: String, providerId: String, path: String, argsJson: String = "[]"): String {
        val sandbox = get(pluginId) ?: throw IllegalStateException("插件 $pluginId 尚未激活")
        return sandbox.callProvider(providerId, path, argsJson)
    }

    suspend fun callAction(pluginId: String, actionId: String, argsJson: String = "[]"): String {
        val sandbox = get(pluginId) ?: throw IllegalStateException("插件 $pluginId 尚未激活")
        return sandbox.callAction(actionId, argsJson)
    }

    suspend fun callImporter(pluginId: String, importerId: String, path: String, argsJson: String = "[]"): String {
        val sandbox = get(pluginId) ?: throw IllegalStateException("插件 $pluginId 尚未激活")
        return sandbox.callImporter(importerId, path, argsJson)
    }

    suspend fun callMv(pluginId: String, method: String, argsJson: String = "{}"): String {
        val sandbox = get(pluginId) ?: throw IllegalStateException("插件 $pluginId 尚未激活")
        return sandbox.callMv(method, argsJson)
    }

    suspend fun destroy(pluginId: String) {
        activationMutex.withLock {
            sandboxes.remove(pluginId)?.destroy()
        }
    }

    suspend fun destroyAll() {
        sandboxes.keys.toList().forEach { destroy(it) }
    }

    private fun requireContext(): Context =
        appContext ?: throw IllegalStateException("V3SandboxManager 尚未初始化")
}
