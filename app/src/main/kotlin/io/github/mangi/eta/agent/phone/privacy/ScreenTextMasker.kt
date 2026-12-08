package io.github.mangi.eta.agent.phone.privacy

/**
 * 屏幕文字送往模型前的打码：
 * - 银行卡号：13–19 位数字（可带空格或连字符分组），Luhn 校验通过才算，保留末 4 位；
 * - 中国大陆身份证号：18 位，按 GB 11643 加权校验码校验通过才算，只保留首尾各 1 位；
 * - 验证码：同一段文字或所在输入框的提示、资源名里出现验证码字样时，其中 4–8 位的数字串整体替换。
 * 密码框的内容在采集时就不读取，见 [maskNode]。
 */
internal object ScreenTextMasker {
    const val MASK = '•'

    private val CARD_CANDIDATE = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])")
    private val ID_CANDIDATE = Regex("(?<![0-9A-Za-z])[0-9]{17}[0-9Xx](?![0-9A-Za-z])")
    private val CODE_CANDIDATE = Regex("(?<![0-9])[0-9]{4,8}(?![0-9])")
    private val CODE_CONTEXT = Regex(
        "验证码|驗證碼|校验码|校驗碼|动态码|動態碼|动态密码|短信码|确认码|確認碼|激活码|安全码|" +
            "verification|verify code|one[- ]time|otp|passcode|security code|auth(?:entication)? code|login code|2fa",
        RegexOption.IGNORE_CASE,
    )

    /** 单个节点：密码框不读内容；其余文字、说明与提示语各自打码，验证码按节点上下文判断。 */
    fun maskNode(
        text: String,
        desc: String,
        hint: String,
        viewId: String,
        password: Boolean,
    ): Triple<String, String, String> {
        if (password) return Triple("", desc.let(::mask), hint.let(::mask))
        val context = "$hint $viewId $desc"
        return Triple(mask(text, context), mask(desc, context), mask(hint))
    }

    fun mask(text: String, context: String = ""): String {
        if (text.isEmpty() || text.none(Char::isDigit)) return text
        var result = maskIds(text)
        result = maskCards(result)
        if (CODE_CONTEXT.containsMatchIn(result) || CODE_CONTEXT.containsMatchIn(context)) {
            result = CODE_CANDIDATE.replace(result) { match -> MASK.toString().repeat(match.value.length) }
        }
        return result
    }

    private fun maskCards(text: String): String = CARD_CANDIDATE.replace(text) { match ->
        val digits = match.value.filter(Char::isDigit)
        if (digits.length in 13..19 && luhnValid(digits)) {
            buildString {
                var kept = 0
                // 从尾部保留 4 位数字，其余数字替换，分隔符原样保留，位数与分组不变。
                for (ch in match.value.reversed()) {
                    if (ch.isDigit()) {
                        append(if (kept < 4) ch else MASK)
                        kept++
                    } else {
                        append(ch)
                    }
                }
            }.reversed()
        } else {
            match.value
        }
    }

    private fun maskIds(text: String): String = ID_CANDIDATE.replace(text) { match ->
        val value = match.value
        if (mainlandIdValid(value)) value.first() + MASK.toString().repeat(value.length - 2) + value.last() else value
    }

    fun luhnValid(digits: String): Boolean {
        if (digits.isEmpty() || digits.any { !it.isDigit() }) return false
        var sum = 0
        var double = false
        for (index in digits.indices.reversed()) {
            var value = digits[index] - '0'
            if (double) {
                value *= 2
                if (value > 9) value -= 9
            }
            sum += value
            double = !double
        }
        return sum % 10 == 0
    }

    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    fun mainlandIdValid(id: String): Boolean {
        if (id.length != 18) return false
        val body = id.substring(0, 17)
        if (body.any { !it.isDigit() }) return false
        val month = id.substring(10, 12).toIntOrNull() ?: return false
        val day = id.substring(12, 14).toIntOrNull() ?: return false
        if (month !in 1..12 || day !in 1..31) return false
        val sum = body.indices.sumOf { (body[it] - '0') * ID_WEIGHTS[it] }
        return ID_CHECK[sum % 11] == id.last().uppercaseChar()
    }

    /** 输入目标是否是验证码框：看提示语、资源名与说明。 */
    fun looksLikeCodeField(hint: String, viewId: String, desc: String): Boolean =
        CODE_CONTEXT.containsMatchIn("$hint $viewId $desc")
}
