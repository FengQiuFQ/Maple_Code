package io.github.mangi.eta.agent.virtualdisplay

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.annotation.DoNotInline

/** Keeps API 34 display configuration calls out of the Android 13 app process. */
internal object VirtualDisplayPlatform {
    fun create(
        context: Context,
        surface: Surface,
        width: Int,
        height: Int,
        densityDpi: Int,
        systemBridge: Boolean = false,
    ): VirtualDisplay? {
        if (Build.VERSION.SDK_INT >= 34) {
            return Api34.create(context, surface, width, height, densityDpi, systemBridge)
        }
        val manager = context.getSystemService(DisplayManager::class.java) ?: return null
        return manager.createVirtualDisplay(
            CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME, width, height, densityDpi, surface,
            CanvasRoutingPolicy.trustedInteractiveFlags(Build.VERSION.SDK_INT),
        )
    }

    fun configurationName(config: Any?): String? = runCatching {
        config?.javaClass?.getMethod("getName")?.invoke(config) as? String
    }.getOrNull()

    /** VirtualDisplayConfig exists as a hidden class on API 33; system_server can use its builder. */
    fun upgradeConfiguration(config: Any): Any = runCatching {
        if (Build.VERSION.SDK_INT >= 34) return@runCatching Api34.upgrade(config)
        val type = config.javaClass
        fun read(name: String): Any? = type.getMethod(name).invoke(config)
        val builderType = Class.forName(type.name + "\$Builder", true, type.classLoader)
        val integer = Int::class.javaPrimitiveType!!
        val builder = builderType.getConstructor(String::class.java, integer, integer, integer)
            .newInstance(read("getName"), read("getWidth"), read("getHeight"), read("getDensityDpi"))
        read("getSurface")?.let { builderType.getMethod("setSurface", Surface::class.java).invoke(builder, it) }
        builderType.getMethod("setFlags", integer).invoke(
            builder, (read("getFlags") as Int) or CanvasRoutingPolicy.trustedInteractiveFlags(Build.VERSION.SDK_INT),
        )
        builderType.getMethod("build").invoke(builder)
    }.getOrDefault(config)

    @RequiresApi(34)
    private object Api34 {
        @Suppress("WrongConstant")
        @DoNotInline
        fun create(context: Context, surface: Surface, width: Int, height: Int, densityDpi: Int, systemBridge: Boolean): VirtualDisplay? {
            val config = VirtualDisplayConfig.Builder(CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME, width, height, densityDpi)
                .setSurface(surface)
                .setFlags(CanvasRoutingPolicy.TRUSTED_INTERACTIVE_FLAGS)
                .build()
            if (systemBridge) {
                val globalType = Class.forName("android.hardware.display.DisplayManagerGlobal")
                val global = globalType.getMethod("getInstance").invoke(null)
                val create = globalType.methods.firstOrNull {
                    it.name == "createVirtualDisplay" && it.parameterCount >= 3 &&
                        it.parameterTypes[0] == Context::class.java &&
                        it.parameterTypes[2] == VirtualDisplayConfig::class.java
                }
                if (create != null) {
                    val args = arrayOfNulls<Any?>(create.parameterCount)
                    args[0] = context
                    args[2] = config
                    return create.invoke(global, *args) as? VirtualDisplay
                }
            }
            return context.getSystemService(DisplayManager::class.java)?.createVirtualDisplay(config)
        }

        @Suppress("WrongConstant")
        @DoNotInline
        fun upgrade(value: Any): VirtualDisplayConfig {
            val config = value as VirtualDisplayConfig
            return VirtualDisplayConfig.Builder(config.name, config.width, config.height, config.densityDpi).apply {
                config.surface?.let(::setSurface)
                setFlags(config.flags or CanvasRoutingPolicy.TRUSTED_INTERACTIVE_FLAGS)
                if (config.requestedRefreshRate > 0f) setRequestedRefreshRate(config.requestedRefreshRate)
            }.build()
        }
    }
}
