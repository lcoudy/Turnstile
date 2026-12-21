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
      toast.error("访问无效，请重新选择演唱会。");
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
            "排队队列超时或排队信息不存在，请重新进入。",
            { id: "queue-invalid" },
          );
          navigate("/", { replace: true });
          return;
        }

        setRank(statusRes.rank);

        // 转为 ACTIVE 且令牌签发完成时
        if (statusRes.status === "ACTIVE" && statusRes.accessToken) {
          console.log("[Queue] Polling | ACTIVE - 已通过排队队列并签发 QUEUE 令牌");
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
        console.error("[Queue] Polling | Error - 查询排队队列状态失败", error);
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
          console.log("[Queue] Enter | ACTIVE - 免排队直接通过（当前无排队人数）");
          checkStatus(); // 立即调用 1 次 Status API 以获取令牌
          return;
        }

        console.log(`[Queue] Enter | WAITING - 已进入排队队列 (Rank: ${entryRes.rank})`);

        // 处于排队状态时，注册每 3 秒一次的轮询任务
        intervalRef.current = window.setInterval(() => {
          checkStatus();
        }, 3000);
      } catch (error) {
        console.error("[Queue] Enter | Error - 进入排队队列失败", error);

        const response = isAxiosError(error) ? error.response : undefined;
        const code = response?.data?.code;

        if (code === "Q001" || code === "S005") {
          toast.error(response?.data?.message || "当前演出暂不可购票。");
        } else {
          toast.error("进入排队队列时发生错误，请重试。");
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
          {status === "ENTRY" && "正在进入排队队列..."}
          {status === "WAITING" && "当前正在排队购票中。"}
          {status === "ACTIVE" && "准入就绪！"}
        </h1>

        {status === "WAITING" ? (
          <>
            <p className="text-gray-500 mb-8">
              请稍候，即将为您跳转至选座页面。
              <br />
              刷新页面可能会导致排队顺位延后。
            </p>
            <div className="bg-blue-50 w-full py-6 rounded-xl border border-blue-100">
              <p className="text-sm font-semibold text-blue-800 mb-1">前方排队人数</p>
              <p className="text-5xl font-extrabold text-blue-600 tracking-tight">
                {rank.toLocaleString()}
                <span className="text-2xl font-bold ml-1 text-blue-400">人</span>
              </p>
            </div>
          </>
        ) : status === "ACTIVE" ? (
          <p className="text-green-600 font-medium mt-4">正在跳转至选座页面...</p>
        ) : null}

        {status === "WAITING" && (
          <button onClick={() => navigate("/")} className="mt-8 text-sm text-gray-400 underline hover:text-gray-600 transition">
            取消排队并离开
          </button>
        )}
      </div>
    </div>
  );
};
