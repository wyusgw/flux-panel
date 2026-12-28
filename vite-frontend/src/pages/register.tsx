import { tr } from "../i18n/index.ts";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Divider } from "@heroui/divider";
import { useState, useEffect } from "react";
import { useNavigate, Link } from "react-router-dom";
import toast from 'react-hot-toast';
import DefaultLayout from "@/layouts/default";
import { inviteRegistrationPolicy } from "@/utils/invite-registration";
import { ToastErrorIcon, ToastSuccessIcon } from "@/components/toast-icons";
import { checkUsernameAvailable, register } from "@/api";
import { getCachedConfigSync, fetchSiteConfigs } from "@/config/site";
import { UserIcon, LockIcon, TicketIcon, EyeIcon, EyeOffIcon } from "@/components/icons";

const USERNAME_TAKEN = tr("用户名已被占用");

function isUsernameTakenMessage(message: string) {
  return ['用戶名已被占用', '用户名已被占用', '用户名已存在', '用户名已被其他用户使用'].includes(message);
}

interface RegisterForm {
  username: string;
  password: string;
  confirmPassword: string;
  inviteCode: string;
  telegramBindCode: string;
}

function FieldStatus({ error, success }: { error?: string; success?: string }) {
  return (
    <span role="status" className="inline-flex shrink-0">
      {error ? <ToastErrorIcon /> : success ? <ToastSuccessIcon /> : null}
      <span className="sr-only">{error || success}</span>
    </span>
  );
}

