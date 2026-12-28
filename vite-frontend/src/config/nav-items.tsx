import { tr } from "../i18n/index.ts";
import React from 'react';
import { navIcons } from '@/config/nav-icons';

export interface NavItem {
  path: string;
  label: string;
  icon: React.ReactNode;
  adminOnly?: boolean;
}

// 桌面侧栏与移动端抽屉共用同一显示顺序。
export const primaryNavItems: NavItem[] = [
  {
    path: '/dashboard',
    label: tr("主页"),
    icon: navIcons['/dashboard']
  },
  {
    path: '/accountCenter',
    label: tr("个人中心"),
    icon: navIcons['/accountCenter']
  },
  {
    path: '/forward',
    label: tr("转发规则"),
    icon: navIcons['/forward']
  },
  {
    path: '/singletunnel',
    label: tr("单端隧道"),
    icon: navIcons['/singletunnel']
  },
  {
    path: '/shop',
    label: tr("商城"),
    icon: navIcons['/shop']
  },
  {
    path: '/orders',
    label: tr("我的订单"),
    icon: navIcons['/orders']
  },
  {
    path: '/lookingglass',
    label: 'LookingGlass',
    icon: navIcons['/lookingglass']
  },
  {
    path: '/node',
    label: tr("节点状态"),
    icon: navIcons['/node']
  }
];

export const managementNavItems: NavItem[] = [
  {
    path: '/admin/dashboard',
    label: tr("仪表盘"),
    adminOnly: true,
    icon: navIcons['/admin/dashboard']
  },
  {
    path: '/config',
    label: tr("站点设置"),
    adminOnly: true,
    icon: navIcons['/config']
  },
  {
    path: '/pushnotification',
    label: tr("推送通知"),
    adminOnly: true,
    icon: navIcons['/pushnotification']
  },
  {
    path: '/user',
    label: tr("用户管理"),
    adminOnly: true,
    icon: navIcons['/user']
  },
  {
    path: '/usergroup',
    label: tr("用户组管理"),
    adminOnly: true,
    icon: navIcons['/usergroup']
  },
  {
    path: '/ordermanagement',
    label: tr("订单管理"),
    adminOnly: true,
    icon: navIcons['/ordermanagement']
  },
  {
    path: '/package',
    label: tr("套餐管理"),
    adminOnly: true,
    icon: navIcons['/package']
  },
  {
    path: '/redeemcode',
    label: tr("兑换码管理"),
    adminOnly: true,
    icon: navIcons['/redeemcode']
  },
  {
    path: '/devicegroup',
    label: tr("设备组管理"),
    adminOnly: true,
    icon: navIcons['/devicegroup']
  },
  {
    path: '/invitecode',
    label: tr("邀请记录"),
    adminOnly: true,
    icon: navIcons['/invitecode']
  },
  {
    path: '/tunnel',
    label: tr("隧道管理"),
    adminOnly: true,
    icon: navIcons['/tunnel']
  },
  {
    path: '/nodegroup',
    label: tr("节点组管理"),
    adminOnly: true,
    icon: navIcons['/nodegroup']
  },
  {
    path: '/taskqueue',
    label: tr("队列监控"),
    adminOnly: true,
    icon: navIcons['/taskqueue']
  }
];
