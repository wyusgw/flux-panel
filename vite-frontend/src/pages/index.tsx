import { tr } from "../i18n/index.ts";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Divider } from "@heroui/divider";
import { useState, useEffect, useRef } from "react";
import { useNavigate, Link } from "react-router-dom";
import toast from 'react-hot-toast';
import axios from 'axios';
import DefaultLayout from "@/layouts/default";
import { login, LoginData, checkCaptcha } from "@/api";
import { ThirdPartyCaptcha, type ThirdPartyProvider } from "@/components/third-party-captcha";
import { getCachedConfigSync, getCachedConfigs } from "@/config/site";
import { UserIcon, LockIcon, EyeIcon, EyeOffIcon } from "@/components/icons";
import { localizeCaptcha } from "@/utils/localize-captcha";
import "@/utils/tac.css";
import "@/utils/tac.min.js";
import bgImage from "@/images/bg.jpg";


interface LoginForm {
  username: string;
  password: string;
  captchaId: string;
}



interface CaptchaConfig {
  requestCaptchaDataUrl: string;
  validCaptchaUrl: string;
  bindEl: string;
  validSuccess: (res: any, captcha: any, tac: any) => void;
  validFail?: (res: any, captcha: any, tac: any) => void;
  btnCloseFun?: (event: any, tac: any) => void;
  btnRefreshFun?: (event: any, tac: any) => void;
}

interface CaptchaStyle {
  btnUrl?: string;
  bgUrl?: string;
  logoUrl?: string | null;
  moveTrackMaskBgColor?: string;
  moveTrackMaskBorderColor?: string;
}

