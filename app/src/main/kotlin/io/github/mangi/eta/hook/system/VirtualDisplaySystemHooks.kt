package io.github.mangi.eta.hook.system

import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.view.Display
import io.github.libxposed.api.XposedModule
import io.github.mangi.eta.agent.virtualdisplay.CanvasRoutingPolicy
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayPlatform
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.hook.support.HookInstallation
import io.github.mangi.eta.hook.support.HookRegistrar
import io.github.mangi.eta.hook.support.HookSupport
import io.github.mangi.eta.core.ModuleConfig
import io.github.mangi.eta.core.ModuleLogger
import java.util.concurrent.ConcurrentHashMap

/**
 * 在 system_server 为 Maple_Code 自身的后台虚拟屏授予 SYSTEM_UID 所有权、受信任显示标志、
 * 隐藏软键盘策略（DISPLAY_IME_POLICY_HIDE）与跨应用 Activity 启动放行。
 *
 * 严格限制调用方包名与虚拟屏名称（EtaAgentVirtualDisplay），不对其他应用开放权限。
 */
internal object VirtualDisplaySystemHooks {

    private const val DMS_CLASS = "com.android.server.display.DisplayManagerService"
    private const val DMS_BINDER_CLASS = "com.android.server.display.DisplayManagerService\$BinderService"
    private const val ATMS_CLASS = "com.android.server.wm.ActivityTaskManagerService"
    private const val ATS_CLASS = "com.android.server.wm.ActivityTaskSupervisor"

    private val activeEtaDisplayCreation = ThreadLocal.withInitial { false }
    private val activeEtaDisplayIds = ConcurrentHashMap.newKeySet<Int>()
    private val activeEtaDisplayTokens = ConcurrentHashMap<IBinder, Int>()
    @Volatile private var legacyFocusInstalled = false
    @Volatile private var displayInputInstalled = false

    fun install(
        module: XposedModule,
        rootLogger: ModuleLogger,
        classLoader: ClassLoader,
    ): HookInstallation {
        val hooks = HookRegistrar(module, rootLogger, "VirtualDisplay")
        return hooks.install {
            installDisplayManagerHooks(module, hooks, classLoader)
            if (Build.VERSION.SDK_INT == 33) installLegacyDisplayFocusHooks(hooks, classLoader)
            installCrossAppLaunchHooks(hooks, classLoader)
            installTaskMoveHooks(hooks, classLoader)
            installDisplayInputHooks(hooks, classLoader)
        }
    }

