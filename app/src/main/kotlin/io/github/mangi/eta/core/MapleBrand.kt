package io.github.mangi.eta.core

/**
 * Maple Code 的品牌与 Maple_AI 服务入口。界面与数据层都从这里取名称和地址，
 * 更换域名或入口时只改这一处。
 */
object MapleBrand {
    const val APP_NAME = "Maple Code"
    const val SERVICE_NAME = "Maple_AI"
    const val SOURCE_URL = "https://github.com/FengQiuFQ/Maple_Code"
    const val ETA_SOURCE_URL = "https://github.com/Mangi-11/Eta"
    const val DSH_GO_SOURCE_URL = "https://github.com/ccch1mneyyy/dsh-Go"
    const val WIRELESS_DEBUGGING_SOURCE_URL = "https://github.com/wangzan101/Mika"

    /** 账户、余额、密钥等管理接口所在站点。 */
    const val ACCOUNT_BASE_URL = "https://mapleai.dev"

    /** 推理入口；各协议在其下分路径。 */
    const val API_BASE_URL = "https://api.mapleai.dev"

    /** OpenAI 兼容协议的 Base URL。 */
    const val OPENAI_BASE_URL = "$API_BASE_URL/v1"

    // 以下路径与 Maple_AI 网站前端的路由一致（/pricing、/connect、/dashboard、/wallet、/about）。
    const val PRICING_URL = "$ACCOUNT_BASE_URL/pricing"
    const val CONNECT_GUIDE_URL = "$ACCOUNT_BASE_URL/connect"
    const val CONSOLE_URL = "$ACCOUNT_BASE_URL/dashboard"
    const val WALLET_URL = "$ACCOUNT_BASE_URL/wallet"
    const val SUPPORT_URL = "$ACCOUNT_BASE_URL/about"
    const val TERMS_URL = "$ACCOUNT_BASE_URL/legal/terms"
    const val ACCEPTABLE_USE_URL = "$ACCOUNT_BASE_URL/legal/aup"

    /** 官方 Telegram 频道的用户名：关于页的频道入口；T3 宣布了新版本但没给出可用下载地址时也打开这里。 */
    const val TELEGRAM_CHANNEL = "MapleAutumn"
    const val TELEGRAM_CHANNEL_URL = "https://t.me/$TELEGRAM_CHANNEL"

    /** 已安装 Telegram 时直接在客户端里打开频道。 */
    const val TELEGRAM_CHANNEL_APP_URI = "tg://resolve?domain=$TELEGRAM_CHANNEL"

    /** 账户接口与推理请求共用的客户端标识。 */
    const val USER_AGENT = "Maple_Code"

    /**
     * 内置 Maple_AI 模型服务商的固定 ID。未登录时用户可以手填 API Key；
     * 登录后账户层把推理密钥与模型目录写进同一个服务商，不另建一份。
     */
    const val PROVIDER_ID = "maple-ai"

    /** 账户在服务端自动创建的推理密钥名称前缀，便于用户在控制台识别。 */
    const val ACCOUNT_TOKEN_NAME_PREFIX = "Maple_Code / "
}
