import { startTransition, createContext, useContext, useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { matchRoutes, useLocation } from 'react-router-dom';
import { getMyMenuPermissions } from '@/api';
import { getToken, isAdmin } from './auth';

/** 空数组表示所有已登录账号都能访问，其余页面需要至少一项列出的权限。 */
const USER_PAGE_PERMISSIONS: Record<string, string[]> = {
  '/dashboard': [],
  '/accountCenter': [],
  '/forward': ['forward'],
  '/shop': ['shop'],
  '/orders': ['orders'],
  '/single-tunnel': ['singleTunnel'],
  '/looking-glass': ['lookingGlass'],
  '/node': ['nodeProbe'],
};

const PATH_PERMISSIONS: Record<string, string[]> = {
  ...USER_PAGE_PERMISSIONS,
  '/user-forward': ['forward', 'user'],
  '/admin/dashboard': ['adminDashboard'],
  '/config': ['config'],
  '/push-notification': ['pushNotification'],
  '/tunnel': ['tunnel'],
  '/devicegroup': ['deviceGroup'],
  '/nodeConfig': ['deviceGroup'],
  '/nodegroup': ['nodeGroup'],
  '/user': ['user'],
  '/usergroup': ['userGroup'],
  '/package': ['package'],
  '/redeemcode': ['redeemCode'],
  '/invitecode': ['inviteCode'],
  '/order-management': ['orderManagement'],
  '/task-queue': ['taskQueue'],
};

const permissionRoutes = Object.keys(PATH_PERMISSIONS).map(path => ({ path }));

/** permissions 为 null 表示全部页面 */
export const canAccessPath = (path: string, permissions: string[] | null): boolean => {
  // 菜单使用标准路径；直接打开的地址按页面路由相同的规则匹配。
  const canonicalPath = Object.prototype.hasOwnProperty.call(PATH_PERMISSIONS, path)
    ? path
    : matchRoutes(permissionRoutes, { pathname: path })?.[0].route.path;
  if (!canonicalPath) return false;
  if (!Object.prototype.hasOwnProperty.call(USER_PAGE_PERMISSIONS, canonicalPath) && !isAdmin()) return false;
  const required = PATH_PERMISSIONS[canonicalPath];
  return required.length === 0 || permissions === null || required.some(code => permissions.includes(code));
};

interface PermissionState {
  loaded: boolean;
  interrupted: boolean;
  errorDetail?: string;
  permissions: string[] | null;
}

const pending: PermissionState = { loaded: false, interrupted: false, permissions: [] };
export const MenuPermissionContext = createContext<PermissionState>(pending);
export const useMenuPermissions = () => useContext(MenuPermissionContext);

function subscribeToTokenChanges(notify: () => void) {
  const onStorage = (event: StorageEvent) => {
    if (event.key === 'token' || event.key === null) notify();
  };
  window.addEventListener('storage', onStorage);
  return () => window.removeEventListener('storage', onStorage);
}

// 路由、菜单和页面操作共用当前会话的一份服务端权限结果。
export function useServerMenuPermissions() {
  const token = useSyncExternalStore(subscribeToTokenChanges, getToken);
  const location = useLocation();
  // 即使浏览器后退到同一条历史记录，这也是一次新的导航。
  const visit = useMemo(() => ({ token, location }), [token, location]);
  const [snapshot, setSnapshot] = useState<{ visit: typeof visit; state: PermissionState }>();

  useEffect(() => {
    const { token, location } = visit;
    if (!token) return;
    let previouslyAllowed = false;
    let active = true;
    let inFlight = false;
    let timer: number;
    const refresh = async () => {
      if (!active || inFlight) return;
      window.clearTimeout(timer);
      inFlight = true;
      let state = pending;
      let errorDetail: string | undefined;
      try {
        const res = await getMyMenuPermissions();
        const permissions: unknown = res.data?.permissions;
        if (res.code === 0 && (permissions === null ||
            (Array.isArray(permissions) && permissions.every(code => typeof code === 'string')))) {
          state = { loaded: true, interrupted: false, permissions };
        } else {
          errorDetail = res.code === 0 ? '服务端返回的权限列表格式无效。'
            : res.msg || `获取菜单权限失败（错误码 ${res.code}）`;
        }
      } catch (error) {
        errorDetail = error instanceof Error ? error.message : typeof error === 'string' ? error : '权限请求失败。';
      } finally {
        inFlight = false;
        if (active && getToken() === token) {
          if (state.loaded) previouslyAllowed = canAccessPath(location.pathname, state.permissions);
          else if (previouslyAllowed) state = { ...pending, interrupted: true, errorDetail };
          if (state.loaded && previouslyAllowed) {
            startTransition(() => setSnapshot({ visit, state }));
          } else {
            setSnapshot({ visit, state });
          }
          timer = window.setTimeout(refresh, state.loaded ? 30000 : 5000);
        }
      }
    };
    void refresh();
    window.addEventListener('focus', refresh);
    return () => {
      active = false;
      window.clearTimeout(timer);
      window.removeEventListener('focus', refresh);
    };
  }, [visit]);

  // 切换后台页面时，权限结果和它对应的路由一起更新，避免先把菜单和内容清空。
  if (snapshot && snapshot.visit !== visit && snapshot.visit.token === token &&
      snapshot.state.loaded && canAccessPath(snapshot.visit.location.pathname, snapshot.state.permissions) &&
      matchRoutes(permissionRoutes, location)) {
    return { location: snapshot.visit.location, permissions: snapshot.state };
  }
  return { location, permissions: snapshot?.visit === visit ? snapshot.state : pending };
}
