package io.github.mangi.eta.data.account

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapleServiceErrorsTest {
    @Test
    fun registrationValidatorUsesTheSameReasonAsLocalValidation() {
        val failure = "Invalid input Key: 'User.Password' Error:Field validation for 'Password' failed on the 'min' tag"
        assertEquals("密码至少需要 8 个字符", message("""{"success":false,"message":"$failure"}"""))
        assertEquals(
            MapleRegistrationIssue.check("Maple", "1234567")?.message(),
            message("""{"message_key":"Invalid input {{error}}","message_params":{"error":"$failure"}}"""),
        )
        val both = "Key: 'User.Username' Error:Field validation for 'Username' failed on the 'max' tag\\n" +
            "Key: 'User.Password' Error:Field validation for 'Password' failed on the 'max' tag"
        assertEquals("用户名最多 20 个字符\n密码最多 128 个字符", message("""{"code":"INVALID_REQUEST","message":"$both"}"""))
    }

    @Test
    fun eachAccountFailureRetainsItsOwnCause() {
        assertEquals("验证码有误或已过期", message("""{"message_key":"Verification code is incorrect or has expired"}"""))
        assertEquals("该邮箱已被使用", message("""{"error":{"code":"EMAIL_ALREADY_TAKEN","message":"Invalid parameters"}}"""))
        assertEquals("该用户名已被使用或曾被删除，请换一个用户名", message("""{"data":{"message":"Username already exists or has been deleted"}}"""))
        assertEquals("暂不支持该邮箱，请换一个邮箱地址", message(
            """{"code":"EMAIL_ADDRESS_REJECTED","message":"This email address is not allowed by the administrator's email policy."}""",
        ))
        assertEquals("用户名或密码错误，或账户已停用", message("""{"message":"Username or password is incorrect, or user has been banned"}"""))
        assertEquals("用户名或密码错误", message("""{"code":"AUTH_INVALID_CREDENTIALS","message":"Unauthorized"}"""))
        assertEquals(MapleAccountMessages.sessionExpired(), message("""{"code":"AUTH_SESSION_REVOKED"}"""))
        assertEquals(MapleAccountMessages.bindingError("token_disabled"), message("""{"code":"token_disabled","message":"Invalid parameters"}"""))
        assertEquals("请完成验证后重试本次操作。", message("""{"message":"Turnstile token is empty"}"""))
    }

    @Test
    fun paymentKeepsLimitsAndAnUnresolvedOrderTakesPrecedence() {
        fun payment(json: String) = MapleAccountWire.paymentFailure(requireNotNull(MapleAccountWire.root(json)))
        assertEquals(MapleAccountMessages.amountBelowMinimum(10), payment(
            """{"code":"payment_request_failed","message":"error","data":"Top-up amount cannot be less than 10"}""",
        ))
        assertEquals(MapleAccountMessages.amountBelowMinimum(10), payment(
            """{"message":"Top-up amount cannot be less than 10","data":10}""",
        ))
        assertEquals(MapleAccountMessages.paymentCreationUnresolved(), payment(
            """{"code":"payment_creation_unresolved","message":"Failed to start payment","data":"Invalid parameters"}""",
        ))
    }

    @Test
    fun unknownReasonsRetainReadableDetailsButNotWireData() {
        assertEquals("该分组正在维护", message("""{"code":"NEW_CODE","message":"该分组正在维护"}"""))
        assertEquals("Scheduled maintenance until 18:00", message("""{"message":"Scheduled maintenance until 18:00"}"""))
        assertNull(message("""{"message_key":"Internal {{error}}","message_params":{"error":"private info"}}"""))
        listOf("UNRECOGNIZED_CODE", "auth.unknown", "not_implemented", "<html>error</html>", "{\"data\":123}",
            "Authorization: Bearer private", "access_token=private", "Key: 'User.Internal' Error:bad").forEach {
            assertEquals(MapleAccountMessages.http(503), MapleServiceErrors.describe(null, it, 503))
        }
        assertEquals(MapleAccountMessages.rateLimited(), MapleServiceErrors.describe(null, "", 429))
    }

    @Test
    fun networkErrorsDescribeTheCauseWithoutEchoingRequestData() {
        assertEquals("服务器地址解析失败，请检查网络设置", MapleServiceErrors.network(UnknownHostException("example.invalid")))
        assertEquals("与服务器建立安全连接失败", MapleServiceErrors.network(SSLHandshakeException("details")))
        assertEquals("请求超时，请检查网络后重试", MapleServiceErrors.network(SocketTimeoutException("details")))
    }

    private fun message(json: String) = MapleAccountWire.message(requireNotNull(MapleAccountWire.root(json)))
}
