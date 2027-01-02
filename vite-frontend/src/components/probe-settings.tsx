import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { tr } from '@/i18n';
import { maxIntervalMs, type ProbePreferences } from '@/utils/probe-preferences';

const icons = {
  settings: <><path fill="currentColor" stroke="none" fillRule="evenodd" d="M9.5 2h5l.6 2.6 1.8 1 2.6-.8 2.5 4.4-2 1.8v2l2 1.8-2.5 4.4-2.6-.8-1.8 1-.6 2.6h-5l-.6-2.6-1.8-1-2.6.8L2 14.8 4 13v-2L2 9.2l2.5-4.4 2.6.8 1.8-1zM12 8.5a3.5 3.5 0 100 7 3.5 3.5 0 000-7"/></>,
  cards: <path d="M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z"/>,
  table: <path d="M3 4h18v16H3zM3 9h18M3 14h18M10 4v16"/>,
  theme: <path d="M2 19h20M5 15a7 7 0 0114 0zM12 4v2M4 6l2 2m14-2-2 2"/>,
  user: <><circle cx="12" cy="8" r="3"/><path d="M5 19v-1q0-4 7-4t7 4v1z"/></>,
  clock: <><circle cx="12" cy="12" r="9"/><path d="M12 6v7l4 4"/></>,
  sort: <path d="M3 7h18M3 12h12M3 17h6"/>,
  check: <path d="m4 12 5 5L20 6" strokeLinecap="round" strokeLinejoin="round" />,
  discard: <path d="M5 5l14 14M19 5 5 19" strokeLinecap="round" />,
  clear: <path d="M2 7h13M6 5h5M4 7v12h9V7m3 3h6m-6 4h5m-5 4h3"/>,
};

export function ProbeIcon({ name }: { name: keyof typeof icons }) {
  return <svg aria-hidden="true" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">{icons[name]}</svg>;
}

