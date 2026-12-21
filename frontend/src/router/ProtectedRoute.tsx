import { Navigate, Outlet } from "react-router-dom";
import { useAuthStore } from "../store/useAuthStore";

/**
 * 前端路由守卫 (Route Guard) 组件。
 * 检查是否持有 LEVEL 1 (IDENTITY 令牌)，在客户端对未授权用户访问受保护页面进行第一道拦截。
 */
export const ProtectedRoute = () => {
  const { identityToken } = useAuthStore();

  // 若无登录令牌，无条件强制重定向至 /login 页面
  if (!identityToken) {
    return <Navigate to="/login" replace />;
  }

  // 已鉴权用户放行至子页面 (children route)
  return <Outlet />;
};
