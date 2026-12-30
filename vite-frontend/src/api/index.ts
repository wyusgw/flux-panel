import type { CleanupSummary } from "../utils/cleanup";
import { locale, tr } from "../i18n/index.ts";
import Network from './network';
import { getToken } from '@/utils/auth';
import { getUserIdFromToken } from '@/utils/jwt';
import { completeWalletRequest, getWalletRequest, walletStorageKey, type WalletRequest } from './wallet-requests';

// 登陆相关接口
export interface LoginData {
  username: string;
  password: string;
  captchaId: string;
  // 第三方验证码（Google reCAPTCHA / Cloudflare Turnstile）拿到的令牌
  captchaToken?: string;
}

export interface LoginResponse {
  token: string;
  role_id: number;
  name: string;
  requirePasswordChange?: boolean;
}

export const login = (data: LoginData) => Network.post<LoginResponse>("/user/login", data);
export const checkUsernameAvailable = (username: string) => Network.post<boolean>("/user/usernameAvailable", { username });
export const register = (data: { username: string; password: string; confirmPassword: string; inviteCode?: string; telegramBindCode?: string }) => Network.post("/user/register", data);

// 用户CRUD操作 - 全部使用POST请求
export const createUser = (data: any) => Network.post("/user/create", data);
export const getInvalidUsers = () => Network.post("/cleanup/invalidUsers");
export const cleanInvalidUsers = () => Network.post<CleanupSummary>("/cleanup/cleanInvalidUsers");
export const getInvalidForwards = () => Network.post("/cleanup/invalidForwards");
export const cleanInvalidForwards = () => Network.post<CleanupSummary>("/cleanup/cleanInvalidForwards");
export const getMyMenuPermissions = () => Network.post("/menuPermission/mine");
export const getUserMenuPermissions = (id: number) => Network.post("/menuPermission/get", { id });
export const updateUserMenuPermissions = (id: number, selected: string[]) => Network.post("/menuPermission/update", { id, selected });
export const getDemoPermission = (id: number) => Network.post("/demo/permission", { id });
export const updateDemoPermission = (data: { id: number; areas: string[]; restoreTime: string | null }) => Network.post("/demo/updatePermission", data);
export const restoreDemoChanges = (id: number) => Network.post("/demo/restore", { id });
export const commitDemoChanges = (id: number) => Network.post("/demo/commit", { id });
export const getAllUsers = (pageData: any = {}) => Network.post("/user/list", pageData);
export const updateUser = (data: any) => Network.post("/user/update", data);
export const assignUserPackage = (data: {
  id: number; packageId: number; flow: boolean; group: boolean; rules: boolean;
  expiry: boolean; expectedExpTime?: number | null; limits: boolean;
}) => Network.post("/user/assignPackage", data);
// 把用户当前套餐的限速重新下发到该用户运行中的规则
export const refreshUserLimits = (id: number) => Network.post("/user/refreshLimits", { id });
export const deleteUser = (id: number) => Network.post("/user/delete", { id });
export const getUserPackageInfo = () => Network.post("/user/package");
export const updateAutoRenew = (autoRenew: boolean) => Network.post("/user/autoRenew", { autoRenew });
export const getSubscriptionToken = (session = getToken()) => Network.post("/user/subscriptionToken", {}, undefined, session);
export const resetSubscriptionToken = (session = getToken()) => Network.post("/user/resetSubscriptionToken", {}, undefined, session);
export const resetPassword = (currentPassword: string, newPassword?: string, newUsername?: string, session = getToken()) => Network.post("/user/resetPassword", { currentPassword, newPassword, newUsername }, undefined, session);
export interface NotifySettingsPayload {
  paymentMode: number;
  deviceMode: number;
  deviceGroupIds: number[];
  renewMode?: number;
  expiryMode?: number;
  flowMode?: number;
}
export const updateNotifySettings = (data: NotifySettingsPayload) => Network.post("/user/notifySettings", data);
export const getTelegramBindCode = (session = getToken()) => Network.post("/user/telegram/bindCode", {}, undefined, session);
export const unbindTelegram = (session = getToken()) => Network.post("/user/telegram/unbind", {}, undefined, session);
export const syncPanelLanguage = () => Network.post("/user/language", { language: locale });
export const testTelegramNotify = () => Network.post("/user/telegram/test");

