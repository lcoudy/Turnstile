import { useEffect, useState, useCallback, useRef } from "react";
import { useLocation, useNavigate, useBlocker } from "react-router-dom";
import { getMyBalance } from "../apis/user.api";
import { confirmPayment } from "../apis/payment.api";
import { isAxiosError } from "axios";
import { useAuthStore } from "../store/useAuthStore";
import toast from "react-hot-toast";

/**
 * 处理临时锁座预约单最终支付的页面组件。
 * 维护与后端锁座 TTL（5 分 30 秒）同步的倒计时器，超时后作废预约。
 */
export const PaymentPage = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { userInfo, updateBalance, clearCheckoutTokens, paymentToken } = useAuthStore();

  const state = location.state as { groupId?: string; expiredAt?: string; totalAmount?: number; concertId?: number } | null;
  const groupId = state?.groupId;
  const expiredAt = state?.expiredAt;
  const totalAmount = state?.totalAmount || 0;
  const concertId = state?.concertId;

  // 计时器及状态管理
  const [timeLeft, setTimeLeft] = useState("05:30");
  const [isExpired, setIsExpired] = useState(false);
  const [isLoading, setIsLoading] = useState(true);
  const [isPaying, setIsPaying] = useState(false);

  const [showConfirmModal, setShowConfirmModal] = useState(false);
  const [showExitModal, setShowExitModal] = useState(false);

  const isProcessDoneRef = useRef(false);
  const cleanupTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  // 非主动离开且持有令牌并发生路径切换时拦截路由跳转
  const blocker = useBlocker(
    ({ currentLocation, nextLocation }) =>
      !isProcessDoneRef.current && paymentToken !== null && currentLocation.pathname !== nextLocation.pathname,
  );

  // 当 blocker 拦截路由时显示自定义离开确认弹窗
  useEffect(() => {
    if (blocker.state === "blocked") {
      setShowExitModal(true);
    }
  }, [blocker.state]);

  useEffect(() => {
    // 僵尸会话防御：非主动离开却没有令牌的情况（如直接通过 URL 访问）
    if (!isProcessDoneRef.current && !paymentToken) {
      toast.error("访问无效或支付会话已过期。", { id: "zombie-guard" });
      navigate("/", { replace: true });
      return;
    }

    // 无限加载（刷新页面）防御：持有令牌但路由 state 丢失的情况
    if (!isProcessDoneRef.current && (!groupId || !expiredAt || !concertId)) {
      toast.error("支付信息已丢失，请重试。", { id: "refresh-guard" });
      isProcessDoneRef.current = true;
      clearCheckoutTokens();
      navigate("/", { replace: true });
      return;
    }

    // 用于防御 Strict Mode 的计时器清理
    if (cleanupTimerRef.current) {
      clearTimeout(cleanupTimerRef.current);
      cleanupTimerRef.current = null;
    }

    // 防御浏览器标签页关闭/刷新
    const handleBeforeUnload = (e: BeforeUnloadEvent) => {
      if (!isProcessDoneRef.current) {
        e.preventDefault();
        e.returnValue = "";
      }
    };
    window.addEventListener("beforeunload", handleBeforeUnload);

    // 组件卸载时按需清除令牌
    return () => {
      window.removeEventListener("beforeunload", handleBeforeUnload);

      cleanupTimerRef.current = setTimeout(() => {
        // 仅在流程尚未结束就离开页面时清除令牌（支付完成等情况除外）
        if (!isProcessDoneRef.current) {
          clearCheckoutTokens();
        }
      }, 100);
    };
  }, [paymentToken, groupId, expiredAt, concertId, navigate, clearCheckoutTokens]);

  const fetchBalance = useCallback(async () => {
    try {
      const res = await getMyBalance();
      updateBalance(res.balance);
    } catch (error) {
      console.error("余额查询失败:", error);
      toast.error("无法加载余额信息。");
    } finally {
      setIsLoading(false);
    }
  }, [updateBalance]);

  // 基于后端锁座过期时间 (expiredAt) 运行倒计时器
  useEffect(() => {
    if (!expiredAt || isProcessDoneRef.current) return;

    fetchBalance();

    const targetTime = new Date(expiredAt).getTime();

    // 每秒计算一次剩余时间
    const updateTimer = () => {
      const now = Date.now();
      const diff = targetTime - now;

      if (diff <= 0) {
        setIsExpired(true);
        setTimeLeft("00:00");
        return true;
      }
      const m = Math.floor((diff / 1000 / 60) % 60);
      const s = Math.floor((diff / 1000) % 60);
      setTimeLeft(`${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`);
      return false;
    };

    if (updateTimer()) return;

    const timerId = setInterval(() => {
      if (updateTimer()) {
        clearInterval(timerId);
        toast.error("支付超时，购票已取消。");

        isProcessDoneRef.current = true; // 计时器过期也视为主动离开
        clearCheckoutTokens();
        navigate("/", { replace: true });
      }
    }, 1000);

    return () => clearInterval(timerId);
  }, [expiredAt, fetchBalance, navigate, clearCheckoutTokens]);

  // 最终支付确认处理函数
  const handlePayment = async () => {
    if (!groupId || !concertId) return;

    try {
      setShowConfirmModal(false);
      setIsPaying(true);
      const res = await confirmPayment({ concertId, groupId, amount: totalAmount });

      isProcessDoneRef.current = true;
      updateBalance(res.balance);
      clearCheckoutTokens();

      toast.success("支付成功！");

      setTimeout(() => {
        navigate("/mypage", { replace: true });
      }, 100);
    } catch (error) {
      isProcessDoneRef.current = true;
      clearCheckoutTokens();

      const response = isAxiosError(error) ? error.response : undefined;
      const resultUnknown = !response || response.status >= 500 || response.status === 408 || response.data?.code === "P002";

      if (resultUnknown) {
        toast.error("无法确认支付结果，请检查网络连接后前往个人中心查看购票记录。", { duration: 8000 });

        navigate("/mypage", { replace: true });
      } else {
        toast.error(response.data?.message || "支付请求被拒绝。", { duration: 5000 });

        navigate("/", { replace: true });
      }
    } finally {
      setIsPaying(false);
    }
  };

  // 自定义离开确认弹窗操作
  const handleConfirmExit = () => {
    isProcessDoneRef.current = true;
    clearCheckoutTokens();
    if (blocker.state === "blocked") blocker.proceed();
  };

  const handleCancelExit = () => {
    if (blocker.state === "blocked") blocker.reset();
    setShowExitModal(false);
  };

  const currentBalance = userInfo?.balance ?? 0;
  const isBalanceSufficient = currentBalance >= totalAmount;

  if (isLoading || (!isProcessDoneRef.current && !paymentToken)) {
    return <div className="flex justify-center items-center min-h-[80vh]">正在验证安全会话...</div>;
  }

  return (
    <div className="max-w-2xl mx-auto py-12 px-4 relative">
      <div className="bg-white rounded-3xl shadow-sm border border-gray-100 overflow-hidden">
        <div className="bg-gray-50 p-6 border-b border-gray-100">
          <h1 className="text-xl font-bold text-gray-800">确认支付</h1>
        </div>

        <div className="p-8">
          <div className="bg-red-50 border border-red-200 rounded-xl p-5 mb-8">
            <span className="text-red-800 font-bold flex items-center gap-2 mb-2">
              <svg className="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M12 8v4l3 3m6-3a9 9 0 11-18 0 9 9 0 0118 0z"></path>
              </svg>
              支付即将超时
            </span>
            <p className="text-sm text-red-600 leading-relaxed">
              超时未支付将自动取消座位， <br />
              离开页面后在 <span className="font-bold underline">剩余时间（{timeLeft}）</span> 内将限制重新购票。
            </p>
          </div>

          <div className="bg-gray-50 rounded-xl p-6 mb-8 flex flex-col gap-4">
            <div className="flex justify-between items-center pb-4 border-b border-gray-200">
              <span className="text-gray-600">支付总金额</span>
              <span className="text-xl font-bold text-gray-900">{totalAmount.toLocaleString()} 元</span>
            </div>
            <div className="flex justify-between items-center pt-2">
              <span className="text-gray-600">当前账户余额</span>
              <span className={`text-lg font-bold ${isBalanceSufficient ? "text-blue-600" : "text-red-500"}`}>
                {currentBalance.toLocaleString()} 元
              </span>
            </div>
          </div>

          <button
            onClick={() => setShowConfirmModal(true)}
            disabled={isExpired || !isBalanceSufficient || isPaying}
            className="w-full py-4 bg-blue-600 text-white rounded-xl font-bold text-lg disabled:bg-gray-200 shadow-md transition hover:bg-blue-700"
          >
            {isPaying ? "处理中..." : `支付 ${totalAmount.toLocaleString()} 元`}
          </button>

          <div className="mt-4 text-center">
            <button onClick={() => navigate(-1)} className="text-gray-400 text-sm underline hover:text-gray-600">
              取消支付并离开
            </button>
          </div>
        </div>
      </div>

      {/* 支付确认弹窗 */}
      {showConfirmModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 backdrop-blur-sm">
          <div className="bg-white rounded-2xl p-8 max-w-sm w-full shadow-xl">
            <h3 className="text-xl font-bold text-gray-900 mb-2">确认支付</h3>
            <p className="text-gray-600 mb-8">
              确认支付共计 <span className="font-bold text-blue-600">{totalAmount.toLocaleString()} 元</span> 吗？
            </p>
            <div className="flex gap-3">
              <button onClick={() => setShowConfirmModal(false)} className="flex-1 py-3 bg-gray-100 font-bold rounded-xl">
                取消
              </button>
              <button onClick={handlePayment} className="flex-1 py-3 bg-blue-600 text-white font-bold rounded-xl">
                支付
              </button>
            </div>
          </div>
        </div>
      )}

      {/* 防离开确认弹窗 */}
      {showExitModal && (
        <div className="fixed inset-0 z-[60] flex items-center justify-center bg-black/50 backdrop-blur-sm">
          <div className="bg-white rounded-2xl p-8 max-w-sm w-full shadow-2xl">
            <div className="w-12 h-12 bg-red-100 rounded-full flex items-center justify-center mb-4">
              <svg className="w-6 h-6 text-red-600" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  strokeWidth="2"
                  d="M12 9v2m0 4h.01m-6.938 4h13.856c1.54 0 2.502-1.667 1.732-3L13.732 4c-.77-1.333-2.694-1.333-3.464 0L3.34 16c-.77 1.333.192 3 1.732 3z"
                />
              </svg>
            </div>
            <h3 className="text-xl font-bold text-gray-900 mb-2">确定要离开吗？</h3>
            <p className="text-gray-600 mb-8 text-sm leading-relaxed">
              现在离开将取消当前座位预约。 <br />
              <span className="font-bold text-red-600 underline">剩余时间（{timeLeft}）</span> 内将限制重新购票。
            </p>
            <div className="flex flex-col gap-2">
              <button onClick={handleConfirmExit} className="w-full py-3 bg-red-500 text-white font-bold rounded-xl hover:bg-red-600">
                离开
              </button>
              <button onClick={handleCancelExit} className="w-full py-3 bg-gray-100 text-gray-700 font-bold rounded-xl hover:bg-gray-200">
                继续支付
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
