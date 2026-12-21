import { useEffect, useState, useMemo, type FormEvent } from "react";
import { useAuthStore } from "../store/useAuthStore";
import { getMyBalance, chargeBalance } from "../apis/user.api";
import { getMyReservations, type MyReservationResponse } from "../apis/reservation.api";
import toast from "react-hot-toast";

// 定义分组后的购票记录类型
interface GroupedReservation {
  groupId: string;
  concertTitle: string;
  concertDate: string;
  status: string;
  reservedAt: string;
  totalPrice: number;
  seats: number[];
}

/**
 * 管理用户基本信息、实时余额同步及预约（购票）记录的个人中心组件。
 */
export const MyPage = () => {
  const { userInfo, updateBalance } = useAuthStore();

  // 状态管理：余额充值输入值及购票记录
  const [chargeAmount, setChargeAmount] = useState<number | "">("");
  const [isLoading, setIsLoading] = useState(false);
  const [reservations, setReservations] = useState<MyReservationResponse[]>([]);
  const [isReservationsLoading, setIsReservationsLoading] = useState(true);

  // 组件挂载时拉取最新余额与预约记录
  useEffect(() => {
    const fetchBalance = async () => {
      try {
        const res = await getMyBalance();
        updateBalance(res.balance);
      } catch (error) {
        console.error("[User] Fetch Balance | Error - 余额查询失败", error);
      }
    };

    const fetchReservations = async () => {
      try {
        const res = await getMyReservations();
        setReservations(res);
      } catch (error) {
        console.warn("[Reservation] Fetch My List | Unauthorized or Error - 无权访问购票记录", error);
      } finally {
        setIsReservationsLoading(false);
      }
    };

    fetchBalance();
    fetchReservations();
  }, [updateBalance]);

  // 余额充值表单提交处理函数
  const handleCharge = async (e: FormEvent) => {
    e.preventDefault();
    if (!userInfo) {
      toast.error("未找到登录信息。");
      return;
    }
    if (!chargeAmount || chargeAmount <= 0) {
      toast.error("请输入正确的金额。");
      return;
    }

    try {
      setIsLoading(true);
            const res = await chargeBalance(Number(chargeAmount));

      updateBalance(res.balance); // 更新 Store 中的余额
      toast.success(`已充值 ${chargeAmount.toLocaleString()} 元。`);
      setChargeAmount("");
    } catch (error) {
      console.error("[User] Charge Balance | Error - 充值失败", error);
      toast.error("充值失败。");
    } finally {
      setIsLoading(false);
    }
  };

  // 在前端过滤 EXPIRED 记录并按 groupId 对数据进行分组
  const groupedReservations = useMemo(() => {
    // 仅展示已完成支付的数据
    const validReservations = reservations.filter((res) => res.status === "PAID");

    // 以 groupId 为 Key 进行分组，汇总金额并收集座位号
    const groups = validReservations.reduce(
      (acc, curr) => {
        if (!acc[curr.groupId]) {
          acc[curr.groupId] = {
            groupId: curr.groupId,
            concertTitle: curr.concertTitle,
            concertDate: curr.concertDate,
            status: curr.status,
            reservedAt: curr.reservedAt,
            totalPrice: 0,
            seats: [],
          };
        }
        acc[curr.groupId].totalPrice += curr.price;
        acc[curr.groupId].seats.push(curr.seatNo);
        return acc;
      },
      {} as Record<string, GroupedReservation>,
    );

    return Object.values(groups);
  }, [reservations]);

  if (!userInfo) return null;

  return (
    <div className="max-w-4xl mx-auto py-12 px-4 flex flex-col gap-8">
      <h1 className="text-2xl font-bold text-gray-800">个人中心</h1>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-8">
        {/* 左侧：个人信息与余额管理区域 */}
        <div className="flex flex-col gap-8">
          <div className="bg-white rounded-xl shadow-sm border border-gray-100 overflow-hidden">
            <div className="p-6 border-b border-gray-100">
              <h2 className="text-lg font-semibold text-gray-700">我的信息</h2>
              <div className="mt-4 flex flex-col gap-2">
                <p className="text-gray-600">
                  <span className="font-medium inline-block w-16">姓名：</span>
                  {userInfo.name}
                </p>
                <p className="text-gray-600">
                  <span className="font-medium inline-block w-16">账号：</span>
                  {userInfo.username}
                </p>
              </div>
            </div>

            <div className="p-6 bg-blue-50 flex justify-between items-center">
              <h2 className="text-lg font-semibold text-blue-900">当前余额</h2>
              <p className="text-2xl font-bold text-blue-600">
                {userInfo.balance.toLocaleString()} <span className="text-lg font-medium">元</span>
              </p>
            </div>
          </div>

          {/* 余额充值表单 */}
          <div className="bg-white rounded-xl shadow-sm border border-gray-100 p-6">
            <h2 className="text-lg font-semibold text-gray-700 mb-4">余额充值（测试用）</h2>
            <form onSubmit={handleCharge} className="flex gap-4">
              <input
                type="number"
                value={chargeAmount}
                onChange={(e) => setChargeAmount(e.target.value === "" ? "" : Number(e.target.value))}
                placeholder="请输入充值金额"
                className="flex-1 px-4 py-2 border border-gray-300 rounded-lg focus:ring-2 focus:ring-blue-500 outline-none"
              />
              <button
                type="submit"
                disabled={isLoading}
                className={`px-6 py-2 text-white font-semibold rounded-lg transition ${
                  isLoading ? "bg-gray-400" : "bg-blue-600 hover:bg-blue-700"
                }`}
              >
                {isLoading ? "处理中..." : "立即充值"}
              </button>
            </form>
          </div>
        </div>

        {/* 右侧：我的购票记录区域 */}
        <div className="bg-white rounded-xl shadow-sm border border-gray-100 p-6 flex flex-col h-full">
          <h2 className="text-lg font-semibold text-gray-700 mb-4">我的购票记录</h2>

          <div className="flex-1 overflow-y-auto max-h-[500px] pr-2">
            {isReservationsLoading ? (
              <div className="flex justify-center items-center h-40 text-gray-400">正在加载记录...</div>
            ) : groupedReservations.length === 0 ? (
              <div className="flex flex-col justify-center items-center h-40 text-gray-400 px-4 text-center">
                <svg className="w-12 h-12 mb-3 text-gray-300" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path
                    strokeLinecap="round"
                    strokeLinejoin="round"
                    strokeWidth="2"
                    d="M9 5H7a2 2 0 00-2 2v12a2 2 0 002 2h10a2 2 0 002-2V7a2 2 0 00-2-2h-2M9 5a2 2 0 002 2h2a2 2 0 002-2M9 5a2 2 0 012-2h2a2 2 0 012 2"
                  ></path>
                </svg>
                <p>暂无已完成的购票记录。</p>
              </div>
            ) : (
              <ul className="flex flex-col gap-4">
                {groupedReservations.map((group) => (
                  <li key={group.groupId} className="p-4 border rounded-xl transition shadow-sm border-gray-100 bg-gray-50 hover:bg-white">
                    <div className="flex justify-between items-start mb-2">
                      <h3 className="font-bold text-gray-800">{group.concertTitle}</h3>
                      <span className="text-xs font-semibold px-2 py-1 rounded-md bg-green-100 text-green-700">已支付</span>
                    </div>
                    <p className="text-sm text-gray-600 mb-1">
                      <span className="font-medium">演出时间：</span> {new Date(group.concertDate).toLocaleString()}
                    </p>
                    <p className="text-sm text-gray-600 mb-3">
                      <span className="font-medium">座位号：</span>
                      <span className="font-semibold px-1">{group.seats.sort((a, b) => a - b).join(", ")}</span>号
                    </p>
                    <div className="flex justify-between items-end pt-3 border-t border-gray-200">
                      <span className="text-xs text-gray-400">支付日期：{new Date(group.reservedAt).toLocaleDateString()}</span>
                      <span className="font-bold text-blue-600">共 {group.totalPrice.toLocaleString()} 元</span>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};