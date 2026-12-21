import { useEffect, useState, useRef } from "react";
import { isAxiosError } from "axios";
import { useLocation, useNavigate } from "react-router-dom";
import { enterQueue, getQueueStatus } from "../apis/queue.api";
import { useAuthStore } from "../store/useAuthStore";
import toast from "react-hot-toast";

/**
 * 执行演唱会购票的进入队列与状态轮询 (Polling)，
 * 并在通过队列 (ACTIVE) 时获取购票专用 QUEUE 令牌的页面组件。
 */
export const QueueWaitingPage = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { setQueueToken, clearCheckoutTokens } = useAuthStore();

  const state = location.state as { concertId?: number; scheduleId?: number } | null;
  const concertId = state?.concertId;
  const scheduleId = state?.scheduleId;

  const [rank, setRank] = useState(0);
  const [status, setStatus] = useState<"ENTRY" | "WAITING" | "ACTIVE">("ENTRY");

  // 保存轮询 (setInterval) ID 的 Ref，用于组件卸载时防止内存泄漏
  const intervalRef = useRef<number | null>(null);

  useEffect(() => {
    if (!concertId || !scheduleId) {
      toast.error("잘못된 접근입니다. 콘서트를 다시 선택해주세요.");
      navigate("/");
      return;
    }

    // 防止异步通信期间组件已卸载后仍执行多余的状态更新（内存泄漏警告）的标志位
    let isMounted = true;

    // 查询队列状态并获取令牌的轮询函数
    const checkStatus = async () => {
      try {
        const statusRes = await getQueueStatus(concertId);
        if (!isMounted) return;

        if (statusRes.status === "INVALID") {
          if (intervalRef.current !== null) {
            clearInterval(intervalRef.current);
            intervalRef.current = null;
          }

          clearCheckoutTokens();
          toast.error(
            "대기열 이용 시간이 만료되었거나 대기 정보가 없습니다. 다시 진입해주세요.",
            { id: "queue-invalid" },
          );
          navigate("/", { replace: true });
          return;
        }

        setRank(statusRes.rank);

        // 转为 ACTIVE 且令牌签发完成时
        if (statusRes.status === "ACTIVE" && statusRes.accessToken) {
          console.log("[Queue] Polling | ACTIVE - 대기열 통과 및 QUEUE 토큰 발급 완료");
          if (intervalRef.current) clearInterval(intervalRef.current);
          setStatus("ACTIVE");

          // 将购票用 QUEUE 令牌注册至 Zustand Store（后续 API 将由 Interceptor 自动注入）
          setQueueToken(statusRes.accessToken);

          // 延迟跳转以缓解状态切换时的视觉突兀感
          setTimeout(() => {
            navigate("/seats", { state: { scheduleId, concertId } });
          }, 1500);
        }
      } catch (error) {
        console.error("[Queue] Polling | Error - 대기열 상태 확인 실패", error);
      }
    };

    // 首次进入队列触发函数
    const startQueue = async () => {
      try {
        const entryRes = await enterQueue(concertId);
        if (!isMounted) return;

        setRank(entryRes.rank);
        setStatus(entryRes.status as "WAITING" | "ACTIVE");

        // 无排队人数时直接返回 ACTIVE 状态的情况
        if (entryRes.status === "ACTIVE") {
          console.log("[Queue] Enter | ACTIVE - 대기열 프리패스 (대기 인원 없음)");
          checkStatus(); // 立即调用 1 次 Status API 以获取令牌
          return;
        }

        console.log(`[Queue] Enter | WAITING - 대기열 진입 (Rank: ${entryRes.rank})`);

        // 处于排队状态时，注册每 3 秒一次的轮询任务
        intervalRef.current = window.setInterval(() => {
          checkStatus();
        }, 3000);
      } catch (error) {
        console.error("[Queue] Enter | Error - 대기열 진입 실패", error);

        const response = isAxiosError(error) ? error.response : undefined;
        const code = response?.data?.code;

        if (code === "Q001" || code === "S005") {
          toast.error(response?.data?.message || "현재 예매할 수 없는 공연입니다.");
        } else {
          toast.error("대기열 진입 중 오류가 발생했습니다. 다시 시도해주세요.");
        }

        navigate("/");
      }
    };

    startQueue();

    // 组件卸载时防止僵尸计时器残留并释放网络占用
    return () => {
      isMounted = false;
      if (intervalRef.current) clearInterval(intervalRef.current);
    };
  }, [concertId, scheduleId, navigate, setQueueToken, clearCheckoutTokens]);

  return (
    <div className="flex flex-col items-center justify-center min-h-[80vh] px-4">
      <div className="bg-white p-10 rounded-2xl shadow-lg border border-gray-100 max-w-md w-full text-center flex flex-col items-center">
        {/* 加载旋转图标与准入完成勾选图标区域 */}
        <div className="w-16 h-16 mb-6">
          {status === "ACTIVE" ? (
            <svg className="w-full h-full text-green-500" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M5 13l4 4L19 7"></path>
            </svg>
          ) : (
            <div className="w-full h-full border-4 border-gray-200 border-t-blue-600 rounded-full animate-spin"></div>
          )}
        </div>

        {/* 队列状态消息展示区域 */}
        <h1 className="text-2xl font-bold text-gray-800 mb-2">
          {status === "ENTRY" && "대기열에 진입하고 있습니다..."}
          {status === "WAITING" && "현재 예매 대기 중입니다."}
          {status === "ACTIVE" && "입장 준비 완료!"}
        </h1>

        {status === "WAITING" ? (
          <>
            <p className="text-gray-500 mb-8">
              잠시만 기다려주시면 좌석 선택 창으로 이동합니다.
              <br />
              새로고침 시 대기 순서가 밀릴 수 있습니다.
            </p>
            <div className="bg-blue-50 w-full py-6 rounded-xl border border-blue-100">
              <p className="text-sm font-semibold text-blue-800 mb-1">내 앞 대기자 수</p>
              <p className="text-5xl font-extrabold text-blue-600 tracking-tight">
                {rank.toLocaleString()}
                <span className="text-2xl font-bold ml-1 text-blue-400">명</span>
              </p>
            </div>
          </>
        ) : status === "ACTIVE" ? (
          <p className="text-green-600 font-medium mt-4">좌석 선택 페이지로 이동합니다...</p>
        ) : null}

        {status === "WAITING" && (
          <button onClick={() => navigate("/")} className="mt-8 text-sm text-gray-400 underline hover:text-gray-600 transition">
            대기 취소하고 나가기
          </button>
        )}
      </div>
    </div>
  );
};
