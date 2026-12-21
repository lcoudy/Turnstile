import { create } from "zustand";
import { persist, createJSONStorage } from "zustand/middleware";

interface UserInfo {
  userId: number;
  username: string;
  name: string;
  balance: number;
}

/**
 * 在客户端全局同步后端三级混合鉴权策略 (IDENTITY, QUEUE, PAYMENT)
 * 与用户基本信息的 Zustand Store。
 */
interface AuthState {
  // 三级令牌层级
  identityToken: string | null; // LEVEL 1：用于登录及基础 API 调用
  queueToken: string | null; // LEVEL 2：用于通过队列及座位查询/临时锁座
  paymentToken: string | null; // LEVEL 3：用于锁座成功后的一次性支付

  userInfo: UserInfo | null;

  // 状态更新方法
  setIdentityToken: (token: string) => void;
  setQueueToken: (token: string) => void;
  setPaymentToken: (token: string) => void;
  setUserInfo: (user: UserInfo) => void;
  updateBalance: (newBalance: number) => void;

  // 会话控制方法
  clearAllTokens: () => void;
  clearCheckoutTokens: () => void;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      identityToken: null,
      queueToken: null,
      paymentToken: null,
      userInfo: null,

      setIdentityToken: (token) => set({ identityToken: token }),
      setQueueToken: (token) => set({ queueToken: token }),
      setPaymentToken: (token) => set({ paymentToken: token }),
      setUserInfo: (user) => set({ userInfo: user }),
      updateBalance: (newBalance) =>
        set((state) => ({
          userInfo: state.userInfo ? { ...state.userInfo, balance: newBalance } : null,
        })),

      // 退出登录时清空所有权限与用户信息
      clearAllTokens: () =>
        set({
          identityToken: null,
          queueToken: null,
          paymentToken: null,
          userInfo: null,
        }),

      clearCheckoutTokens: () => set({ paymentToken: null, queueToken: null }),
    }),
    {
      name: "turnstile-auth-storage",
      // 使用 sessionStorage 使令牌在浏览器关闭时自动失效，以增强安全性
      storage: createJSONStorage(() => sessionStorage),
    },
  ),
);
