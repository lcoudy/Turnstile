import { apiClient } from "./apiClient";

interface UserBalanceResponse {
  userId: number;
  balance: number;
}

/**
 * 查询当前登录用户的余额信息
 */
export const getMyBalance = async (): Promise<UserBalanceResponse> => {
  const response = await apiClient.get("/users/me/balance");
  return response.data;
};

/**
 * 为当前登录用户本人充值余额
 */
export const chargeBalance = async (amount: number): Promise<UserBalanceResponse> => {
  const response = await apiClient.patch("/users/me/balance", { amount });
  return response.data;
};
