import axios from "axios";
import { useAuthStore } from "../store/useAuthStore";
import toast from "react-hot-toast";

/**
 * 全局 API 客户端。
 * 遵循后端三级混合令牌策略，根据不同接口动态注入相应权限令牌，
 * 并在发生响应错误（如 401）时，按照权限级别执行会话回滚处理。
 */
export const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || "/api/v1",
  timeout: 5000,
  headers: {
    "Content-Type": "application/json",
  },
});

// 调用 API 前分析 URL 并注入对应层级的令牌
apiClient.interceptors.request.use(
  (config) => {
    const url = config.url || "";
    const { identityToken, queueToken, paymentToken } = useAuthStore.getState();

    let tokenToInject: string | null = null;

    // 根据后端 AuthInterceptor 策略执行三级令牌筛选逻辑
    if (url.startsWith("/payments")) {
      // LEVEL 3
      tokenToInject = paymentToken || queueToken || identityToken;
    } else if (url === "/reservations/my") {
      // LEVEL 1
      tokenToInject = identityToken;
    } else if (url.startsWith("/reservations") || url.startsWith("/schedules")) {
      // LEVEL 2
      tokenToInject = queueToken || identityToken;
    } else {
      // LEVEL 1
      tokenToInject = identityToken;
    }

    if (tokenToInject) {
      config.headers.Authorization = `Bearer ${tokenToInject}`;
    }

    return config;
  },
  (error) => Promise.reject(error),
);

// 针对后端鉴权失败 (401) 响应的客户端防御逻辑
apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response) {
      const status = error.response.status;
      const url = error.config.url || "";

      if (status === 401) {
        // 购票/支付领域发生的短期令牌过期情况
        if (url.startsWith("/reservations") || url.startsWith("/payments") || url.startsWith("/schedules")) {
          console.warn(`[Network] Interceptor | 401 Unauthorized - 예매/결제 단기 토큰 만료 처리 (URL: ${url})`);
          // 避免触发整体登出，仅安全销毁该一次性/短期令牌
          useAuthStore.getState().clearCheckoutTokens();
        } else {
          console.warn(`[Network] Interceptor | 401 Unauthorized - 메인 세션 만료, 강제 로그아웃 (URL: ${url})`);
          // 仅当基础登录 (IDENTITY) 令牌本身过期时，才重置整体会话并强制跳转至登录页
          useAuthStore.getState().clearAllTokens();
          window.location.href = "/login";
          toast.error("세션이 만료되었습니다. 다시 로그인해주세요.");
        }
      }
    }
    return Promise.reject(error);
  },
);
