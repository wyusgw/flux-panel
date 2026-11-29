/** 流量以字节计，按 1024 进位显示，和转发规则页一样最大到 GB */
export const formatFlow = (bytes?: number) => {
  const units = ['B', 'KB', 'MB', 'GB'];
  let value = bytes || 0;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${unit === 0 ? value : value.toFixed(2)} ${units[unit]}`;
};
