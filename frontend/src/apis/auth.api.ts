import { apiClient } from "./apiClient";

interface LoginRequest {
  username: string;
}

interface LoginResponse {
  userId: number;
  username: string;
  name: string;
  balance: number;
  accessToken: string;
}

/**
 * 用户登录并签发 IDENTITY 令牌
 */
export const login = async (data: LoginRequest): Promise<LoginResponse> => {
  const response = await apiClient.post("/auth/login", data);
  return response.data;
};