    private fun installDisplayManagerHooks(module: XposedModule, hooks: HookRegistrar, classLoader: ClassLoader) {
        val dmsClass = HookSupport.findClassOrNull(classLoader, DMS_CLASS)
        val binderClass = HookSupport.findClassOrNull(classLoader, DMS_BINDER_CLASS)
        val createMethod = binderClass?.let { clazz ->
            HookSupport.findDeclaredMethods(clazz, makeAccessible = true) { method ->
                method.name == "createVirtualDisplay" &&
                    method.parameterCount >= 4 &&
                    method.parameterTypes[0].name == "android.hardware.display.VirtualDisplayConfig" &&
                    method.parameterTypes[3] == String::class.java
            }.firstOrNull()
        }
        if (dmsClass == null || binderClass == null || createMethod == null) {
            hooks.missing(
                id = "system.virtual-display-create",
                description = "DisplayManagerService.createVirtualDisplay",
                detail = "未找到 DisplayManagerService\$BinderService.createVirtualDisplay",
            )
            return
        }
        val releaseMethod = HookSupport.findDeclaredMethods(binderClass, makeAccessible = true) { method ->
            method.name == "releaseVirtualDisplay" && method.parameterCount == 1 &&
                method.parameterTypes[0] == createMethod.parameterTypes[1]
        }.firstOrNull()
        if (releaseMethod == null) {
            hooks.missing(
                id = "system.virtual-display-release",
                description = "DisplayManagerService.releaseVirtualDisplay",
                detail = "未找到虚拟屏创建失败后的回收入口",
            )
            return
        }
        val releaseInvoker = module.getInvoker(releaseMethod)
        hooks.intercept(
            id = "system.virtual-display-release",
            executable = releaseMethod,
            description = "DisplayManagerService\$BinderService.releaseVirtualDisplay",
        ) { chain ->
            val result = chain.proceed()
            (chain.args.firstOrNull() as? IInterface)?.asBinder()
                ?.let { activeEtaDisplayTokens.remove(it) }?.let(activeEtaDisplayIds::remove)
            result
        }

        hooks.intercept(
            id = "system.virtual-display-create",
            executable = createMethod,
            description = "DisplayManagerService\$BinderService.createVirtualDisplay",
        ) { chain ->
            if (!Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED)) {
                return@intercept chain.proceed()
            }
            val args = chain.args.toMutableList()
            val config = args.getOrNull(0) ?: return@intercept chain.proceed()
            val packageName = args.getOrNull(3) as? String
            val isEta = (packageName == ModuleConfig.ETA_PACKAGE || packageName == "android") &&
                VirtualDisplayPlatform.configurationName(config) == CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME
            if (!isEta) {
                return@intercept chain.proceed()
            }
            if (Binder.getCallingUid() !in setOf(0, 1000) && !displayInputInstalled) return@intercept Display.INVALID_DISPLAY
            val upgraded = VirtualDisplayPlatform.upgradeConfiguration(config)
            args[0] = upgraded
            args[3] = "android"
            activeEtaDisplayCreation.set(true)
            val identityToken = Binder.clearCallingIdentity()
            try {
                val result = chain.proceed(args.toTypedArray())
                if (result is Int && CanvasRoutingPolicy.isVirtualDisplay(result)) {
                    if (Build.VERSION.SDK_INT == 33) {
                        val compatible = runCatching {
                            val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)
                            val root = HookSupport.getFieldValue(wm, "mRoot") ?: return@runCatching false
                            val globalLock = HookSupport.getFieldValue(wm, "mGlobalLock") ?: return@runCatching false
                            synchronized(globalLock) { legacyFocusInstalled && LegacyVirtualDisplayFocus.prepare(root, activeEtaDisplayIds.toSet() + result) != null }
                        }.getOrDefault(false)
                        if (!compatible) {
                            releaseInvoker.invoke(chain.thisObject, args[1])
                            return@intercept Display.INVALID_DISPLAY
                        }
                    }
                    val imeResult = applyDisplayImePolicyHide(result)
                    if (!imeResult.ok) {
                        try {
                            releaseInvoker.invoke(chain.thisObject, args[1])
                        } catch (exception: Exception) {
                            hooks.logger.warn("Virtual display cleanup failed: type=${exception.javaClass.simpleName}")
                        }
                        hooks.logger.warn(
                            "Virtual display rejected: code=DISPLAY_IME_ISOLATION_UNAVAILABLE " +
                                "reason=${imeResult.reason} actualPolicy=${imeResult.actualPolicy} " +
                                "errorType=${imeResult.errorType}",
                        )
                        return@intercept Display.INVALID_DISPLAY
                    }
                    activeEtaDisplayIds.add(result)
                    (args.getOrNull(1) as? IInterface)?.asBinder()?.let { activeEtaDisplayTokens[it] = result }
                }
                result
            } finally {
                Binder.restoreCallingIdentity(identityToken)
                activeEtaDisplayCreation.set(false)
            }
        }

        val checkPermMethod = HookSupport.findDeclaredMethods(dmsClass, makeAccessible = true) { method ->
            method.name == "checkCallingPermission" &&
                method.parameterCount == 2 &&
                method.parameterTypes[0] == String::class.java &&
                method.parameterTypes[1] == String::class.java &&
                method.returnType == Boolean::class.javaPrimitiveType
        }.firstOrNull()

        if (checkPermMethod != null) {
            hooks.intercept(
                id = "system.virtual-display-permission",
                executable = checkPermMethod,
                description = "DisplayManagerService.checkCallingPermission",
            ) { chain ->
                if (activeEtaDisplayCreation.get() == true) {
                    true
                } else {
                    chain.proceed()
                }
            }
        }
    }

    /** API 33 lacks per-display focus flags; scope the equivalent routing to our registered displays. */
    private fun installLegacyDisplayFocusHooks(hooks: HookRegistrar, classLoader: ClassLoader) {
        val rootClass = HookSupport.findClassOrNull(classLoader, "com.android.server.wm.RootWindowContainer") ?: return
        val updateFocus = HookSupport.findMethod(rootClass, "updateFocusedWindowLocked",
            Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!) ?: return
        legacyFocusInstalled = hooks.intercept(
            id = "system.virtual-display-legacy-top-focus",
            executable = updateFocus,
            description = "RootWindowContainer.updateFocusedWindowLocked(API 33)",
        ) { chain ->
            val root = chain.thisObject ?: return@intercept chain.proceed()
            val traversal = LegacyVirtualDisplayFocus.prepare(root, activeEtaDisplayIds.toSet())
                ?: return@intercept chain.proceed()
            traversal.update(chain.args[0] as Int, chain.args[1] as Boolean)
        } != null
    }

    /**
     * 放行虚拟屏内部的跨应用 Activity 启动（App A -> App B），避免 ActivityTaskSupervisor 因跨 UID 拦截导致崩溃。
     */
    private fun installCrossAppLaunchHooks(hooks: HookRegistrar, classLoader: ClassLoader) {
        val atsClass = HookSupport.findClassOrNull(classLoader, ATS_CLASS) ?: return
        val canPlaceMethods = HookSupport.findDeclaredMethods(atsClass, makeAccessible = true) { method ->
            method.name == "canPlaceEntityOnDisplay" &&
                method.parameterCount >= 3 &&
                method.parameterTypes[0] == Int::class.javaPrimitiveType &&
                method.returnType == Boolean::class.javaPrimitiveType
        }
        canPlaceMethods.forEachIndexed { index, method ->
            hooks.intercept(
                id = if (index == 0) "system.virtual-display-can-place" else "system.virtual-display-can-place-$index",
                executable = method,
                description = "ActivityTaskSupervisor.canPlaceEntityOnDisplay#$index",
            ) { chain ->
                val displayId = chain.args.getOrNull(0) as? Int ?: Display.DEFAULT_DISPLAY
                if (displayId in activeEtaDisplayIds) {
                    true
                } else {
                    chain.proceed()
                }
            }
        }
    }

    private fun applyDisplayImePolicyHide(displayId: Int): CanvasRoutingPolicy.ImePolicyCheckResult {
        return try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wms = wmgClass.getMethod("getWindowManagerService").invoke(null)
            CanvasRoutingPolicy.applyDisplayImePolicyHide(wms = wms, displayId = displayId)
        } catch (exception: Exception) {
            val cause = (exception as? java.lang.reflect.InvocationTargetException)?.cause ?: exception
            CanvasRoutingPolicy.ImePolicyCheckResult(
                ok = false,
                reason = "WMS_LOOKUP_EXCEPTION",
                errorType = cause.javaClass.simpleName,
            )
        }
    }

    private fun installTaskMoveHooks(hooks: HookRegistrar, classLoader: ClassLoader) {
        val atmsClass = HookSupport.findClassOrNull(classLoader, ATMS_CLASS) ?: return
        val moveMethod = HookSupport.findMethod(
            atmsClass,
            "moveRootTaskToDisplay",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        ) ?: return

        hooks.intercept(
            id = "system.virtual-display-move-task",
            executable = moveMethod,
            description = "ActivityTaskManagerService.moveRootTaskToDisplay",
        ) { chain ->
            val target = chain.thisObject
            val context = SystemServerContextResolver.resolve(target)
            val callingUid = Binder.getCallingUid()
            val isEtaCaller = context != null && runCatching {
                context.packageManager.getPackagesForUid(callingUid)
                    ?.any { it == ModuleConfig.ETA_PACKAGE } == true
            }.getOrDefault(false)
            if (!isEtaCaller) {
                return@intercept chain.proceed()
            }
            val token = Binder.clearCallingIdentity()
            try {
                chain.proceed()
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    /** Framework path uses exactly the same display-directed input as a shell helper. */
    private fun installDisplayInputHooks(hooks: HookRegistrar, classLoader: ClassLoader) {
        val type = HookSupport.findClassOrNull(classLoader, "com.android.server.input.InputManagerService") ?: return
        HookSupport.findDeclaredMethods(type, makeAccessible = true) { method ->
            method.name == "injectInputEventToTarget" && method.parameterCount == 3 &&
                android.view.InputEvent::class.java.isAssignableFrom(method.parameterTypes[0])
        }.forEach { method ->
            val installed = hooks.intercept(
                id = "system.virtual-display-input-${method.parameterCount}",
                executable = method,
                description = "InputManagerService.injectInputEventToTarget",
            ) { chain ->
                val event = chain.args.firstOrNull() as? android.view.InputEvent ?: return@intercept chain.proceed()
                val id = runCatching { event.javaClass.getMethod("getDisplayId").invoke(event) as Int }.getOrNull()
                if (id == null || id !in activeEtaDisplayIds || !Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED)) return@intercept chain.proceed()
                val context = SystemServerContextResolver.resolve(chain.thisObject)
                val uid = Binder.getCallingUid()
                if (context?.packageManager?.getPackagesForUid(uid)?.contains(ModuleConfig.ETA_PACKAGE) != true) return@intercept chain.proceed()
                if (event is android.view.KeyEvent && event.keyCode !in setOf(4, 66, 279)) return@intercept chain.proceed()
                val token = Binder.clearCallingIdentity()
                try { chain.proceed() } finally { Binder.restoreCallingIdentity(token) }
            }
            if (installed != null) displayInputInstalled = true
        }
    }
}
