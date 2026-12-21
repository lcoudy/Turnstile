import { createBrowserRouter, RouterProvider, Outlet } from "react-router-dom";
import { GNB } from "./components/GNB";
import { LoginPage } from "./pages/LoginPage";
import { MyPage } from "./pages/MyPage";
import { ConcertListPage } from "./pages/ConcertListPage";
import { ProtectedRoute } from "./router/ProtectedRoute";
import { QueueWaitingPage } from "./pages/QueueWaitingPage";
import { SeatSelectionPage } from "./pages/SeatSelectionPage";
import { PaymentPage } from "./pages/PaymentPage";
import { Toaster } from "react-hot-toast";

// 布局组件
const RootLayout = () => {
  return (
    <div className="min-h-screen bg-gray-50 flex flex-col">
      <Toaster position="top-center" reverseOrder={false} />
      {/* 顶部公共导航栏 */}
      <GNB />

      {/* 主内容路由区域 */}
      <main className="flex flex-1 flex-col">
        <Outlet />
      </main>
    </div>
  );
};

// 定义数据路由
const router = createBrowserRouter([
  {
    element: <RootLayout />, // 包裹整体的根布局容器
    children: [
      {
        path: "/login",
        element: <LoginPage />, // 公开页面
      },
      {
        element: <ProtectedRoute />, // 受保护区域
        children: [
          { path: "/", element: <ConcertListPage /> },
          { path: "/mypage", element: <MyPage /> },
          { path: "/queue", element: <QueueWaitingPage /> },
          { path: "/seats", element: <SeatSelectionPage /> },
          { path: "/payment", element: <PaymentPage /> },
        ],
      },
    ],
  },
]);

// 顶层路由组件
function App() {
  return <RouterProvider router={router} />;
}

export default App;
