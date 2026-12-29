import { tr } from "./i18n/index.ts";
import { ErrorNotice } from '@/components/error-notice';
import { Route, Routes, useLocation, useNavigate } from "react-router-dom";
import toast from "react-hot-toast";
import { canAccessPath, MenuPermissionContext, useMenuPermissions, useServerMenuPermissions } from "@/utils/menu-permissions";
import { lazy, Suspense, useEffect, useState } from "react";

import { syncPanelLanguage } from "@/api";
import { getToken, isLoggedIn } from "@/utils/auth";

const IndexPage = lazy(() => import("@/pages/index"));
const RegisterPage = lazy(() => import("@/pages/register"));
const AdminDashboardPage = lazy(() => import("@/pages/admindashboard"));
const HomePage = lazy(() => import("@/pages/home"));
const ForwardPage = lazy(() => import("@/pages/forward"));
const TunnelPage = lazy(() => import("@/pages/tunnel"));
const NodeProbePage = lazy(() => import("@/pages/nodeprobe"));
const NodeConfigPage = lazy(() => import("@/pages/nodeconfig"));
const UserPage = lazy(() => import("@/pages/user"));
const ShopPage = lazy(() => import("@/pages/shop"));
const OrdersPage = lazy(() => import("@/pages/orders"));
const OrderManagementPage = lazy(() => import("@/pages/ordermanagement"));
const AccountCenterPage = lazy(() => import("@/pages/accountcenter"));
const SingleTunnelPage = lazy(() => import("@/pages/singletunnel"));
const LookingGlassPage = lazy(() => import("@/pages/lookingglass"));
const RedeemCodePage = lazy(() => import("@/pages/redeemcode"));
const InviteRecordsPage = lazy(() => import("@/pages/inviterecords"));
const TaskQueuePage = lazy(() => import("@/pages/taskqueue"));
const DeviceGroupPage = lazy(() => import("@/pages/devicegroup"));
const NodeGroupPage = lazy(() => import("@/pages/nodegroup"));
const UserGroupPage = lazy(() => import("@/pages/usergroup"));
const PackagePlanPage = lazy(() => import("@/pages/package"));
const ConfigPage = lazy(() => import("@/pages/config"));
const PushNotificationPage = lazy(() => import("@/pages/pushnotification"));

const AdminLayout = lazy(() => import("@/layouts/admin"));
const StandaloneLayout = lazy(() => import("@/layouts/standalone"));
const H5Layout = lazy(() => import("@/layouts/h5"));

// 检测是否为H5模式
const useH5Mode = () => {
  // 立即检测H5模式，避免初始渲染时的闪屏
  const getInitialH5Mode = () => {
    // 检测移动设备或小屏幕
    const isMobile = window.innerWidth <= 768;
    // 检测是否为移动端浏览器
    const isMobileBrowser = /Android|webOS|iPhone|iPad|iPod|BlackBerry|IEMobile|Opera Mini/i.test(navigator.userAgent);
    // 检测URL参数是否包含h5模式
    const urlParams = new URLSearchParams(window.location.search);
    const isH5Param = urlParams.get('h5') === 'true';
    
    return isMobile || isMobileBrowser || isH5Param;
  };

  const [isH5, setIsH5] = useState(getInitialH5Mode);

  useEffect(() => {
    const checkH5Mode = () => {
      // 检测移动设备或小屏幕
      const isMobile = window.innerWidth <= 768;
      // 检测是否为移动端浏览器
      const isMobileBrowser = /Android|webOS|iPhone|iPad|iPod|BlackBerry|IEMobile|Opera Mini/i.test(navigator.userAgent);
      // 检测URL参数是否包含h5模式
      const urlParams = new URLSearchParams(window.location.search);
      const isH5Param = urlParams.get('h5') === 'true';
      
      setIsH5(isMobile || isMobileBrowser || isH5Param);
    };

    window.addEventListener('resize', checkH5Mode);
    
    return () => window.removeEventListener('resize', checkH5Mode);
  }, []);

  return isH5;
};

// 同一次权限中断只提示一次，恢复后再次中断时重新挂载。
function PermissionInterruptionNotice({ detail }: { detail?: string }) {
  const [acknowledged, setAcknowledged] = useState(false);
  if (acknowledged) return null;
  return <ErrorNotice blurBackground message={tr("暂时无法确认访问权限。")} detail={detail}
    actionLabel={tr("知道了")} onAction={() => setAcknowledged(true)} />;
}

// 简化的路由保护组件 - 使用 React Router 导航避免循环
const ProtectedRoute = ({ children, skipLayout = false }: { children: React.ReactNode, skipLayout?: boolean }) => {
  const authenticated = isLoggedIn();
  const { pathname } = useLocation();
  const { loaded, interrupted, visiblePages, errorDetail } = useMenuPermissions();
  const permissionsLoaded = loaded || canAccessPath(pathname, []);
  const preserveDraft = interrupted && !permissionsLoaded;
  const pageAllowed = canAccessPath(pathname, visiblePages);
  const isH5 = useH5Mode();
  const navigate = useNavigate();
  
  useEffect(() => {
    if (!authenticated) {
      // 使用 React Router 导航，避免无限跳转
      navigate('/', { replace: true });
    }
  }, [authenticated, navigate]);

  useEffect(() => {
    if (authenticated && permissionsLoaded && !pageAllowed) {
      toast.error(tr("没有访问权限"));
      navigate('/dashboard', { replace: true });
    }
  }, [authenticated, permissionsLoaded, pageAllowed, navigate]);

  if (!authenticated) return null;

  const Layout = isH5 ? H5Layout : AdminLayout;
  const content = (permissionsLoaded && pageAllowed) || preserveDraft ? children : null;
  return (
    <>
      {skipLayout ? content : <Layout><Suspense fallback={null}>{content}</Suspense></Layout>}
      {preserveDraft && <PermissionInterruptionNotice detail={errorDetail} />}
    </>
  );
};


