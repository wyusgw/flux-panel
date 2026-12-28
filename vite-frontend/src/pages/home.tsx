import { tr } from "../i18n/index.ts";
import { EmptyState } from "@/components/empty-state";
import { AnnouncementContent } from "@/components/announcement-content";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Accordion, AccordionItem } from "@heroui/accordion";
import { useEffect, useState } from "react";

import { getConfigByName, getBackendInfo } from "@/api";
import { PANEL_VERSION, getCachedConfigs } from "@/config/site";

interface SiteInfo {
  title: string;
  allow_register: boolean;
  allow_single_tunnel: boolean;
  allow_looking_glass: boolean;
}

interface BackendInfo {
  time: number;
  version: string;
}

export default function HomePage() {
  const [announcement, setAnnouncement] = useState('');
  const [announcementStatus, setAnnouncementStatus] = useState<'loading' | 'ready' | 'error'>('loading');
  const [siteInfo, setSiteInfo] = useState<SiteInfo | null>(null);
  const [backendInfo, setBackendInfo] = useState<BackendInfo | null>(null);

  const [backendError, setBackendError] = useState(false);

  const loadAnnouncement = async () => {
    setAnnouncementStatus('loading');
    try {
      const response = await getConfigByName('site_announcement');
      if (response.code === 0 || response.msg === '配置不存在') {
        setAnnouncement(response.data?.value || '');
        setAnnouncementStatus('ready');
      } else {
        setAnnouncementStatus('error');
      }
    } catch {
      setAnnouncementStatus('error');
    }
  };

  const loadBackendInfo = async () => {
    setBackendError(false);
    try {
      const response = await getBackendInfo();
      if (response.code === 0 && response.data) {
        setBackendInfo(response.data);
      } else {
        setBackendError(true);
      }
    } catch {
      setBackendError(true);
    }
  };

  useEffect(() => {
    const loadSiteInfo = async () => {
      try {
        const configs = await getCachedConfigs();
        setSiteInfo({
          title: configs.app_name || '',
          allow_register: configs.allow_register === 'true',
          allow_single_tunnel: configs.user_device_group_enabled === 'true',
          allow_looking_glass: configs.allow_looking_glass === 'true',
        });
      } catch (error) {
        console.error('获取站点信息失败:', error);
      }
    };

    loadAnnouncement();
    loadSiteInfo();
    loadBackendInfo();
    localStorage.setItem('e', '/dashboard');
  }, []);

  const emptyAnnouncement = announcementStatus !== 'error' && !announcement.trim();

  return (
    <div className="dashboard-home px-4 lg:px-6 py-5 lg:py-6">
      <section className="dashboard-panel bg-content1 flex flex-col gap-3.5 px-4 lg:px-6 pt-8 lg:pt-[52px] pb-6">
        <h1 className="lg:mb-2.5 text-xl font-semibold text-foreground">{tr("欢迎使用")}</h1>
        <p className="mb-2 text-xl font-semibold text-foreground">{tr("面板版本:")} {PANEL_VERSION}</p>

        <Card className="home-inner-card" shadow="none">
          <CardHeader className="px-6 py-3 min-h-14 border-b border-default-100">
            <h2 className="text-base font-semibold text-foreground">{tr("站点公告")}</h2>
          </CardHeader>
          <CardBody className={`px-6 py-6 ${emptyAnnouncement ? "[.h5-main_&]:min-h-7 [.h5-main_&]:p-0" : ""}`}>
            {announcementStatus === 'loading' ? null : announcementStatus === 'error' ? (
              <p role="alert">{tr("站点公告加载失败。")}<button className="text-primary" onClick={loadAnnouncement}>{tr("重试")}</button></p>
            ) : !emptyAnnouncement ? (
              <AnnouncementContent value={announcement} className="text-lg leading-7 text-foreground" />
            ) : (
              <EmptyState text={tr("暂无站点公告")} className="py-12 [.h5-main_&]:hidden" />
            )}
          </CardBody>
        </Card>

        <Accordion
          variant="bordered"
          selectionMode="multiple"
          className="home-inner-card home-accordion"
          itemClasses={{
            trigger: 'flex-row-reverse min-h-[46px] gap-3 px-4 py-3',
            title: 'text-sm',
            indicator: 'w-3 text-foreground -rotate-180 duration-[350ms] ease-in-out motion-reduce:transition-none',
            content: 'px-4 pt-0 pb-3',
          }}
        >
          <AccordionItem key="site-info" title={tr("站点信息")}>
            <pre className="text-xs font-mono text-default-600 bg-default-100 rounded-lg p-3 overflow-x-auto whitespace-pre-wrap break-all">
              {siteInfo ? JSON.stringify(siteInfo, null, 2) : null}
            </pre>
          </AccordionItem>
          <AccordionItem key="backend-info" title={tr("后端信息")}>
            {backendError ? (
              <p role="alert">{tr("后端信息加载失败。")}<button className="text-primary" onClick={loadBackendInfo}>{tr("重试")}</button></p>
            ) : (
              <pre className="text-xs font-mono text-default-600 bg-default-100 rounded-lg p-3 overflow-x-auto whitespace-pre-wrap break-all">
                {backendInfo ? JSON.stringify(backendInfo, null, 2) : null}
              </pre>
            )}
          </AccordionItem>
        </Accordion>
      </section>
    </div>
  );
}
