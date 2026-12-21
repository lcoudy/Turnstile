import { apiClient } from "./apiClient";

export interface QueueEntryResponse {
  concertId: number;
  rank: number;
  status: "WAITING" | "ACTIVE";
}

export interface QueueStatusResponse {
  concertId: number;
  rank: number;
  status: "WAITING" | "ACTIVE" | "INVALID";
  accessToken: string | null;
}

/**
 * 请求进入队列
 */
export const enterQueue = async (concertId: number): Promise<QueueEntryResponse> => {
  const response = await apiClient.post("/queue/entry", { concertId });
  return response.data;
};

/**
 * 查询队列排位及是否转为 ACTIVE（轮询目标）
 */
export const getQueueStatus = async (concertId: number): Promise<QueueStatusResponse> => {
  const response = await apiClient.get("/queue/status", {
    params: { concertId },
  });
  return response.data;
};