// 用户组CRUD操作 - 全部使用POST请求
export const createUserGroup = (data: any) => Network.post("/userGroup/create", data);
export const getUserGroupList = () => Network.post("/userGroup/list");
export const updateUserGroup = (data: any) => Network.post("/userGroup/update", data);
export const deleteUserGroup = (id: number) => Network.post("/userGroup/delete", { id });
export const batchDeleteUserGroups = (ids: number[]) => Network.post("/userGroup/batchDelete", { ids });
export const reorderUserGroups = (groups: Array<{ id: number; sort: number }>) => Network.post("/userGroup/reorder", { groups });
export const createNodeGroup = (data: any) => Network.post("/nodeGroup/create", data);
export const getProbeNodeGroups = () => Network.post<Array<{ id: number; name: string | null; nodeIds: number[] }>>("/nodeGroup/probe");
export const getNodeGroupList = () => Network.post("/nodeGroup/list");
export const updateNodeGroup = (data: any) => Network.post("/nodeGroup/update", data);
export const deleteNodeGroup = (id: number) => Network.post("/nodeGroup/delete", { id });
export const batchDeleteNodeGroups = (ids: number[]) => Network.post("/nodeGroup/batchDelete", { ids });
export const reorderNodeGroups = (groups: Array<{ id: number; sort: number }>) => Network.post("/nodeGroup/reorder", { groups });

export const getUserGroupNames = () => Network.post("/userGroup/names");

// 单端组CRUD操作（用户自己名下的单端组）- 全部使用POST请求
export const createMySingleTunnelGroup = (data: any) => Network.post("/singleTunnelGroup/create", data);
export const getMySingleTunnelGroupList = () => Network.post("/singleTunnelGroup/list");
export const updateMySingleTunnelGroup = (data: any) => Network.post("/singleTunnelGroup/update", data);
export const deleteMySingleTunnelGroup = (id: number) => Network.post("/singleTunnelGroup/delete", { id });

// Looking Glass 网络诊断（从指定节点发起 TCP ping 或 traceroute）
export const runLookingGlass = (data: { nodeId: number; type: 'ping' | 'traceroute' | 'mtr' | 'dns' | 'icmp_ping'; target: string }) => Network.post("/lookingGlass/run", data);

// 套餐CRUD操作 - 全部使用POST请求
export const createPackagePlan = (data: any) => Network.post("/package/create", data);
export const getPackagePlanList = () => Network.post("/package/list");
export const updatePackagePlan = (data: any) => Network.post("/package/update", data);
export const deletePackagePlan = (id: number) => Network.post("/package/delete", { id });
export const batchDeletePackagePlans = (ids: number[]) => Network.post("/package/batchDelete", { ids });
export const reorderPackagePlans = (plans: Array<{ id: number; sort: number }>) => Network.post("/package/reorder", { plans });
// 把套餐的流量 / 用户组 / 规则数 / 限速推送给持有此套餐的用户，返回推送到的用户数
export const pushPackagePlanUpdate = (data: { id: number; flow: boolean; group: boolean; rules: boolean; limits: boolean }) => Network.post("/package/pushUpdate", data);

// 订单相关操作 - 全部使用POST请求
async function submitWalletOrder(path: string, details: object, checkout: Omit<WalletRequest, 'requestId'>, session: string | null) {
  const sessionChanged = { code: 401, data: null, msg: tr("登录状态已改变，请重新操作") };
  if (!session || getToken() !== session) return sessionChanged;
  const storageKey = walletStorageKey(`wallet-order:${getUserIdFromToken(session)}:${path}:${JSON.stringify(details)}`);
  const request = await getWalletRequest(storageKey, checkout);
  // Keep the checkout language out of the retry key so switching languages reuses a pending order.
  const payload = path === '/recharge/create' ? { ...details, ...request, language: locale } : { ...details, ...request };
  const result = await Network.post(path, payload, undefined, session);
  if (!result || typeof result.code !== 'number' || result.deliveryUnknown) {
    return { code: -1, data: null, msg: tr("暂时无法确认订单结果，请重新提交同一操作以查询结果") };
  }
  const pendingCheckout = path === '/recharge/create' && result.code === 0 && result.data?.orderStatus === 0;
  if (!result.data?.pending && !pendingCheckout && ![401, 403, 429].includes(result.code)) {
    await completeWalletRequest(storageKey, request.requestId);
  }
  return getToken() === session ? result : sessionChanged;
}

