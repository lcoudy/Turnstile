import { useEffect, useState, useCallback, memo, useRef } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { getSeats, type SeatResponse } from "../apis/concert.api";
import { reserveSeats } from "../apis/reservation.api";
import { useAuthStore } from "../store/useAuthStore";
import { isAxiosError } from "axios";
import toast from "react-hot-toast";

interface SeatButtonProps {
  seat: SeatResponse;
  isSelected: boolean;
  onToggle: (seatId: number) => void;
}

const SeatButton = memo(({ seat, isSelected, onToggle }: SeatButtonProps) => {
  const isAvailable = seat.status === "AVAILABLE";

  return (
    <button
      disabled={!isAvailable}
      onClick={() => onToggle(seat.seatId)}
      className={`
        w-8 h-8 rounded-t-lg text-xs font-bold transition flex items-center justify-center
        ${isSelected ? "bg-blue-600 text-white shadow-md transform -translate-y-1" : ""}
        ${isAvailable && !isSelected ? "bg-gray-50 border border-gray-300 text-gray-500 hover:bg-blue-50 hover:border-blue-300" : ""}
        ${seat.status === "HOLD" ? "bg-gray-300 text-transparent cursor-not-allowed" : ""}
        ${seat.status === "SOLD" ? "bg-gray-800 text-transparent cursor-not-allowed" : ""}
      `}
      title={`좌석 ${seat.seatNo}번 (${seat.price.toLocaleString()}원)`}
    >
      {(isAvailable || isSelected) && seat.seatNo}
    </button>
  );
});

/**
 * 查询指定场次的座位布局图，选择心仪座位并请求临时锁座（预约）的页面。
 * 成功后获取用于确认预约的一次性 PAYMENT 令牌。
 */
