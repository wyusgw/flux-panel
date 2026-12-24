import toast from 'react-hot-toast';
import { copyText } from './clipboard';

export async function copyCommand(command: string, message: string, notify = toast.success) {
  const copied = await copyText(command);
  if (copied) {
    notify(message);
  } else {
    toast.error('复制失败，请手动复制');
  }
  return copied;
}

export function copyDockCommand(command: string, title: string) {
  return copyCommand(command, `对接命令复制成功: ${title}`, toast);
}