export const purchasePackage = (packageId: number, redeemCode?: string, renewalState?: string, previousOrderNo?: string, session = getToken()) =>
  submitWalletOrder('/order/purchase', { packageId, redeemCode: redeemCode?.trim() || undefined }, { renewalState, previousOrderNo }, session);
export const redeemPackageCode = (redeemCode: string, previousOrderNo?: string, session = getToken()) =>
  submitWalletOrder('/order/redeem', { redeemCode: redeemCode.trim() }, { previousOrderNo }, session);
export const getRechargeOrderStatus = (orderNo: string) => Network.post("/recharge/status", { orderNo });
export const cancelUnrecoverable = (orderNo: string, session = getToken()) => Network.post("/recharge/cancelUnrecoverable", { orderNo }, undefined, session);
export const resumeRechargeOrder = (orderNo: string, session = getToken()) => Network.post("/recharge/resume", { orderNo }, undefined, session);
export const createRechargeOrder = (amount: number, channelId: string, payType?: string, replaceCancelledOrderNo?: string, session = getToken()) =>
  submitWalletOrder('/recharge/create', { amount, channelId, payType }, { replaceCancelledOrderNo }, session);
export const getOrderList = () => Network.post("/order/list");
export const getAdminOrderList = () => Network.post("/order/admin/list");
interface ManualEntry { userId: number; info: string; amount: number }
export interface EntryPreview { userName: string; before: string; after: string; requestId?: string }
export const previewManualOrder = (data: ManualEntry) => Network.post<EntryPreview>("/order/manualPreview", data);
export const createManualOrder = (data: ManualEntry & { expectedBalance: string; requestId: string }) =>
  Network.post("/order/manualCreate", data);
export const batchDeleteOrders = (ids: number[]) => Network.post("/order/batchDelete", { ids });
export const updateOrderStatus = (id: number, orderStatus: number) => Network.post("/order/updateStatus", { id, orderStatus });

// 兑换码相关操作 - 全部使用POST请求
export const batchCreateRedeemCodes = (data: any) => Network.post("/redeemCode/batchCreate", data);
export const getRedeemCodeList = () => Network.post("/redeemCode/list");
export const deleteRedeemCode = (id: number) => Network.post("/redeemCode/delete", { id });

// 邀请记录
export const getInviteRecords = () => Network.post("/order/invite/list");
export const previewInviteRecord = (data: ManualEntry) =>
  Network.post<EntryPreview>("/order/invite/preview", data);
export const createInviteRecord = (data: ManualEntry & { expectedBalance: string }) =>
  Network.post("/order/invite/manualCreate", data);
export const archiveInviteRecords = (ids: number[]) => Network.post("/order/invite/batchDelete", ids);

// 任务重试队列相关操作 - 全部使用POST请求
export const getTaskQueueList = () => Network.post("/taskQueue/list");

// 管理员仪表盘聚合统计
export const getDashboardFlowStats = () => Network.post("/dashboard/flowStats");
export const getDashboardRechargeStats = () => Network.post("/dashboard/rechargeStats");
export const getTaskQueueHealth = () => Network.post("/taskQueue/health");
export const getTaskQueueOverview = () => Network.post("/taskQueue/overview");
export const getTaskQueueErrorLogs = () => Network.post("/taskQueue/errorLogs");
export const retryTaskQueue = (id: number) => Network.post("/taskQueue/retry", { id });
export const deleteTaskQueue = (id: number) => Network.post("/taskQueue/delete", { id });