export const SeatSelectionPage = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const { setPaymentToken, queueToken } = useAuthStore();

  const state = location.state as { scheduleId?: number; concertId?: number } | null;
  const scheduleId = state?.scheduleId;
  const concertId = state?.concertId;

  const [seats, setSeats] = useState<SeatResponse[]>([]);
  const [selectedSeatIds, setSelectedSeatIds] = useState<number[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [isReserving, setIsReserving] = useState(false);

  // 创建用于保存最新已选座位信息的 Ref
  const selectedIdsRef = useRef<number[]>([]);

  // 每当 selectedSeatIds 状态变化时同步更新 Ref
  useEffect(() => {
    selectedIdsRef.current = selectedSeatIds;
  }, [selectedSeatIds]);

  // 为在并发竞态失败时立即同步界面，拆分出座位查询逻辑
  const fetchSeats = useCallback(async () => {
    if (!scheduleId) return;
    try {
      setIsLoading(true);
      const res = await getSeats(scheduleId);
      console.log(`[Seat] Fetch List | Success - 좌석 로드 완료 (Count: ${res.seats.length})`);
      setSeats(res.seats);
    } catch (error) {
      console.error("[Seat] Fetch List | Error - 좌석 정보 조회 실패", error);
      toast.error("좌석 정보를 불러오는 데 실패했습니다.");
    } finally {
      setIsLoading(false);
    }
  }, [scheduleId]);

  useEffect(() => {
    // 支付完成后等 queueToken 已清除的情况下，若通过浏览器后退进入则立即跳回首页
    if (!queueToken) {
      navigate("/", { replace: true });
      return;
    }

    // 防御 scheduleId 与 concertId 均缺失的情况（拦截异常访问）
    if (!scheduleId || !concertId) {
      toast.error("잘못된 접근입니다.");
      navigate("/");
      return;
    }
    fetchSeats();
  }, [scheduleId, concertId, fetchSeats, navigate, queueToken]);

  // 多座位选择切换
  const toggleSeatSelection = useCallback((seatId: number) => {
    const currentSelected = selectedIdsRef.current;
    const isCurrentlySelected = currentSelected.includes(seatId);

    if (isCurrentlySelected) {
      // 若该座位已被选中则取消选择
      setSelectedSeatIds((prev) => prev.filter((id) => id !== seatId));
    } else {
      // 尝试选择新座位
      if (currentSelected.length >= 4) {
        toast.error("최대 4석까지만 예매할 수 있습니다.", { id: "max-seat-limit" });
        return;
      }
      // 校验通过后更新状态
      setSelectedSeatIds((prev) => [...prev, seatId]);
    }
  }, []);

  // 请求临时锁座（预约）所选座位的逻辑
  const handleReservation = async () => {
    if (selectedSeatIds.length === 0 || !concertId) return;

    try {
      setIsReserving(true);

      // 升序排序以强制统一后端数据库行锁 (Row Lock) 顺序，防止死锁 (Deadlock)
      const sortedSeatIds = [...selectedSeatIds].sort((a, b) => a - b);

      const res = await reserveSeats({
        concertId,
        seatIds: sortedSeatIds,
      });

      console.log("[Reservation] Reserve Seats | Success - 좌석 임시 점유 성공 (GroupId 발급)");
      // 注册仅在锁座成功时签发的最终支付用一次性权限 (PAYMENT) 令牌
      setPaymentToken(res.accessToken);

      // 跳转至支付页面（传递支付过期时间及总金额参数）
      navigate("/payment", {
        state: {
          groupId: res.groupId,
          expiredAt: res.expiredAt,
          totalAmount: seats.filter((s) => selectedSeatIds.includes(s.seatId)).reduce((sum, s) => sum + s.price, 0),
          concertId: concertId,
        },
      });
    } catch (error) {
      if (isAxiosError(error) && error.response) {
        const errorCode = error.response.data?.code;

        if (errorCode === "Q001" || errorCode === "S005") {
          toast.error(
            error.response.data?.message || "현재 예매할 수 없는 공연 회차입니다.",
          );
          setSelectedSeatIds([]);
          navigate("/", { replace: true });
          return;
        }

        // 若瞬间被他人抢先锁座（CAS 失败 S004），刷新座位图并引导重试
        if (errorCode === "S004") {
          toast.error("이미 선택되었거나 예매 중인 좌석이 포함되어 있습니다.\n좌석표를 다시 불러옵니다.", { duration: 3000 });
          setSelectedSeatIds([]);
          fetchSeats();
          return;
        }

        if (errorCode === "P006") {
          toast.error("이전 결제 이탈로 인해 해당 콘서트의 재예매가 잠시 제한됩니다.", { duration: 3000, id: "penalty-toast" });
          return;
        }
      }

      console.error("[Reservation] Reserve Seats | Error - 좌석 점유 실패", error);
      toast.error("좌석 점유에 실패했습니다. 다시 시도해주세요.");
    } finally {
      setIsReserving(false);
    }
  };

  if (isLoading) {
    return <div className="flex justify-center items-center min-h-[80vh] text-gray-500">좌석 배치도를 불러오는 중...</div>;
  }

  return (
    <div className="max-w-5xl mx-auto py-12 px-4 flex flex-col md:flex-row gap-8">
      {/* 左侧：舞台 (STAGE) 及座位布局图网格区域 */}
      <div className="flex-1 bg-white p-8 rounded-2xl shadow-sm border border-gray-100">
        <div className="flex justify-between items-center mb-6">
          <h1 className="text-2xl font-bold text-gray-800">좌석 선택</h1>
          <button
            onClick={fetchSeats}
            className="text-sm font-medium text-blue-600 hover:text-blue-800 transition px-3 py-1 bg-blue-50 rounded-lg"
          >
            새로고침
          </button>
        </div>

        {/* STAGE 标识 */}
        <div className="w-full bg-gray-200 text-gray-500 text-center py-4 rounded-xl mb-12 font-bold tracking-[0.5em]">STAGE</div>

        {/* 使用紧凑 Flex 换行渲染座位网格 */}
        <div className="flex flex-wrap gap-2 justify-center max-h-[500px] overflow-y-auto p-2">
          {/* 渲染拆分后的 SeatButton 组件 */}
          {seats.map((seat) => (
            <SeatButton key={seat.seatId} seat={seat} isSelected={selectedSeatIds.includes(seat.seatId)} onToggle={toggleSeatSelection} />
          ))}
        </div>
      </div>

      {/* 右侧：状态图例、已选座位信息及支付操作区域 */}
      <div className="w-full md:w-96 flex flex-col gap-6">
        {/* 图例 (Legend) */}
        <div className="bg-white p-6 rounded-2xl shadow-sm border border-gray-100 flex justify-between">
          <div className="flex flex-col items-center gap-2">
            <div className="w-6 h-6 border border-gray-300 bg-gray-50 rounded-t-md"></div>
            <span className="text-xs text-gray-600">선택가능</span>
          </div>
          <div className="flex flex-col items-center gap-2">
            <div className="w-6 h-6 bg-blue-600 rounded-t-md"></div>
            <span className="text-xs text-gray-600">선택됨</span>
          </div>
          <div className="flex flex-col items-center gap-2">
            <div className="w-6 h-6 bg-gray-300 rounded-t-md"></div>
            <span className="text-xs text-gray-600">결제진행중</span>
          </div>
          <div className="flex flex-col items-center gap-2">
            <div className="w-6 h-6 bg-gray-800 rounded-t-md"></div>
            <span className="text-xs text-gray-600">판매완료</span>
          </div>
        </div>

        {/* 已选座位明细及金额汇总区域 */}
        <div className="bg-white p-6 rounded-2xl shadow-sm border border-gray-100 flex-1 flex flex-col">
          <h2 className="text-lg font-bold text-gray-800 mb-4">선택 좌석 내역</h2>
          <div className="flex-1">
            {selectedSeatIds.length === 0 ? (
              <p className="text-gray-400 text-sm">선택된 좌석이 없습니다.</p>
            ) : (
              <ul className="flex flex-col gap-3">
                {selectedSeatIds.map((id) => {
                  const seatInfo = seats.find((s) => s.seatId === id);
                  return (
                    <li key={id} className="flex justify-between text-sm border-b pb-2">
                      <span className="font-semibold text-gray-700">좌석 {seatInfo?.seatNo}번</span>
                      <span className="text-gray-600">{seatInfo?.price.toLocaleString()} 원</span>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>

          <div className="mt-6 pt-4 border-t border-gray-200 mb-6">
            <div className="flex justify-between items-end">
              <span className="text-gray-600 font-medium">총 결제 예정 금액</span>
              <span className="text-2xl font-bold text-blue-600">
                {seats
                  .filter((s) => selectedSeatIds.includes(s.seatId))
                  .reduce((sum, s) => sum + s.price, 0)
                  .toLocaleString()}
                <span className="text-lg ml-1">원</span>
              </span>
            </div>
          </div>

          <button
            onClick={handleReservation}
            disabled={selectedSeatIds.length === 0 || isReserving}
            className={`w-full py-4 rounded-xl font-bold text-lg transition ${
              selectedSeatIds.length > 0
                ? "bg-blue-600 text-white hover:bg-blue-700 shadow-md"
                : "bg-gray-200 text-gray-400 cursor-not-allowed"
            }`}
          >
            {isReserving ? "좌석 점유 중..." : "예매하기"}
          </button>
        </div>
      </div>
    </div>
  );
};
