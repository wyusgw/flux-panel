import axios, { AxiosResponse } from 'axios';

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
function handleTokenExpired() {
  // 清除localStorage中的token
  window.localStorage.removeItem('token');
  window.localStorage.removeItem('role_id');
  window.localStorage.removeItem('name');
  
  // 跳转到登录页面
  if (window.location.pathname !== '/') {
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
function responseFromError<T>(error: any, label: string): ApiResponse<T> {
  console.error(`${label}请求错误:`, error);
  const body = error?.response?.data;
  if (body && typeof body === 'object' && typeof body.code === 'number') {
    if (isTokenExpired(body)) {
      handleTokenExpired();
    }
    return error?.response?.status >= 500 ? { ...body, deliveryUnknown: true } : body as ApiResponse<T>;
  }
  // 旧版后端的 401 没有响应体也按登录失效处理
  if (error?.response?.status === 401) {
    handleTokenExpired();
    return { code: 401, msg: '未登录或token已过期', data: null as T };
  }
  return { code: -1, msg: error?.message || '网络请求失败', data: null as T, deliveryUnknown: true };
}

const Network = {
  get: function<T = any>(path: string = '', data: any = {}): Promise<ApiResponse<T>> {
    return new Promise(function(resolve) {
      axios.get(path, {
        params: data,
        timeout: 30000,
        headers: {
          "Authorization": window.localStorage.getItem('token'),
          "X-Panel-Addr": getPanelOrigin()
        }
      })
        .then(function(response: AxiosResponse<ApiResponse<T>>) {
          // 检查是否token失效
          if (isTokenExpired(response.data)) {
            handleTokenExpired();
          }
          resolve(response.data);
        })
        .catch(function(error: any) {
          resolve(responseFromError<T>(error, 'GET'));
        });
    });
  },

  post: function<T = any>(path: string = '', data: any = {}, timeout: number = 30000): Promise<ApiResponse<T>> {
    return new Promise(function(resolve) {
      axios.post(path, data, {
        timeout,
        headers: {
          "Authorization": window.localStorage.getItem('token'),
          "Content-Type": "application/json",
          "X-Panel-Addr": getPanelOrigin()
        }
      })
        .then(function(response: AxiosResponse<ApiResponse<T>>) {
          // 检查是否token失效
          if (isTokenExpired(response.data)) {
            handleTokenExpired();
          }
          resolve(response.data);
        })
        .catch(function(error: any) {
          resolve(responseFromError<T>(error, 'POST'));
        });
    });
  }
};

export default Network;
