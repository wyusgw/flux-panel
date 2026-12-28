import { LanguageSwitch } from "./language-switch";
import { tr } from "../i18n/index.ts";
import { useEffect, useState, type MouseEvent } from 'react';
import { flushSync } from 'react-dom';
import { useTheme } from '@heroui/use-theme';
import { StyleThemeToggle } from '@/components/style-theme';

const MANUAL_PREFERENCE_KEY = 'heroui-theme-manual';

export const ThemeSwitch = ({ className }: { className?: string }) => {
  const { theme, setTheme } = useTheme();
  const [mounted, setMounted] = useState(false);

  useEffect(() => {
    setMounted(true);
  }, []);

  const isDark = theme === 'dark';

  const toggleTheme = (event: MouseEvent<HTMLButtonElement>) => {
    const root = document.documentElement;
    if (root.classList.contains('theme-reveal')) return;
    try {
      localStorage.setItem(MANUAL_PREFERENCE_KEY, 'true');
    } catch (error) {
      // 忽略无法访问 localStorage 的情况
    }
    const nextTheme = root.classList.contains('dark') ? 'light' : 'dark';
    const applyTheme = () => {
      setTheme(nextTheme);
      root.style.colorScheme = nextTheme;
    };
    if (!document.startViewTransition || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      applyTheme();
      return;
    }

    const rect = event.currentTarget.getBoundingClientRect();
    const x = rect.left + rect.width / 2;
    const y = rect.top + rect.height / 2;
    const radius = Math.hypot(Math.max(x, window.innerWidth - x), Math.max(y, window.innerHeight - y));
    root.style.setProperty('--theme-origin', `${x}px ${y}px`);
    root.style.setProperty('--theme-radius', `${Math.ceil(radius)}px`);
    root.classList.add('theme-reveal');
    const transition = document.startViewTransition(() => flushSync(applyTheme));
    const cleanup = () => {
      root.classList.remove('theme-reveal');
      root.style.removeProperty('--theme-origin');
      root.style.removeProperty('--theme-radius');
    };
    void transition.finished.then(cleanup, cleanup);
  };

  if (!mounted) {
    return <div className={`w-8 h-8 ${className || ''}`} />;
  }

  return (
    <>
      <LanguageSwitch />
      <StyleThemeToggle className={className} />
    <button
      type="button"
      onClick={toggleTheme}
      className={`theme-toggle p-1.5 rounded-lg text-gray-500 hover:text-gray-700 dark:text-gray-200 dark:hover:text-gray-200 transition-colors active:bg-transparent ${className || ''}`}
      title={isDark ? tr("切换到浅色模式") : tr("切换到深色模式")}
      aria-label={tr("切换主题")}
    >
      {!isDark ? (
        <svg className="w-5 h-5" fill="currentColor" viewBox="0 0 20 20">
          <path d="M17.293 13.293A8 8 0 016.707 2.707a8.001 8.001 0 1010.586 10.586z" />
        </svg>
      ) : (
        <svg className="w-5 h-5" fill="currentColor" viewBox="0 0 20 20">
          <path fillRule="evenodd" d="M10 2a1 1 0 011 1v1a1 1 0 11-2 0V3a1 1 0 011-1zm4 8a4 4 0 11-8 0 4 4 0 018 0zm-.464 4.95l.707.707a1 1 0 001.414-1.414l-.707-.707a1 1 0 00-1.414 1.414zm2.12-10.607a1 1 0 010 1.414l-.706.707a1 1 0 11-1.414-1.414l.707-.707a1 1 0 011.414 0zM17 11a1 1 0 100-2h-1a1 1 0 100 2h1zm-7 4a1 1 0 011 1v1a1 1 0 11-2 0v-1a1 1 0 011-1zM5.05 6.464A1 1 0 106.465 5.05l-.708-.707a1 1 0 00-1.414 1.414l.707.707zm1.414 8.486l-.707.707a1 1 0 01-1.414-1.414l.707-.707a1 1 0 011.414 1.414zM4 11a1 1 0 100-2H3a1 1 0 000 2h1z" clipRule="evenodd" />
        </svg>
      )}
    </button>
    </>
  );
};
