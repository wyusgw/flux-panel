import { localizeHeroUIControls } from "@/utils/localize-heroui";
import { locale } from "@/i18n";
import type { NavigateOptions } from "react-router-dom";
import * as React from "react";

import { HeroUIProvider } from "@heroui/system";
import { useHref, useNavigate } from "react-router-dom";
import { Toaster } from 'react-hot-toast';
import { ThemeProvider } from '@/components/theme-provider';
import { StyleThemeProvider } from '@/components/style-theme';
import { ErrorDialogHost } from '@/components/error-dialog';
import { ToastErrorIcon, ToastInfoIcon, ToastSuccessIcon } from '@/components/toast-icons';
import { I18nProvider } from "@react-aria/i18n";

declare module "@react-types/shared" {
  interface RouterConfig {
    routerOptions: NavigateOptions;
  }
}

export interface ProvidersProps {
  children: React.ReactNode;
}

export function Provider({ children }: ProvidersProps) {
  const navigate = useNavigate();
  React.useLayoutEffect(localizeHeroUIControls, []);

  return (
    <I18nProvider locale={locale}>
      <HeroUIProvider locale={locale} navigate={navigate} useHref={useHref}>
        <ThemeProvider>
          <StyleThemeProvider>
          {children}
          <ErrorDialogHost />
          <Toaster
            position="top-center"
            containerStyle={{ top: 'var(--toast-top, 14px)' }}
            toastOptions={{
              duration: 2000,
              className: 'app-toast',
              blank: { icon: <ToastInfoIcon /> },
              success: { icon: <ToastSuccessIcon compact /> },
              error: { icon: <ToastErrorIcon compact /> },
            }}
          />
          </StyleThemeProvider>
        </ThemeProvider>
      </HeroUIProvider>
    </I18nProvider>
  );
}