// 设备组CRUD操作 - 全部使用POST请求
export interface DeviceCategory { id: number; name: string }
export const listDeviceCategories = () => Network.post<DeviceCategory[]>("/deviceCategory/list");
export const createDeviceCategory = (name: string) => Network.post("/deviceCategory/create", { name });
export const updateDeviceCategory = (id: number, name: string) => Network.post("/deviceCategory/update", { id, name });
export const deleteDeviceCategory = (id: number) => Network.post("/deviceCategory/delete", { id });

export const createDeviceGroup = (data: any) => Network.post("/deviceGroup/create", data);
export const createDeviceGroupWithNode = (data: any) => Network.post("/deviceGroup/createWithNode", data);
export const getDeviceGroupList = () => Network.post("/deviceGroup/list");
export const updateDeviceGroup = (data: any) => Network.post("/deviceGroup/update", data);
export const updateDeviceGroupWithNode = (data: any) => Network.post("/deviceGroup/updateWithNode", data);
export const deleteDeviceGroup = (id: number) => Network.post("/deviceGroup/delete", { id });
export const batchDeleteDeviceGroups = (ids: number[]) => Network.post("/deviceGroup/batchDelete", { ids });
export const reorderDeviceGroups = (groups: Array<{ id: number; sort: number }>) => Network.post("/deviceGroup/reorder", { groups });
export const updateDeviceGroupOfflineConfig = (groups: Array<{ id: number; offlineGraceEnabled: boolean; offlineGraceSeconds: number | null; offlineRetainEnabled: boolean; offlineRetainSeconds: number | null }>) => Network.post("/deviceGroup/offlineConfig", { groups });

// 单端隧道：普通用户自建设备组 - 全部使用POST请求
export const createUserDeviceGroup = (data: any) => Network.post("/userDeviceGroup/create", data);
export const getMyDeviceGroupList = () => Network.post("/userDeviceGroup/list");
export const updateUserDeviceGroup = (data: any) => Network.post("/userDeviceGroup/update", data);
export const deleteUserDeviceGroup = (id: number) => Network.post("/userDeviceGroup/delete", { id });
export const getMyDeviceGroupInstallCommand = (id: number) => Network.post("/userDeviceGroup/install", { id });
export const resetMyDeviceGroupSecret = (id: number) => Network.post("/userDeviceGroup/resetSecret", { id });
export const clearMyDeviceGroupFlow = (ids: number[]) => Network.post("/userDeviceGroup/clearFlow", { ids });

// 节点CRUD操作 - 全部使用POST请求
export const createNode = (data: any) => Network.post("/node/create", data);
export const getNodeList = () => Network.post("/node/list");
export const getNodeRegions = () => Network.post("/node/regions");
export const getProbeNodes = () => Network.post("/node/list?probe=true");
export const getProbeDeviceGroups = () => Network.post("/deviceGroup/list?probe=true");
export const updateNode = (data: any) => Network.post("/node/update", data);
export const deleteNode = (id: number) => Network.post("/node/delete", { id });
export const getNodeInstallCommand = (id: number) => Network.post("/node/install", { id });
export const getNodeConfig = (id: number) => Network.post("/node/config", { id });
export const resetNodeSecret = (id: number) => Network.post("/node/resetSecret", { id });

