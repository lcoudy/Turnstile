import static net.grinder.script.Grinder.grinder
import net.grinder.script.GTest
import net.grinder.script.Grinder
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
 * 队列系统与座位查询集成压测 (Phase 1)
 * 流程：登录 -> 进入队列 -> 轮询转为 ACTIVE -> Redis 座位查询
 */
@RunWith(GrinderRunner)
class TurnstileIntegratedTest {

    public static GTest test1, test2, test3, test4
    public static HTTPRequest reqLogin, reqEntry, reqStatus, reqSeats

    public static String baseUrl = "http://172.21.112.1:8080"

    @BeforeProcess
    public static void beforeProcess() {
        // 考虑到长时间轮询（最长 60 秒），延长连接超时时间
        HTTPPluginControl.getConnectionDefaults().timeout = 6000

        test1 = new GTest(1, "1_Login_API")
        test2 = new GTest(2, "2_Queue_Entry_API")
        test3 = new GTest(3, "3_Queue_Status_API")
        test4 = new GTest(4, "4_Get_Seats_API")

        reqLogin = new HTTPRequest()
        reqEntry = new HTTPRequest()
        reqStatus = new HTTPRequest()
        reqSeats = new HTTPRequest()

        test1.record(reqLogin)
        test2.record(reqEntry)
        test3.record(reqStatus)
        test4.record(reqSeats)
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

            // Step 1: 登录并签发令牌
            def loginRes = reqLogin.POST("${baseUrl}/api/v1/auth/login",
                    JsonOutput.toJson([username: username]).getBytes(),
                    [new NVPair("Content-Type", "application/json")] as NVPair[])

            if (loginRes.statusCode != 200) {
                grinder.sleep(1000)
                return
            }
            String identityToken = new JsonSlurper().parseText(loginRes.text).accessToken

            // Step 2: 注册排队（进入 Redis Sorted Set）
            NVPair[] authHeader = [
                    new NVPair("Content-Type", "application/json"),
                    new NVPair("Authorization", "Bearer ${identityToken}")
            ]
            def entryRes = reqEntry.POST("${baseUrl}/api/v1/queue/entry",
                    JsonOutput.toJson([concertId: concertId]).getBytes(), authHeader)

            if (entryRes.statusCode != 200 && entryRes.statusCode != 201) {
                grinder.sleep(1000)
                return
            }

            // Step 3: 轮询队列激活 (ACTIVE) 状态
            // 每隔 0.5 秒重试，最多 120 次（约 60 秒）
            boolean isActive = false
            String queueToken = null
            for (int i = 0; i < 120; i++) {
                grinder.sleep(500)
                def statusRes = reqStatus.GET("${baseUrl}/api/v1/queue/status?concertId=${concertId}", null,
                        [new NVPair("Authorization", "Bearer ${identityToken}")] as NVPair[])

                if (statusRes.statusCode != 200) {
                    continue // 忽略临时错误，继续下一次轮询
                }

                def statusJson = new JsonSlurper().parseText(statusRes.text)
                if (statusJson.status == "ACTIVE") {
                    isActive = true
                    queueToken = statusJson.accessToken
                    break
                }
            }

            // Step 4: 查询座位（仅已转为 ACTIVE 状态的用户执行）
            if (isActive && queueToken != null) {
                def seatsRes = reqSeats.GET("${baseUrl}/api/v1/schedules/${scheduleId}/seats", null,
                        [new NVPair("Authorization", "Bearer ${queueToken}")] as NVPair[])

                if (seatsRes.statusCode != 200) {
                    grinder.sleep(1000)
                    return
                }
            } else {
                grinder.logger.warn(
                        "Polling timeout - user: ${username}, concertId: ${concertId}"
                )
            }
            grinder.sleep(2000) // 模拟真实用户浏览座位的停留时间
        } catch (Exception e) {
            grinder.logger.error("Unexpected test flow error", e)
            grinder.sleep(1000)
        }
    }
}