export function ProbeDialog({ title, children, onClose, onConfirm, action, variant }: {
  title: string;
  children: ReactNode;
  onClose: () => void;
  onConfirm: (form: FormData) => void;
  action: string;
  variant?: 'reset' | 'interval';
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const discardRef = useRef<HTMLDialogElement>(null);
  const requestClose = () => {
    const inputs = ref.current!.querySelectorAll('input');
    if (Array.from(inputs).some(input => input.value !== input.defaultValue || input.validity.badInput)) {
      discardRef.current!.showModal();
      return;
    }
    onClose();
  };
  useLayoutEffect(() => {
    const dialog = ref.current!;
    const discard = discardRef.current;
    dialog.showModal();
    return () => { discard?.close(); dialog.close(); };
  }, []);
  return (
    <>
      <dialog ref={ref} className={`probe-dialog${variant ? ' probe-' + variant : ''}`} aria-labelledby="probe-dialog-title"
        aria-describedby="probe-dialog-body" onCancel={event => { event.preventDefault(); requestClose(); }}>
        <form onSubmit={event => { event.preventDefault(); onConfirm(new FormData(event.currentTarget)); }}>
          <h2 id="probe-dialog-title" tabIndex={variant === 'interval' ? -1 : undefined}>{title}</h2>
          <div id="probe-dialog-body">{children}</div>
          <footer>
            <button type="button" onClick={requestClose}>{tr("取消")}</button>
            <button type="submit">{action}</button>
          </footer>
        </form>
      </dialog>
      {variant !== 'reset' && (
        <dialog ref={discardRef} className="probe-dialog probe-discard" role="alertdialog"
          aria-labelledby="probe-discard-title" aria-describedby="probe-discard-body">
          <h2 id="probe-discard-title">{tr("放弃修改？")}</h2>
          <p id="probe-discard-body">{tr("未保存的修改将丢失。")}</p>
          <footer>
            <button type="button" onClick={() => discardRef.current?.close()}>{tr("继续编辑")}</button>
            <button type="button" className="probe-discard-action" onClick={onClose}>
              <ProbeIcon name="discard" />{tr("放弃修改")}
            </button>
          </footer>
        </dialog>
      )}
    </>
  );
}

interface SettingsProps {
  admin: boolean;
  dark: boolean;
  preferences: ProbePreferences;
  update: (changes: Partial<ProbePreferences>) => void;
  reset: () => void;
  sorting: boolean;
  toggleSort: () => void;
  closeDetail: () => void;
}

export function ProbeSettings({ admin, dark, preferences, update, reset, sorting, toggleSort, closeDetail }: SettingsProps) {
  const showIp = admin && !preferences.viewAsUser;
  const [open, setOpen] = useState(false);
  const [dialog, setDialog] = useState<'interval' | 'reset' | null>(null);
  const container = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const close = () => {
    setOpen(false);
    trigger.current?.focus({ preventScroll: true });
  };

  useEffect(() => {
    if (!open) return;
    const outside = (event: Event) => {
      if (!container.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', outside);
    document.addEventListener('focusin', outside);
    return () => {
      document.removeEventListener('pointerdown', outside);
      document.removeEventListener('focusin', outside);
    };
  }, [open]);

  const item = (icon: keyof typeof icons, label: string, handle: () => void) => (
    <button type="button" onClick={() => { close(); handle(); }}><ProbeIcon name={icon} />{label}</button>
  );

  return (
    <div className="probe-settings" ref={container} onKeyDown={event => {
      if (open && event.key === 'Escape') close();
    }}>
      <button type="button" className="probe-nav-action" ref={trigger} aria-expanded={open}
        onClick={() => { closeDetail(); setOpen(!open); }}>
        <ProbeIcon name="settings" />{tr("设置")}
      </button>
      {open && (
        <div className="probe-menu" role="group" aria-label={tr("设置")}>
          {item(preferences.cards ? 'table' : 'cards', preferences.cards ? tr("切换为表格视图") : tr("切换为卡片视图"),
            () => update({ cards: !preferences.cards }))}
          {item('theme', tr("切换深浅主题"), () => update({ theme: dark ? 'light' : 'dark' }))}
          {admin && item('user', preferences.viewAsUser ? tr("切换到管理员视角") : tr("切换到用户视角"),
            () => update({ viewAsUser: !preferences.viewAsUser }))}
          {item('clock', tr("刷新间隔设置"), () => setDialog('interval'))}
          <div className="probe-title-preference">
            <span id="probe-title-label">{tr("节点标题优先显示")}</span>
            <select aria-labelledby="probe-title-label" value={!showIp && preferences.title === 'ip' ? 'name' : preferences.title}
              onTouchEnd={event => {
                // 移动浏览器可能将框外的轻触吸附到下拉框，按实际触点判断是否允许展开。
                const touch = event.changedTouches[0];
                if (touch && document.elementFromPoint(touch.clientX, touch.clientY) !== event.currentTarget) {
                  event.preventDefault();
                }
              }}
              onChange={e => update({ title: e.target.value as ProbePreferences['title'] })}>
              {showIp && <option value="ip">{tr("出口 IP")}</option>}
              <option value="name">{tr("节点名称")}</option>
              <option value="note">{tr("机器备注")}</option>
            </select>
          </div>
          {item(sorting ? 'check' : 'sort', sorting ? tr("完成") : tr("进入排序模式"), toggleSort)}
          <hr />
          {item('clear', tr("清空本地偏好…"), () => setDialog('reset'))}
        </div>
      )}
      {dialog === 'interval' && (
        <ProbeDialog variant="interval" title={tr("刷新间隔设置")} action={tr("保存")} onClose={() => setDialog(null)}
          onConfirm={form => {
            update({ foregroundMs: Number(form.get('foregroundMs')), backgroundMs: Number(form.get('backgroundMs')) });
            setDialog(null);
          }}>
          <p>{tr("单位为毫秒，保存后立即生效。")}</p>
          {(['foregroundMs', 'backgroundMs'] as const).map(name => (
            <label key={name}>
              <span>{name === 'foregroundMs' ? tr("前台刷新间隔（毫秒）") : tr("后台刷新间隔（毫秒）")}</span>
              <input type="number" inputMode="numeric" name={name} defaultValue={preferences[name]}
                required min={1} max={maxIntervalMs} step={1} />
            </label>
          ))}
        </ProbeDialog>
      )}
      {dialog === 'reset' && (
        <ProbeDialog variant="reset" title={tr("清空此浏览器的探针偏好？")} action={tr("清空并恢复默认")}
          onClose={() => setDialog(null)} onConfirm={() => { reset(); setDialog(null); }}>
          <p>{tr("将删除当前站点在此浏览器保存的全部探针偏好：")}</p>
          <ul>
            <li>{tr("所有账号的组内排序、机器备注、本地出口 IP 与标题显示优先级")}</li>
            <li>{tr("主题、视图、视角与刷新间隔设置")}</li>
          </ul>
          <p>{tr("登录状态、主站配置和服务器数据不会受影响。此操作不可撤销，也不影响其他浏览器和设备。")}</p>
        </ProbeDialog>
      )}
    </div>
  );
}
