import { Navigate, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import toast from "react-hot-toast";
import { canAccessPath, MenuPermissionContext, useMenuPermissions, useServerMenuPermissions } from "@/utils/menu-permissions";
import { lazy, Suspense, useEffect, useLayoutEffect, useRef, useState } from "react";

import { getToken, isLoggedIn } from "@/utils/auth";

const IndexPage = lazy(() => import("@/pages/index"));
const RegisterPage = lazy(() => import("@/pages/register"));
const AdminDashboardPage = lazy(() => import("@/pages/admin-dashboard"));
const HomePage = lazy(() => import("@/pages/home"));
const ForwardPage = lazy(() => import("@/pages/forward"));
const TunnelPage = lazy(() => import("@/pages/tunnel"));
const NodeProbePage = lazy(() => import("@/pages/node-probe"));
const NodeConfigPage = lazy(() => import("@/pages/node-config"));
const UserPage = lazy(() => import("@/pages/user"));
const ShopPage = lazy(() => import("@/pages/shop"));
const OrdersPage = lazy(() => import("@/pages/orders"));
const OrderManagementPage = lazy(() => import("@/pages/order-management"));
const AccountCenterPage = lazy(() => import("@/pages/account-center"));
const SingleTunnelPage = lazy(() => import("@/pages/single-tunnel"));
const LookingGlassPage = lazy(() => import("@/pages/looking-glass"));
const RedeemCodePage = lazy(() => import("@/pages/redeemcode"));
const InviteCodePage = lazy(() => import("@/pages/invitecode"));
const TaskQueuePage = lazy(() => import("@/pages/task-queue"));
const DeviceGroupPage = lazy(() => import("@/pages/devicegroup"));
const NodeGroupPage = lazy(() => import("@/pages/nodegroup"));
const UserGroupPage = lazy(() => import("@/pages/usergroup"));
const PackagePlanPage = lazy(() => import("@/pages/package"));
const ConfigPage = lazy(() => import("@/pages/config"));
const PushNotificationPage = lazy(() => import("@/pages/push-notification"));

const AdminLayout = lazy(() => import("@/layouts/admin"));
const StandaloneLayout = lazy(() => import("@/layouts/standalone"));
const H5Layout = lazy(() => import("@/layouts/h5"));

const pageLoading = <div role="status" className="p-4 text-sm text-default-500">正在加载页面…</div>;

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

// 原生模态框也会阻止页面挂在 body 上的弹窗接收鼠标和键盘输入。
function PermissionRetryDialog() {
  const ref = useRef<HTMLDialogElement>(null);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return (
    <dialog ref={ref} aria-label="正在重新确认访问权限" onCancel={event => event.preventDefault()}
      className="fixed inset-0 m-0 h-full max-h-none w-full max-w-none bg-white text-gray-700 dark:bg-black dark:text-gray-200">
      <div role="status" className="flex h-full items-center justify-center">暂时无法确认访问权限，正在重试…</div>
    </dialog>
  );
}

// 简化的路由保护组件 - 使用 React Router 导航避免循环
const ProtectedRoute = ({ children, skipLayout = false }: { children: React.ReactNode, skipLayout?: boolean }) => {
  const authenticated = isLoggedIn();
  const { pathname } = useLocation();
  const { loaded, interrupted, permissions } = useMenuPermissions();
  const permissionsLoaded = loaded || canAccessPath(pathname, []);
  const preserveDraft = interrupted && !permissionsLoaded;
  const pageAllowed = canAccessPath(pathname, permissions);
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
      toast.error('没有访问权限');
      navigate('/dashboard', { replace: true });
    }
  }, [authenticated, permissionsLoaded, pageAllowed, navigate]);

  // 权限还没拿到时先不渲染页面，否则没有权限的页面会闪一下并发出一批被拒绝的请求
  if (!authenticated || (!preserveDraft && (!permissionsLoaded || !pageAllowed))) {
    return (
      <div className="flex items-center justify-center min-h-screen bg-white dark:bg-black">
        <div role="status" className="text-lg text-gray-700 dark:text-gray-200">{authenticated && !permissionsLoaded ? '正在获取页面权限…' : ''}</div>
      </div>
    );
  }

  const Layout = isH5 ? H5Layout : AdminLayout;
  return (
    <>
      {skipLayout ? children : <Layout><Suspense fallback={pageLoading}>{children}</Suspense></Layout>}
      {preserveDraft && <PermissionRetryDialog />}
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

function AppRoutes() {
  const { search, hash } = useLocation();
  return (
    <Routes>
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
        path="/user-forward"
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
        path="/order-management"
        element={
          <ProtectedRoute>
            <OrderManagementPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/account-center"
        element={<Navigate to={{ pathname: "/accountCenter", search, hash }} replace />}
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
        path="/single-tunnel"
        element={
          <ProtectedRoute>
            <SingleTunnelPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/looking-glass"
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
            <InviteCodePage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/task-queue"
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
        path="/push-notification"
        element={
          <ProtectedRoute>
            <PushNotificationPage />
          </ProtectedRoute>
        }
      />
    </Routes>
  );
}

export default function App() {
  const permissions = useServerMenuPermissions();
  return (
    <MenuPermissionContext.Provider key={getToken()} value={permissions}>
      <Suspense fallback={pageLoading}><AppRoutes /></Suspense>
    </MenuPermissionContext.Provider>
  );
}
