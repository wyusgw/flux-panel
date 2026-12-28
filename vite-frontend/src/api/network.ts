import { tr } from "../i18n/index.ts";
import axios, { AxiosResponse } from 'axios';
import { matchPath } from 'react-router-dom';

const baseURL = import.meta.env.VITE_API_BASE ? `${import.meta.env.VITE_API_BASE}/api/v1/` : '/api/v1/';
axios.defaults.baseURL = baseURL;

// 用 API 地址的协议、主机和端口生成节点安装命令。
const getPanelOrigin = (): string => {
  try {
    return new URL(baseURL, window.location.href).origin;
  } catch {
    return window.location.origin;
  }
};

interface ApiResponse<T = any> {
  code: number;
  msg: string;
  data: T;
  deliveryUnknown?: boolean;
}

// 处理token失效的逻辑
function handleTokenExpired(requestToken: string | null) {
  if (window.localStorage.getItem('token') !== requestToken) return;
  // 清除localStorage中的token
  window.localStorage.removeItem('token');
  window.localStorage.removeItem('role_id');
  window.localStorage.removeItem('name');
  
  // 注册是公开页面，接口鉴权失败时保留表单，让页面显示对应的提示。
  const { pathname } = window.location;
  if (pathname !== '/' && !matchPath('/register', pathname)) {
    window.location.href = '/';
  }
}

// 检查响应是否为token失效
function isTokenExpired(response: ApiResponse) {
  // 没带 Token 时后端返回 403 + "Not logged in"
  if (response && response.code === 403 && response.msg === 'Not logged in') {
    return true;
  }
  return response && response.code === 401 && 
         (response.msg === '未登录或token已过期' || 
          response.msg === '无效的token或token已过期' ||
          response.msg === '无法获取用户权限信息');
}


// 后端出错时 HTTP 状态码不再是 200（400、401、403、500 等），但响应体仍是 { code, msg, data }，
// axios 会把它当异常抛出，这里取回响应体，页面照旧读 code / msg。没有响应体（断网、超时、网关错误页）才用通用提示
function responseFromError<T>(error: any, label: string, requestToken: string | null): ApiResponse<T> {
  const status = error?.response?.status;
  console.error(`${label}请求失败`, typeof status === 'number' ? status : tr("网络错误"));
  const body = error?.response?.data;
  if (body && typeof body === 'object' && typeof body.code === 'number') {
    if (isTokenExpired(body)) {
      handleTokenExpired(requestToken);
    }
    return error?.response?.status >= 500 ? { ...body, deliveryUnknown: true } : body as ApiResponse<T>;
  }
  // 旧版后端的 401 没有响应体也按登录失效处理
  if (error?.response?.status === 401) {
    handleTokenExpired(requestToken);
    return { code: 401, msg: tr("未登录或token已过期"), data: null as T };
  }
  return { code: -1, msg: error?.message || tr("网络请求失败"), data: null as T, deliveryUnknown: true };
}

const Network = {
  get: function<T = any>(path: string = '', data: any = {}): Promise<ApiResponse<T>> {
    const requestToken = window.localStorage.getItem('token');
    return new Promise(function(resolve) {
      axios.get(path, {
        params: data,
        timeout: 30000,
        headers: {
          "Authorization": requestToken,
          "X-Panel-Addr": getPanelOrigin()
        }
      })
        .then(function(response: AxiosResponse<ApiResponse<T>>) {
          // 检查是否token失效
          if (isTokenExpired(response.data)) {
            handleTokenExpired(requestToken);
          }
          resolve(response.data);
        })
        .catch(function(error: any) {
          resolve(responseFromError<T>(error, 'GET', requestToken));
        });
    });
  },

  post: function<T = any>(path: string = '', data: any = {}, timeout: number = 30000,
    expectedToken?: string | null): Promise<ApiResponse<T>> {
    const requestToken = window.localStorage.getItem('token');
    if (expectedToken !== undefined && (!expectedToken || requestToken !== expectedToken)) {
      return Promise.resolve({ code: 401, data: null as T, msg: tr("登录状态已改变，请重新操作") });
    }
    return new Promise(function(resolve) {
      axios.post(path, data, {
        timeout,
        headers: {
          "Authorization": requestToken,
          "Content-Type": "application/json",
          "X-Panel-Addr": getPanelOrigin()
        }
      })
        .then(function(response: AxiosResponse<ApiResponse<T>>) {
          // 检查是否token失效
          if (isTokenExpired(response.data)) {
            handleTokenExpired(requestToken);
          }
          resolve(response.data);
        })
        .catch(function(error: any) {
          resolve(responseFromError<T>(error, 'POST', requestToken));
        });
    });
  }
};

export default Network;
