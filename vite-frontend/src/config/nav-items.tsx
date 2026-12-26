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
    label: '主页',
    icon: navIcons['/dashboard']
  },
  {
    path: '/accountCenter',
    label: '个人中心',
    icon: navIcons['/accountCenter']
  },
  {
    path: '/forward',
    label: '转发规则',
    icon: navIcons['/forward']
  },
  {
    path: '/singletunnel',
    label: '单端隧道',
    icon: navIcons['/singletunnel']
  },
  {
    path: '/shop',
    label: '商城',
    icon: navIcons['/shop']
  },
  {
    path: '/orders',
    label: '我的订单',
    icon: navIcons['/orders']
  },
  {
    path: '/lookingglass',
    label: 'LookingGlass',
    icon: navIcons['/lookingglass']
  },
  {
    path: '/node',
    label: '节点状态',
    icon: navIcons['/node']
  }
];

export const managementNavItems: NavItem[] = [
  {
    path: '/admin/dashboard',
    label: '仪表盘',
    adminOnly: true,
    icon: navIcons['/admin/dashboard']
  },
  {
    path: '/config',
    label: '站点设置',
    adminOnly: true,
    icon: navIcons['/config']
  },
  {
    path: '/pushnotification',
    label: '推送通知',
    adminOnly: true,
    icon: navIcons['/pushnotification']
  },
  {
    path: '/user',
    label: '用户管理',
    adminOnly: true,
    icon: navIcons['/user']
  },
  {
    path: '/usergroup',
    label: '用户组管理',
    adminOnly: true,
    icon: navIcons['/usergroup']
  },
  {
    path: '/ordermanagement',
    label: '订单管理',
    adminOnly: true,
    icon: navIcons['/ordermanagement']
  },
  {
    path: '/package',
    label: '套餐管理',
    adminOnly: true,
    icon: navIcons['/package']
  },
  {
    path: '/redeemcode',
    label: '兑换码管理',
    adminOnly: true,
    icon: navIcons['/redeemcode']
  },
  {
    path: '/devicegroup',
    label: '设备组管理',
    adminOnly: true,
    icon: navIcons['/devicegroup']
  },
  {
    path: '/invitecode',
    label: '邀请记录',
    adminOnly: true,
    icon: navIcons['/invitecode']
  },
  {
    path: '/tunnel',
    label: '隧道管理',
    adminOnly: true,
    icon: navIcons['/tunnel']
  },
  {
    path: '/nodegroup',
    label: '节点组管理',
    adminOnly: true,
    icon: navIcons['/nodegroup']
  },
  {
    path: '/taskqueue',
    label: '队列监控',
    adminOnly: true,
    icon: navIcons['/taskqueue']
  }
];
