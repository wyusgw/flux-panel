import { useEffect, useRef, useState } from "react";
import { useLocation } from "react-router-dom";
import { DownOutlined } from "@/components/ant-icons";
import { managementNavItems, primaryNavItems, type NavItem } from "@/config/nav-items";
import { canAccessPath, useMenuPermissions } from "@/utils/menu-permissions";

interface PanelNavigationProps {
  isAdmin: boolean;
  singleTunnelEnabled: boolean;
  lookingGlassEnabled: boolean;
  onNavigate: (path: string) => void;
}

export function PanelNavigation({ isAdmin, singleTunnelEnabled, lookingGlassEnabled, onNavigate }: PanelNavigationProps) {
  const { pathname } = useLocation();
  const { permissions } = useMenuPermissions();
  const [expanded, setExpanded] = useState(true);
  const navRef = useRef<HTMLElement>(null);
  const visible = (item: NavItem) =>
    (!item.adminOnly || isAdmin) &&
    (item.path !== "/single-tunnel" || singleTunnelEnabled) &&
    (item.path !== "/looking-glass" || lookingGlassEnabled) &&
    canAccessPath(item.path, permissions);
  const primary = primaryNavItems.filter(visible);
  const management = managementNavItems.filter(visible);

  useEffect(() => {
    if (managementNavItems.some(item => item.path === pathname)) setExpanded(true);
  }, [pathname]);

  useEffect(() => {
    const nav = navRef.current;
    if (!nav) return;
    const reveal = () => {
      const active = nav.querySelector<HTMLElement>('[aria-current="page"]');
      if (!active || (!expanded && active.closest(".nav-collapse"))) return;
      const bounds = nav.getBoundingClientRect();
      const row = active.getBoundingClientRect();
      if (row.bottom > bounds.bottom) nav.scrollTop += row.bottom - bounds.bottom + 4;
      else if (row.top < bounds.top) nav.scrollTop -= bounds.top - row.top + 4;
    };
    const observer = new ResizeObserver(reveal);
    observer.observe(nav);
    if (nav.firstElementChild) observer.observe(nav.firstElementChild);
    return () => observer.disconnect();
  }, [pathname, expanded, primary.length, management.length]);

  const renderItem = (item: NavItem) => (
    <li key={item.path}>
      <button type="button" onClick={() => onNavigate(item.path)}
        aria-current={pathname === item.path ? "page" : undefined}
        className={`panel-nav-item ${item.adminOnly ? "ps-12" : "ps-6"}`}>
        {item.icon}
        <span>{item.label}</span>
      </button>
    </li>
  );

  return (
    <nav ref={navRef} aria-label="主导航" className="flex-1 min-h-0 overflow-y-auto hide-scrollbar p-1">
      <ul className="grid gap-1">
        {primary.map(renderItem)}
        {management.length > 0 && (
          <li>
            <button type="button" onClick={() => setExpanded(value => !value)} aria-expanded={expanded}
              className="panel-nav-item mb-1 ps-6 justify-between">
              <span>管理</span>
              <DownOutlined stroke="currentColor" strokeWidth={80}
                className={`me-0.5 w-2 h-2 motion-safe:transition-transform motion-safe:duration-200 ${expanded ? "rotate-180" : ""}`} />
            </button>
            <div className={`nav-collapse -mx-1 px-1${expanded ? " is-open" : ""}`}>
              <ul className="grid gap-1 [&>li:first-child]:mt-1 [&>li:last-child]:mb-1">
                {management.map(renderItem)}
              </ul>
            </div>
          </li>
        )}
      </ul>
    </nav>
  );
}