// 登录页面路由组件 - 已登录则重定向到dashboard
const LoginRoute = () => {
  const authenticated = isLoggedIn();
  const navigate = useNavigate();
  
  useEffect(() => {
    if (authenticated) {
      // 使用 React Router 导航，避免无限跳转
      navigate('/dashboard', { replace: true });
    }
  }, [authenticated, navigate]);
  
  if (authenticated) {
    return (
      <div className="flex items-center justify-center min-h-screen bg-gray-100 dark:bg-black">
        <div className="text-lg text-gray-700 dark:text-gray-200"></div>
      </div>
    );
  }
  
  return <IndexPage />;
};

function AppRoutes({ location }: { location: ReturnType<typeof useLocation> }) {
  return (
    <Routes location={location}>
      <Route path="/" element={<LoginRoute />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route
        path="/dashboard" 
        element={
          <ProtectedRoute>
            <HomePage />
          </ProtectedRoute>
        } 
      />
      <Route 
        path="/admin/dashboard" 
        element={
          <ProtectedRoute>
            <AdminDashboardPage />
          </ProtectedRoute>
        } 
      />
      <Route
        path="/forward"
        element={
          <ProtectedRoute>
            <ForwardPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/userforward"
        element={
          // 管理员在新窗口打开的「用户转发规则」：不带左侧导航，整个窗口只显示这一个页面
          <ProtectedRoute skipLayout>
            <StandaloneLayout>
              <ForwardPage isManagePage />
            </StandaloneLayout>
          </ProtectedRoute>
        }
      />
      <Route
        path="/tunnel"
        element={
          <ProtectedRoute>
            <TunnelPage />
          </ProtectedRoute>
        } 
      />
      <Route path="/node" element={<ProtectedRoute skipLayout={true}><NodeProbePage /></ProtectedRoute>} />
      <Route path="/nodeConfig" element={<ProtectedRoute skipLayout={true}><NodeConfigPage /></ProtectedRoute>} />
      <Route
        path="/user"
        element={
          <ProtectedRoute>
            <UserPage />
          </ProtectedRoute>
        } 
      />
      <Route
        path="/shop"
        element={
          <ProtectedRoute>
            <ShopPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/orders"
        element={
          <ProtectedRoute>
            <OrdersPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/ordermanagement"
        element={
          <ProtectedRoute>
            <OrderManagementPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/accountCenter"
        element={
          <ProtectedRoute>
            <AccountCenterPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/singletunnel"
        element={
          <ProtectedRoute>
            <SingleTunnelPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/lookingglass"
        element={
          <ProtectedRoute>
            <LookingGlassPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/devicegroup"
        element={
          <ProtectedRoute>
            <DeviceGroupPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/redeemcode"
        element={
          <ProtectedRoute>
            <RedeemCodePage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/invitecode"
        element={
          <ProtectedRoute>
            <InviteRecordsPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/taskqueue"
        element={
          <ProtectedRoute>
            <TaskQueuePage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/usergroup"
        element={
          <ProtectedRoute>
            <UserGroupPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/nodegroup"
        element={
          <ProtectedRoute>
            <NodeGroupPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/package"
        element={
          <ProtectedRoute>
            <PackagePlanPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/config"
        element={
          <ProtectedRoute>
            <ConfigPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/pushnotification"
        element={
          <ProtectedRoute>
            <PushNotificationPage />
          </ProtectedRoute>
        }
      />
    </Routes>
  );
}

// 弹窗可能渲染在应用根节点之外，统一处理可纵向拉伸的文本框。
function updateResizeHandle(event: PointerEvent) {
  const field = event.target;
  if (event.buttons || !(field instanceof HTMLTextAreaElement) || !field.classList.contains("resize-y")) return;
  const { right, bottom } = field.getBoundingClientRect();
  field.toggleAttribute("data-near-corner", right - event.clientX <= 28 && bottom - event.clientY <= 28);
}

export default function App() {
  useEffect(() => {
    document.addEventListener("pointerover", updateResizeHandle, true);
    document.addEventListener("pointermove", updateResizeHandle, true);
    return () => {
      document.removeEventListener("pointerover", updateResizeHandle, true);
      document.removeEventListener("pointermove", updateResizeHandle, true);
    };
  }, []);

  const { location, permissions } = useServerMenuPermissions();
  const token = getToken();
  useEffect(() => {
    // Switching languages reloads the app. Sync once per login or reload for scheduled notifications.
    if (token && isLoggedIn()) {
      void syncPanelLanguage().catch(error => console.warn("Language sync failed", error));
    }
  }, [token]);
  return (
    <MenuPermissionContext.Provider key={token} value={permissions}>
      <Suspense fallback={null}><AppRoutes location={location} /></Suspense>
    </MenuPermissionContext.Provider>
  );
}
