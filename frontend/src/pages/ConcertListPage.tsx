import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { getConcerts, getConcertSchedules, type ConcertResponse, type ConcertScheduleResponse } from "../apis/concert.api";
import toast from "react-hot-toast";

/**
 * 查询演唱会列表、选择指定演唱会的场次并进入购票队列的主页面组件。
 */
export const ConcertListPage = () => {
  const navigate = useNavigate();

  // 演唱会与场次状态管理
  const [concerts, setConcerts] = useState<ConcertResponse[]>([]);
  const [selectedConcert, setSelectedConcert] = useState<ConcertResponse | null>(null);
  const [schedules, setSchedules] = useState<ConcertScheduleResponse[]>([]);
  const [selectedScheduleId, setSelectedScheduleId] = useState<number | null>(null);

  // 加载状态管理
  const [isLoading, setIsLoading] = useState(true);
  const [isScheduleLoading, setIsScheduleLoading] = useState(false);

  // 初始渲染时拉取正在进行的演唱会列表
  useEffect(() => {
    const fetchConcerts = async () => {
      try {
        const data = await getConcerts();
        setConcerts(data);
      } catch (error) {
        console.error("[Concert] Fetch List | Error - 콘서트 목록 조회 실패", error);
      } finally {
        setIsLoading(false);
      }
    };
    fetchConcerts();
  }, []);

  // 演唱会卡片点击事件：校验开票时间并加载场次信息
  const handleConcertClick = async (concert: ConcertResponse) => {
    const now = new Date();
    const openTime = new Date(concert.ticketingStartAt);

    // 拦截未到开票时间的进入尝试（提前防御 TICKETING_NOT_OPEN 异常）
    if (now < openTime) {
      toast.error(`아직 예매가 오픈되지 않았습니다.\n오픈 일시: ${openTime.toLocaleString()}`);
      return;
    }

    setSelectedConcert(concert);
    setSelectedScheduleId(null); // 切换其他演唱会时重置已选场次
    setIsScheduleLoading(true);

    try {
      const data = await getConcertSchedules(concert.id);
      setSchedules(data);
    } catch (error) {
      console.error("[Concert] Fetch Schedules | Error - 회차 목록 조회 실패", error);
    } finally {
      setIsScheduleLoading(false);
    }
  };

  // 跳转至购票队列页面
  const handleTicketing = () => {
    if (!selectedConcert || !selectedScheduleId) return;
    navigate("/queue", {
      state: {
        concertId: selectedConcert.id,
        scheduleId: selectedScheduleId,
      },
    });
  };

  if (isLoading) {
    return <div className="flex justify-center items-center h-screen text-gray-500">콘서트 정보를 불러오는 중...</div>;
  }

  return (
    <div className="max-w-5xl mx-auto py-12 px-4 flex flex-col md:flex-row gap-8">
      {/* 左侧：演唱会列表区域 */}
      <div className="flex-1">
        <h1 className="text-2xl font-bold text-gray-800 mb-6">진행 중인 공연</h1>
        <div className="flex flex-col gap-4">
          {concerts.map((concert) => (
            <div
              key={concert.id}
              onClick={() => handleConcertClick(concert)}
              className={`p-6 rounded-xl border-2 cursor-pointer transition ${
                selectedConcert?.id === concert.id ? "border-blue-500 bg-blue-50" : "border-gray-200 bg-white hover:border-blue-300"
              }`}
            >
              <h2 className="text-xl font-bold text-gray-900">{concert.title}</h2>
              <p className="text-gray-500 mt-2 text-sm">{concert.description}</p>
            </div>
          ))}
          {concerts.length === 0 && <p className="text-gray-500 text-center py-8">현재 예매 가능한 공연이 없습니다.</p>}
        </div>
      </div>

      {/* 右侧：场次 (Schedule) 选择区域 */}
      <div className="w-full md:w-96">
        <h2 className="text-xl font-bold text-gray-800 mb-6">회차 선택</h2>
        <div className="bg-white rounded-xl border border-gray-200 p-6 min-h-[300px] flex flex-col">
          {!selectedConcert ? (
            <div className="flex-1 flex items-center justify-center text-gray-400 text-sm">왼쪽에서 공연을 선택해주세요.</div>
          ) : isScheduleLoading ? (
            <div className="flex-1 flex items-center justify-center text-gray-400 text-sm">회차 정보를 불러오는 중...</div>
          ) : (
            <>
              {/* 场次列表 */}
              <div className="flex flex-col gap-3 flex-1 mb-6">
                {schedules.map((schedule) => (
                  <button
                    key={schedule.id}
                    onClick={() => setSelectedScheduleId(schedule.id)}
                    className={`p-4 rounded-lg text-left border transition ${
                      selectedScheduleId === schedule.id
                        ? "border-blue-500 bg-blue-600 text-white"
                        : "border-gray-300 hover:bg-gray-50 text-gray-700"
                    }`}
                  >
                    <span className="font-semibold block">{new Date(schedule.date).toLocaleString()}</span>
                    <span className="text-sm opacity-80 mt-1 block">총 {schedule.totalSeats}석</span>
                  </button>
                ))}
              </div>

              {/* 购票按钮 */}
              <button
                onClick={handleTicketing}
                disabled={!selectedScheduleId}
                className={`w-full py-3 rounded-lg font-bold transition ${
                  selectedScheduleId ? "bg-blue-600 text-white hover:bg-blue-700" : "bg-gray-200 text-gray-400 cursor-not-allowed"
                }`}
              >
                예매하기 (대기열 진입)
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
