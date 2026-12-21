import { apiClient } from "./apiClient";

export interface ConcertResponse {
  id: number;
  title: string;
  description: string;
  ticketingStartAt: string;
}

export interface ConcertScheduleResponse {
  id: number;
  date: string;
  totalSeats: number;
}

export interface SeatResponse {
  seatId: number;
  seatNo: number;
  status: "AVAILABLE" | "HOLD" | "SOLD";
  price: number;
}

export interface SeatListResponse {
  scheduleId: number;
  seats: SeatResponse[];
}

/**
 * 查询全部演唱会列表（Redis 缓存命中目标）
 */
export const getConcerts = async (): Promise<ConcertResponse[]> => {
  const response = await apiClient.get("/concerts");
  return response.data;
};

/**
 * 查询指定演唱会的演出场次列表
 */
export const getConcertSchedules = async (concertId: number): Promise<ConcertScheduleResponse[]> => {
  const response = await apiClient.get(`/concerts/${concertId}/schedules`);
  return response.data;
};

/**
 * 查询各场次座位状态（需要 QUEUE 令牌）
 */
export const getSeats = async (scheduleId: number): Promise<SeatListResponse> => {
  const response = await apiClient.get(`/schedules/${scheduleId}/seats`);
  return response.data;
};