export default function IndexPage() {
  const [form, setForm] = useState<LoginForm>({
    username: "",
    password: "",
    captchaId: "",
  });
  const [loading, setLoading] = useState(false);
  const [errors, setErrors] = useState<Partial<LoginForm>>({});
  const [showCaptcha, setShowCaptcha] = useState(false);
  // 第三方验证码（Google / Cloudflare）：不为 null 时显示对应的验证弹层
  const [thirdParty, setThirdParty] = useState<{ provider: ThirdPartyProvider; siteKey: string } | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const [allowRegister, setAllowRegister] = useState(() => getCachedConfigSync('allow_register') === 'true');
  const navigate = useNavigate();
  const tacInstanceRef = useRef<any>(null);
  const captchaContainerRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (showCaptcha && captchaContainerRef.current) {
      return localizeCaptcha(captchaContainerRef.current, tr);
    }
  }, [showCaptcha]);

  // 清理验证码实例
  useEffect(() => {
    return () => {
      if (tacInstanceRef.current) {
        tacInstanceRef.current.destroyWindow();
        tacInstanceRef.current = null;
      }
    };
  }, []);
  // 站点关闭注册时，登录页不显示"前往注册"入口
  useEffect(() => {
    getCachedConfigs().then((configs) => {
      if (configs.allow_register !== undefined) setAllowRegister(configs.allow_register === 'true');
    }).catch(() => {});
  }, []);
  // 验证表单
  const validateForm = (): boolean => {
    const newErrors: Partial<LoginForm> = {};

    if (!form.username.trim()) {
      newErrors.username = tr("请输入用户名");
    }

    if (!form.password.trim()) {
      newErrors.password = tr("请输入密码");
    } else if (form.password.length < 5) {
      newErrors.password = tr("密码长度至少5位");
    }


    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  // 处理输入变化
  const handleInputChange = (field: keyof LoginForm, value: string) => {
    setForm(prev => ({ ...prev, [field]: value }));
    // 清除该字段的错误
    if (errors[field]) {
      setErrors(prev => ({ ...prev, [field]: undefined }));
    }
  };

  // 初始化验证码
  const initCaptcha = async () => {
    if (!window.TAC || !captchaContainerRef.current) {
      return;
    }

    try {
      // 清理之前的验证码实例
      if (tacInstanceRef.current) {
        tacInstanceRef.current.destroyWindow();
        tacInstanceRef.current = null;
      }

      // 验证码请求使用与面板 API 相同的地址。
      const baseURL = axios.defaults.baseURL || (import.meta.env.VITE_API_BASE ? `${import.meta.env.VITE_API_BASE}/api/v1/` : '/api/v1/');
      
      const config: CaptchaConfig = {
        requestCaptchaDataUrl: `${baseURL}captcha/generate`,
        validCaptchaUrl: `${baseURL}captcha/verify`, 
        bindEl: "#captcha-container",
        validSuccess: (res: any, _: any, tac: any) => {
          

          form.captchaId = res.data.validToken

          setShowCaptcha(false);
          tac.destroyWindow();
          performLogin();
        },
        validFail: (_: any, _captcha: any, tac: any) => {
          tac.reloadCaptcha();
        },
        btnCloseFun: (_event: any, tac: any) => {
          setShowCaptcha(false);
          tac.destroyWindow();
          setLoading(false);
        },
        btnRefreshFun: (_event: any, tac: any) => {
          tac.reloadCaptcha();
        }
      };

      // 检测暗黑模式
      const isDarkMode = document.documentElement.classList.contains('dark') || 
                        document.documentElement.getAttribute('data-theme') === 'dark' ||
                        window.matchMedia('(prefers-color-scheme: dark)').matches;
      
      // 根据主题调整颜色
      const trackColor = isDarkMode ? "#4a5568" : "#7db0be"; // 暗黑模式使用更深的灰蓝色
      
      const style: CaptchaStyle = {
        bgUrl: bgImage,
        logoUrl: null,
        moveTrackMaskBgColor: trackColor,
        moveTrackMaskBorderColor: trackColor
      };

      tacInstanceRef.current = new window.TAC(config, style);
      tacInstanceRef.current.init();

    } catch (error) {
      console.error('初始化验证码失败:', error);
      toast.error(tr("验证码初始化失败，请刷新页面重试"));
      setShowCaptcha(false);
      setLoading(false);
    }
  };

  // 执行登录请求
  const performLogin = async (captchaToken?: string) => {


    try {
      const loginData: LoginData = {
        username: form.username.trim(),
        password: form.password,
        captchaId: form.captchaId,
        ...(captchaToken ? { captchaToken } : {}),
      };

      const response = await login(loginData);
      
      if (response.code !== 0) {
        toast.error(tr(response.msg || "登录失败"));
        return;
      }

      // 保存登录信息
      localStorage.setItem('token', response.data.token);
      localStorage.setItem("role_id", response.data.role_id.toString());
      localStorage.setItem("name", response.data.name);
      localStorage.setItem("admin", (response.data.role_id === 0).toString());

      // 检测到默认账号密码：不再强制跳转到独立的修改密码页面阻断使用，
      // 而是正常进入主页，由布局组件提示后跳转到个人中心账户设置的重置密码区域（不阻塞使用）
      if (response.data.requirePasswordChange) {
        localStorage.setItem('promptPasswordChange', 'true');
      }

      // 登录成功
      toast(tr("登录成功"));
      navigate("/dashboard");

    } catch (error) {
      console.error('登录错误:', error);
      toast.error(tr("网络错误，请稍后重试"));
    } finally {
      setLoading(false);
    }
  };

  const handleLogin = async () => {
    if (loading || !validateForm()) return;

    setLoading(true);

    try {
      // 先检查是否需要验证码
      const checkResponse = await checkCaptcha();
      
      if (checkResponse.code !== 0) {
        toast.error(tr("检查验证码状态失败，请重试") + tr(checkResponse.msg || ""));
        setLoading(false);
        return;
      }

      // 根据返回值决定是否显示验证码：0 不需要，1 内置验证码，2 Google reCAPTCHA，3 Cloudflare Turnstile
      if (checkResponse.data === 0) {
        // 不需要验证码，直接登录
        await performLogin();
      } else if (checkResponse.data === 2 || checkResponse.data === 3) {
        const provider: ThirdPartyProvider = checkResponse.data === 2 ? 'GOOGLE' : 'CLOUDFLARE';
        const configs = await getCachedConfigs();
        const siteKey = (provider === 'GOOGLE' ? configs.captcha_google_site_key : configs.captcha_cloudflare_site_key) || '';
        if (!siteKey) {
          toast.error(tr("验证码站点密钥未配置，请联系管理员"));
          setLoading(false);
          return;
        }
        setThirdParty({ provider, siteKey });
      } else {
        // 需要验证码，显示验证码弹层
        setShowCaptcha(true);
        // 延时初始化验证码，确保DOM已渲染
        setTimeout(() => {
          initCaptcha();
        }, 100);
      }
    } catch (error) {
      console.error('检查验证码状态错误:', error);
      toast.error(tr("网络错误，请稍后重试") + error);
      setLoading(false);
    }
  };


  const handleKeyPress = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && !loading) {
      handleLogin();
    }
  };

  return (
    <DefaultLayout>
      <section className="flex flex-col items-center gap-4 pt-6 pb-20 sm:pt-[90px]">
        <div className="w-full max-w-[400px] px-4 sm:px-0">
          <Card className="auth-card w-full" aria-busy={loading}>
            <CardHeader className="px-6 py-4">
              <h1 className="text-base font-bold text-foreground">{tr("登录")}</h1>
            </CardHeader>
            <Divider />
            <CardBody className="px-6 py-6">
              <div className="flex flex-col gap-6">
                <Input autoComplete="off"
                  size="sm"
                  placeholder={tr("用户名")}
                  value={form.username}
                  onChange={(e) => handleInputChange('username', e.target.value)}
                  onKeyDown={handleKeyPress}
                  variant="bordered"
                  isDisabled={loading}
                  isInvalid={!!errors.username}
                  errorMessage={errors.username}
                  startContent={<UserIcon className="w-4 h-4 text-gray-400 dark:text-gray-300 flex-shrink-0" />}
                />

                <Input autoComplete="off"
                  size="sm"
                  placeholder={tr("密码")}
                  type={showPassword ? "text" : "password"}
                  value={form.password}
                  onChange={(e) => handleInputChange('password', e.target.value)}
                  onKeyDown={handleKeyPress}
                  variant="bordered"
                  isDisabled={loading}
                  isInvalid={!!errors.password}
                  errorMessage={errors.password}
                  startContent={<LockIcon className="w-4 h-4 text-gray-400 dark:text-gray-300 flex-shrink-0" />}
                  endContent={
                    <button
                      type="button"
                      className="text-gray-400 dark:text-gray-300 hover:text-gray-600 dark:hover:text-white focus:outline-none"
                      onClick={() => setShowPassword(prev => !prev)}
                      disabled={loading}
                      tabIndex={-1}
                    >
                      {showPassword ? <EyeIcon className="w-4 h-4" /> : <EyeOffIcon className="w-4 h-4" />}
                    </button>
                  }
                />

                <div className="flex items-center gap-3.5">
                  <Button
                    size="sm"
                    color="primary"
                    className="auth-submit"
                    onClick={handleLogin}
                    isDisabled={loading}
                    aria-label={loading ? tr("正在登录") : undefined}
                  >
                    {tr("登 录")}
                  </Button>

                  {allowRegister && (
                    <Link to="/register" className="auth-link text-small">
                      {tr("前往注册")}
                    </Link>
                  )}
                </div>
              </div>
            </CardBody>
          </Card>
        </div>

        {/* 第三方验证码弹层（Google reCAPTCHA / Cloudflare Turnstile） */}
        {thirdParty && (
          <ThirdPartyCaptcha
            provider={thirdParty.provider}
            siteKey={thirdParty.siteKey}
            onToken={(token) => { setThirdParty(null); performLogin(token); }}
            onCancel={() => { setThirdParty(null); setLoading(false); }}
            onError={(message) => { toast.error(message); setThirdParty(null); setLoading(false); }}
          />
        )}

        {/* 验证码弹层 */}
        {showCaptcha && (
          <div className="fixed inset-0 z-50 flex items-center justify-center">
            {/* 背景遮罩层 - 模糊效果，暗黑模式下更深 */}
            <div className="absolute inset-0 bg-black/60 dark:bg-black/80 backdrop-blur-sm captcha-backdrop-enter" />
           {/* 验证码容器 */}
           <div className="mb-4">
                <div 
                  id="captcha-container" 
                  ref={captchaContainerRef}
                  className="w-full flex justify-center"
                  style={{
                    filter: document.documentElement.classList.contains('dark') || 
                           document.documentElement.getAttribute('data-theme') === 'dark' ||
                           window.matchMedia('(prefers-color-scheme: dark)').matches 
                           ? 'brightness(0.8) contrast(0.9)' : 'none'
                  }}
                />
              </div>
          </div>
        )}
      </section>
    </DefaultLayout>
  );
}
