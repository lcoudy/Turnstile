import { apiClient } from "./apiClient";

export interface PaymentRequest {
  groupId: string;
  amount: number;
  concertId: number;
}

export interface PaymentResponse {
  paymentId: number;
  status: string;
  paidAt: string;
  balance: number;
}

/**
 * 请求最终支付确认（需要 PAYMENT 令牌）
 */
export const confirmPayment = async (request: PaymentRequest): Promise<PaymentResponse> => {
  const response = await apiClient.post("/payments", request);
  return response.data;
};
