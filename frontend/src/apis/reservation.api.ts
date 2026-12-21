import { apiClient } from "./apiClient";

export interface ReservationRequest {
  concertId: number;
  seatIds: number[];
}

export interface ReservationResponse {
  groupId: string;
  status: string;
  expiredAt: string;
  accessToken: string;
}

export interface MyReservationResponse {
  reservationId: number;
  groupId: string;
  concertTitle: string;
  concertDate: string;
  seatNo: number;
  status: string;
  price: number;
  reservedAt: string;
}

/**
 * 请求临时锁座
 * @important 为防止死锁，调用方必须先对 seatIds 进行升序排序
 */
export const reserveSeats = async (request: ReservationRequest): Promise<ReservationResponse> => {
  const response = await apiClient.post("/reservations", request);
  return response.data;
};

/**
 * 查询我的购票记录列表
 */
export const getMyReservations = async (): Promise<MyReservationResponse[]> => {
  const response = await apiClient.get("/reservations/my");
  return response.data;
};