// 隧道CRUD操作 - 全部使用POST请求
export const createTunnel = (data: any) => Network.post("/tunnel/create", data);
export const getTunnelList = () => Network.post("/tunnel/list");
export const updateTunnel = (data: any) => Network.post("/tunnel/update", data);
export const deleteTunnel = (id: number) => Network.post("/tunnel/delete", { id });
// 诊断要依次对多段做 TCP ping，次数可配置，耗时可能超过默认的 30 秒请求超时
const DIAGNOSE_TIMEOUT_MS = 150000;
async function diagnoseInParts(path: string, params: Record<string, number>) {
  const first = await Network.post(path, { ...params, probeIndex: 0 }, DIAGNOSE_TIMEOUT_MS);
  const count = first.data?.probeCount;
  if (first.code !== 0 || !Number.isInteger(count) || count <= 1) {
    return first;
  }

  const version = first.data.probePlanVersion;
  if (typeof version !== "string") {
    return Network.post(path, params, DIAGNOSE_TIMEOUT_MS);
  }

  const results = [...first.data.results];
  const dispatchStats = { ...first.data.dispatchStats };
  for (let probeIndex = 1; probeIndex < count; probeIndex++) {
    const part = await Network.post(path, { ...params, probeIndex }, DIAGNOSE_TIMEOUT_MS);
    if (part.code !== 0) {
      return part;
    }
    if (part.data?.probePlanVersion !== version || part.data.probeCount !== count ||
        part.data.results?.length !== 1) {
      return { code: -1, msg: tr("诊断段已变更，请重新诊断"), data: null };
    }

    results.push(...part.data.results);
    dispatchStats.sent += part.data.dispatchStats.sent;
    dispatchStats.failed += part.data.dispatchStats.failed;
    dispatchStats.recovered += part.data.dispatchStats.recovered;
  }
  return { ...first, data: { ...first.data, results, dispatchStats } };
}

export const diagnoseTunnel = (tunnelId: number) => diagnoseInParts("/tunnel/diagnose", { tunnelId });

// 用户隧道权限管理操作 - 全部使用POST请求
export const assignUserTunnel = (data: any) => Network.post("/tunnel/user/assign", data);
export const getUserTunnelList = (queryData: any = {}) => Network.post("/tunnel/user/list", queryData);
export const removeUserTunnel = (params: any) => Network.post("/tunnel/user/remove", params);
export const updateUserTunnel = (data: any) => Network.post("/tunnel/user/update", data);
export const userTunnel = () => Network.post("/tunnel/user/tunnel");

// 转发CRUD操作 - 全部使用POST请求
export const checkForwardCreateAccess = (userId: number | null) => Network.post("/forward/checkCreateAccess", { userId });
export const createForward = (data: any) => Network.post("/forward/create", data);
export const getForwardList = () => Network.post("/forward/list");
export const updateForward = (data: any) => Network.post("/forward/update", data);
export const deleteForward = (id: number) => Network.post("/forward/delete", { id });
export const forceDeleteForward = (id: number) => Network.post("/forward/forceDelete", { id });
export const clearForwardFlow = (ids: number[]) => Network.post("/forward/clearFlow", { ids });

// 转发服务控制操作 - 通过Java后端接口
export const pauseForwardService = (forwardId: number) => Network.post("/forward/pause", { id: forwardId });
export const resumeForwardService = (forwardId: number) => Network.post("/forward/resume", { id: forwardId });

// 转发诊断操作
export const diagnoseForward = (forwardId: number) => diagnoseInParts("/forward/diagnose", { forwardId });

// 转发排序操作
export const updateForwardOrder = (data: { forwards: Array<{ id: number; inx: number }> }) => Network.post("/forward/updateOrder", data);
export const getForwardDailyFlow = (userId?: number) => Network.post("/forward/dailyFlow", userId ? { userId } : {});

// 转发规则分组CRUD操作 - 全部使用POST请求
export const createForwardGroup = (data: any) => Network.post("/forwardGroup/create", data);
export const getForwardGroupList = () => Network.post("/forwardGroup/list");
export const updateForwardGroup = (data: any) => Network.post("/forwardGroup/update", data);
export const deleteForwardGroup = (id: number) => Network.post("/forwardGroup/delete", { id });

// 重置流量接口
export const resetUserFlow = (data: { id: number; type: number }) => Network.post("/user/reset", data);

// 网站配置相关接口
export const getConfigs = (publicOnly = false) => Network.post(publicOnly ? "/config/list?publicOnly=true" : "/config/list");
export const getConfigByName = (name: string) => Network.post("/config/get", { name });
export const getBackendInfo = () => Network.post("/config/backendInfo");
export const updateConfigs = (configMap: Record<string, string>) => Network.post("/config/update", configMap);


// 验证码相关接口
// 生成、校验验证码由登录页的验证码组件直接请求 captcha/generate、captcha/verify
export const checkCaptcha = () => Network.post("/captcha/check");