export default function RegisterPage() {
  const [form, setForm] = useState<RegisterForm>({
    username: "",
    password: "",
    confirmPassword: "",
    inviteCode: "",
    telegramBindCode: "",
  });
  const [loading, setLoading] = useState(false);
  const [errors, setErrors] = useState<Partial<RegisterForm>>({});
  const [showPassword, setShowPassword] = useState(false);
  const [showConfirmPassword, setShowConfirmPassword] = useState(false);
  // disabled-不显示邀请码；optional-显示但选填；required-显示且必填
  const [invitePolicy, setInvitePolicy] = useState<'disabled' | 'optional' | 'required'>(() => {
    return inviteRegistrationPolicy(getCachedConfigSync('invite_register_policy'), getCachedConfigSync('invite_enabled'));
  });
  const [requireTelegram, setRequireTelegram] = useState(getCachedConfigSync('invite_require_telegram') === 'true');
  const [bot, setBot] = useState(getCachedConfigSync('telegram_bot_username') || '');
  const verifyTelegram = requireTelegram && invitePolicy !== 'disabled' && !!form.inviteCode.trim();
  const navigate = useNavigate();

  useEffect(() => {
    fetchSiteConfigs(true).then((configs) => {
      setRequireTelegram(configs.invite_require_telegram === 'true');
      setBot(configs.telegram_bot_username || '');
      setInvitePolicy(inviteRegistrationPolicy(configs.invite_register_policy, configs.invite_enabled));
    }).catch(() => {});
  }, []);

  const username = form.username.trim();
  const [checked, setChecked] = useState<{ name: string; available?: boolean } | null>(null);
  const validLength = username.length >= 3 && username.length <= 50;
  const result = checked?.name === username ? checked : null;
  const nameError = errors.username || (username && !validLength ? tr("用户名长度需在3-50位之间") : '') ||
    (result?.available === false ? USERNAME_TAKEN : '');
  const mismatch = !!form.confirmPassword && form.confirmPassword !== form.password;
  const confirmError = mismatch ? tr("两次密码输入不一致") : (!form.confirmPassword ? errors.confirmPassword : undefined);

  useEffect(() => {
    setChecked(null);
    if (!validLength) return;
    let active = true;
    const timer = window.setTimeout(async () => {
      const response = await checkUsernameAvailable(username);
      if (!active) return;
      const available = response.code === 0 && typeof response.data === 'boolean'
        ? response.data
        : isUsernameTakenMessage(response.msg) ? false : undefined;
      setChecked({ name: username, available });
    }, 350);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [username, validLength]);

  const validateForm = (): boolean => {
    const newErrors: Partial<RegisterForm> = {};

    if (!form.username.trim()) {
      newErrors.username = tr("请输入用户名");
    } else if (!validLength) {
      newErrors.username = tr("用户名长度需在3-50位之间");
    } else if (result?.available === false) {
      newErrors.username = USERNAME_TAKEN;
    }

    if (!form.password) {
      newErrors.password = tr("请输入密码");
    } else if (form.password.length < 5) {
      newErrors.password = tr("密码长度至少5位");
    }

    if (!form.confirmPassword) {
      newErrors.confirmPassword = tr("请再次输入密码");
    } else if (form.confirmPassword !== form.password) {
      newErrors.confirmPassword = tr("两次输入的密码不一致");
    }

    if (invitePolicy === 'required' && !form.inviteCode.trim()) {
      newErrors.inviteCode = tr("请输入邀请码");
    }

    if (verifyTelegram && !form.telegramBindCode.trim()) newErrors.telegramBindCode = tr("请输入 Telegram 验证码");
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleInputChange = (field: keyof RegisterForm, value: string) => {
    setForm(prev => ({ ...prev, [field]: value }));
    if (errors[field]) {
      setErrors(prev => ({ ...prev, [field]: undefined }));
    }
  };

  const handleRegister = async () => {
    if (!validateForm()) return;

    setLoading(true);
    try {
      const response = await register({
        username: form.username.trim(),
        password: form.password,
        confirmPassword: form.confirmPassword,
        telegramBindCode: verifyTelegram ? form.telegramBindCode.trim() : undefined,
        inviteCode: invitePolicy !== 'disabled' ? form.inviteCode.trim() : undefined,
      });

      if (response.code !== 0) {
        if (isUsernameTakenMessage(response.msg)) {
          setChecked({ name: username, available: false });
          setErrors(prev => ({ ...prev, username: USERNAME_TAKEN }));
          return;
        }
        toast.error(tr(response.msg || "注册失败"));
        return;
      }

      toast.success(tr("注册成功，请登录"));
      navigate("/");
    } catch (error) {
      console.error('注册错误:', error);
      toast.error(tr("网络错误，请稍后重试"));
    } finally {
      setLoading(false);
    }
  };

  const handleKeyPress = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && !loading) {
      handleRegister();
    }
  };

  return (
    <DefaultLayout>
      <section className="flex flex-col items-center gap-4 pt-6 pb-20 sm:pt-[90px]">
        <div className="w-full max-w-[400px] px-4 sm:px-0">
          <Card className="auth-card register-card w-full">
            <CardHeader className="px-6 py-4">
              <h1 className="text-base font-bold text-foreground">{tr("注册")}</h1>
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
                  aria-label={tr("用户名")}
                  isInvalid={!!nameError}
                  classNames={{ errorMessage: "text-sm leading-5" }}
                  errorMessage={nameError}
                  description={result && result.available === undefined && !nameError ? tr("暂时无法检查用户名，提交时将再次验证") : undefined}
                  endContent={<FieldStatus error={nameError} success={result?.available ? tr("用户名可用") : undefined} />}
                  startContent={<UserIcon className="w-4 h-4 text-gray-400 dark:text-gray-300 flex-shrink-0" />}
                />

                <Input autoComplete="off"
                  size="sm"
                  className={nameError === USERNAME_TAKEN ? "-mt-5" : undefined}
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
                      tabIndex={-1}
                    >
                      {showPassword ? <EyeIcon className="w-4 h-4" /> : <EyeOffIcon className="w-4 h-4" />}
                    </button>
                  }
                />

                <Input autoComplete="off"
                  size="sm"
                  placeholder={tr("确认密码")}
                  type={showConfirmPassword ? "text" : "password"}
                  value={form.confirmPassword}
                  onChange={(e) => handleInputChange('confirmPassword', e.target.value)}
                  onKeyDown={handleKeyPress}
                  variant="bordered"
                  isDisabled={loading}
                  aria-label={tr("确认密码")}
                  isInvalid={!!confirmError}
                  errorMessage={confirmError}
                  startContent={<LockIcon className="w-4 h-4 text-gray-400 dark:text-gray-300 flex-shrink-0" />}
                  endContent={
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        className="text-gray-400 dark:text-gray-300 hover:text-gray-600 dark:hover:text-white focus:outline-none"
                        onClick={() => setShowConfirmPassword(prev => !prev)}
                        tabIndex={-1}
                      >
                        {showConfirmPassword ? <EyeIcon className="w-4 h-4" /> : <EyeOffIcon className="w-4 h-4" />}
                      </button>
                      <FieldStatus error={confirmError} success={form.confirmPassword && !mismatch ? tr("两次密码一致") : undefined} />
                    </div>
                  }
                />

                {invitePolicy !== 'disabled' && (
                  <Input autoComplete="off"
                    size="sm"
                    placeholder={invitePolicy === 'required' ? tr("邀请码") : tr("邀请码(选填)")}
                    value={form.inviteCode}
                    onChange={(e) => handleInputChange('inviteCode', e.target.value)}
                    onKeyDown={handleKeyPress}
                    variant="bordered"
                    isDisabled={loading}
                    isInvalid={!!errors.inviteCode}
                    errorMessage={errors.inviteCode}
                    isRequired={invitePolicy === 'required'}
                    startContent={<TicketIcon className="w-4 h-4 text-gray-400 dark:text-gray-300 flex-shrink-0" />}
                  />
                )}

                {verifyTelegram && (
                  <div className="space-y-1">
                    <Input label={tr("Telegram 验证码")} size="sm" variant="bordered" autoComplete="one-time-code"
                      value={form.telegramBindCode} onValueChange={value => handleInputChange('telegramBindCode', value)}
                      onKeyDown={handleKeyPress} isRequired isDisabled={loading}
                      isInvalid={!!errors.telegramBindCode} errorMessage={errors.telegramBindCode} />
                    <div className="text-xs text-default-500">
                      {/^[a-zA-Z0-9_]+$/.test(bot)
                        ? <a className="text-primary" href={`https://t.me/${bot}?start=invite`} target="_blank" rel="noreferrer">{tr("向 @")}{bot} {tr("领取验证码")}</a>
                        : tr("在站点 Telegram 机器人的私聊中发送 /invite 领取")}
                    </div>
                  </div>
                )}

                <div className="flex items-center gap-3.5">
                  <Button
                    size="sm"
                    color="primary"
                    className="auth-submit"
                    onClick={handleRegister}
                    isLoading={loading}
                    disabled={loading}
                  >
                    {loading ? tr("注册中...") : tr("注 册")}
                  </Button>

                  <Link to="/" className="auth-link text-small">
                    {tr("前往登录")}
                  </Link>
                </div>
              </div>
            </CardBody>
          </Card>
        </div>
      </section>
    </DefaultLayout>
  );
}
