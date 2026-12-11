package io.github.mangi.eta.ui.screenshots

import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** SDK 36 的软件截图画布没有 Shader 能力；仅修正 MIUIX 的能力判断，保留其真实回退绘制。 */
@Implements(
    className = "top.yukonga.miuix.kmp.material.RuntimeShader_androidKt",
    isInAndroidSdk = false,
)
class SoftwareRuntimeShaderSupportShadow {
    companion object {
        @JvmStatic
        @Implementation
        fun isRuntimeShaderSupported(): Boolean = false
    }
}
