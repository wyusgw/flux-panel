import { MenuOutlined } from "@/components/ant-icons";
import React, { startTransition, useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { Button } from "@heroui/button";
import toast from 'react-hot-toast';

import { ThemeSwitch } from '@/components/theme-switch';
import { UserMenu } from '@/components/user-menu';
import { ToastWarningIcon } from '@/components/toast-icons';
import { safeLogout } from '@/utils/logout';
import { consumePasswordChangePrompt } from '@/utils/auth';
import { useSiteName, getCachedConfigSync, getCachedConfigs } from '@/config/site';
import { PanelNavigation } from '@/components/panel-navigation';
export default function AdminLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const appName = useSiteName();
  const navigate = useNavigate();

  const [isMobile, setIsMobile] = useState(false);
  const [mobileMenuVisible, setMobileMenuVisible] = useState(false);
  const [username, setUsername] = useState('');
  const [isAdmin, setIsAdmin] = useState(() => {
    const stored = localStorage.getItem('admin');
    return stored === null ? parseInt(localStorage.getItem('role_id') || '1', 10) === 0 : stored === 'true';
  });
  const [singleTunnelEnabled, setSingleTunnelEnabled] = useState(() => getCachedConfigSync('user_device_group_enabled') === 'true');
  const [lookingGlassEnabled, setLookingGlassEnabled] = useState(() => getCachedConfigSync('allow_looking_glass') === 'true');

  // 检查移动端
  const checkMobile = () => {
    setIsMobile(window.innerWidth <= 768);
    if (window.innerWidth > 768) {
      setMobileMenuVisible(false);
    }
  };

  useEffect(() => {
    // 获取用户信息
    const name = localStorage.getItem('name') || 'Admin';
    
    // 兼容处理：如果没有admin字段，根据role_id判断（0为管理员）
    let adminFlag = localStorage.getItem('admin') === 'true';
    if (localStorage.getItem('admin') === null) {
      const roleId = parseInt(localStorage.getItem('role_id') || '1', 10);
      adminFlag = roleId === 0;
      // 补充设置admin字段，避免下次再次判断
      localStorage.setItem('admin', adminFlag.toString());
    }
    
    setUsername(name);
    setIsAdmin(adminFlag);

    // 检测到默认账号密码登录时，登录页会写入这个标记：不阻断使用，正常进入主页后
    // 提示一次并跳转到个人中心账户设置的重置密码区域，提醒一次即消费掉，不会每次导航都重新提示
    if (consumePasswordChangePrompt()) {
      toast('检测到您使用的是默认账号密码，为了账户安全请尽快修改', { icon: <ToastWarningIcon />, duration: 6000 });
      navigate('/accountCenter');
    }

    getCachedConfigs().then((configs) => {
      if (configs.user_device_group_enabled !== undefined) setSingleTunnelEnabled(configs.user_device_group_enabled === 'true');
      if (configs.allow_looking_glass !== undefined) setLookingGlassEnabled(configs.allow_looking_glass === 'true');
    }).catch(() => {});

    // 响应式检查
    checkMobile();
    window.addEventListener('resize', checkMobile);

    return () => {
      window.removeEventListener('resize', checkMobile);
    };
  }, []);

  // 退出登录
  const handleLogout = () => {
    safeLogout();
    navigate('/');
  };

  // 切换移动端菜单
  const toggleMobileMenu = () => {
    setMobileMenuVisible(!mobileMenuVisible);
  };

  // 隐藏移动端菜单
  const hideMobileMenu = () => {
    setMobileMenuVisible(false);
  };

  // 菜单点击处理
  // 节点状态页是独立的整页（不带侧边栏），点击时在新窗口打开，当前窗口保持不动
  const handleMenuClick = (path: string) => {
    if (path === '/node') {
      window.open(path, '_blank');
      if (isMobile) hideMobileMenu();
      return;
    }
    startTransition(() => navigate(path));
    if (isMobile) {
      hideMobileMenu();
    }
  };

  return (
    <div className="admin-shell flex flex-col min-h-screen bg-gray-100 dark:bg-black">
      {/* 顶栏：横跨整个窗口，左侧站点名称，右侧用户菜单与主题切换；侧边栏从顶栏下方开始，直接以菜单项起头 */}
      <header className="app-topbar h-16 flex items-center justify-between px-4 sm:px-6 relative z-10 shrink-0">
        <div className="flex items-center gap-3 min-w-0">
          {/* 移动端菜单按钮 */}
          {isMobile && (
            <Button
              isIconOnly
              variant="light"
              onPress={toggleMobileMenu}
              className="lg:hidden"
            >
              <MenuOutlined className="w-5 h-5" />
            </Button>
          )}
          <h1 className="app-topbar-brand text-foreground truncate">{appName}</h1>
        </div>

        <div className="flex items-center gap-4 shrink-0">
          <UserMenu username={username} onLogout={handleLogout} />
          <ThemeSwitch />
        </div>
      </header>

      <div className={`flex flex-1 ${isMobile ? 'min-h-0' : 'overflow-clip'}`}>
      {/* 移动端遮罩层 */}
      {isMobile && mobileMenuVisible && (
        <button type="button" aria-label="关闭菜单"
          className="fixed inset-0 backdrop-blur-sm bg-white/50 dark:bg-black/30 z-40"
          onClick={hideMobileMenu}
        />
      )}

      <aside className={`z-50 flex flex-col shrink-0 bg-white dark:bg-[#141414] ${isMobile
        ? `fixed top-0 left-0 h-dvh w-[200px] max-w-full transition-transform duration-300 ${mobileMenuVisible ? 'translate-x-0' : '-translate-x-full'}`
        : 'sticky top-3 w-[200px] max-h-[calc(100dvh-4.75rem)] mt-3 ml-3'}`}>
        <PanelNavigation isAdmin={isAdmin} singleTunnelEnabled={singleTunnelEnabled}
          lookingGlassEnabled={lookingGlassEnabled} onNavigate={handleMenuClick} />
      </aside>

      {/* 主内容区域 */}
      <main className={`flex-1 min-w-0 ${isMobile ? '' : 'admin-main'}`}>
        {children}
      </main>
      </div>
    </div>
  );
}
