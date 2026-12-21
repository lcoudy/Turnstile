import static net.grinder.script.Grinder.grinder
import net.grinder.script.GTest
import net.grinder.plugin.http.HTTPRequest
import net.grinder.plugin.http.HTTPPluginControl
import HTTPClient.NVPair
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import net.grinder.scriptengine.groovy.junit.GrinderRunner
import net.grinder.scriptengine.groovy.junit.annotation.BeforeProcess
import net.grinder.scriptengine.groovy.junit.annotation.BeforeThread
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ThreadLocalRandom

/**
 * 抢座锁座与支付并发测试 (Phase 2)
 * 流程：登录 -> 轮询队列 ACTIVE -> 座位查询 -> 锁座（制造竞态）-> 支付
 */
@RunWith(GrinderRunner)
class TurnstileTicketingTest {

    public static GTest testLogin, testEntry, testStatus, testSeats, testReserve, testPayment
    public static HTTPRequest reqLogin, reqEntry, reqStatus, reqSeats, reqReserve, reqPayment

    public static String baseUrl = "http://172.21.112.1:8080"

    @BeforeProcess
    public static void beforeProcess() {
        // 考虑到长时间轮询（最长 60 秒），延长连接超时时间
        HTTPPluginControl.getConnectionDefaults().timeout = 6000

        testLogin = new GTest(1, "1_Login_API")
        testEntry = new GTest(2, "2_Queue_Entry_API")
        testStatus = new GTest(3, "3_Queue_Status_API")
        testSeats = new GTest(4, "4_Get_Seats_API")
        testReserve = new GTest(5, "5_Reserve_Seats_API")
        testPayment = new GTest(6, "6_Payment_API")

        reqLogin = new HTTPRequest()
        reqEntry = new HTTPRequest()
        reqStatus = new HTTPRequest()
        reqSeats = new HTTPRequest()
        reqReserve = new HTTPRequest()
        reqPayment = new HTTPRequest()

        testLogin.record(reqLogin)
        testEntry.record(reqEntry)
        testStatus.record(reqStatus)
        testSeats.record(reqSeats)
        testReserve.record(reqReserve)
        testPayment.record(reqPayment)
    }

    @BeforeThread
    public void beforeThread() {
        grinder.statistics.delayReports = true
    }

    @Test
    public void doTest() {
        try {
            int randomUserId = ThreadLocalRandom.current().nextInt(1, 9001)
            String username = "user${randomUserId}"
            long concertId = 1L
            long scheduleId = 1L

            // Step 1: 登录
            def loginRes = reqLogin.POST("${baseUrl}/api/v1/auth/login",
                    JsonOutput.toJson([username: username]).getBytes(),
                    [new NVPair("Content-Type", "application/json")] as NVPair[])
            if (loginRes.statusCode != 200) {
                grinder.logger.warn(
                        "Login failed - user: ${username}, status: ${loginRes.statusCode}"
                )
                grinder.sleep(500)
                return
            }
            String identityToken = new JsonSlurper().parseText(loginRes.text).accessToken

            // Step 2: 注册排队 (Redis Sorted Set)
            def entryRes = reqEntry.POST("${baseUrl}/api/v1/queue/entry",
                    JsonOutput.toJson([concertId: concertId]).getBytes(),
                    [new NVPair("Authorization", "Bearer ${identityToken}"), new NVPair("Content-Type", "application/json")] as NVPair[])
            if (entryRes.statusCode != 200 && entryRes.statusCode != 201) {
                grinder.logger.warn(
                        "Queue entry failed - user: ${username}, status: ${entryRes.statusCode}"
                )
                grinder.sleep(500)
                return
            }

            // Step 3: 轮询队列 ACTIVE 状态（最长 30 秒）
            boolean isActive = false
            String queueToken = null
            for (int i = 0; i < 60; i++) {
                grinder.sleep(500)
                def statusRes = reqStatus.GET("${baseUrl}/api/v1/queue/status?concertId=${concertId}", null,
                        [new NVPair("Authorization", "Bearer ${identityToken}")] as NVPair[])
                if (statusRes.statusCode != 200) {
                    continue
                }

                def statusJson = new JsonSlurper().parseText(statusRes.text)
                if (statusJson.status == "ACTIVE") {
                    isActive = true
                    queueToken = statusJson.accessToken
                    break
                }
            }
            if (!isActive) {
                grinder.logger.warn(
                        "Polling timeout (未能转为 ACTIVE 状态) after 60 retries - user: ${username}, concertId: ${concertId}"
                )
                return
            }

            // Step 4: 座位查询
            def seatsRes = reqSeats.GET("${baseUrl}/api/v1/schedules/${scheduleId}/seats", null,
                    [new NVPair("Authorization", "Bearer ${queueToken}")] as NVPair[])
            if (seatsRes.statusCode != 200) {
                grinder.logger.warn(
                        "Seat lookup failed - user: ${username}, status: ${seatsRes.statusCode}"
                )
                return
            }

            // Step 5: 预约座位（将请求集中在前 50 个座位以诱发并发冲突）
            int seatCount = ThreadLocalRandom.current().nextInt(1, 5)
            long startSeatId = ThreadLocalRandom.current().nextLong(1, 51 - seatCount)

            List<Long> targetSeatIds = []
            for (int j = 0; j < seatCount; j++) {
                targetSeatIds.add(startSeatId + j)
            }

            String reserveBody = JsonOutput.toJson([concertId: concertId, seatIds: targetSeatIds])
            def reserveRes = reqReserve.POST("${baseUrl}/api/v1/reservations", reserveBody.getBytes(),
                    [new NVPair("Content-Type", "application/json"), new NVPair("Authorization", "Bearer ${queueToken}")] as NVPair[])

            // 409（已被抢占）视为并发竞态下的正常响应
            if (![200, 409].contains(reserveRes.statusCode)) {
                grinder.logger.warn(
                        "Reservation failed - user: ${username}, status: ${reserveRes.statusCode}"
                )
                return
            }

            // Step 6: 支付处理（仅预约成功的用户进入）
            if (reserveRes.statusCode == 200) {
                def reserveJson = new JsonSlurper().parseText(reserveRes.text)
                long totalAmount = 150000L * targetSeatIds.size()
                String paymentBody = JsonOutput.toJson([groupId: reserveJson.groupId, amount: totalAmount, concertId: concertId])

                def paymentRes = reqPayment.POST("${baseUrl}/api/v1/payments", paymentBody.getBytes(),
                        [new NVPair("Content-Type", "application/json"), new NVPair("Authorization", "Bearer ${reserveJson.accessToken}")] as NVPair[])

                if (paymentRes.statusCode != 200) {
                    grinder.logger.warn(
                            "Payment failed - user: ${username}, status: ${paymentRes.statusCode}"
                    )
                }
            }
            grinder.sleep(1000)  // 模拟真实用户浏览座位的停留时间
        } catch (Exception e) {
            grinder.logger.error("Unexpected ticketing flow error", e)
            grinder.sleep(1000)
        }
    }
}