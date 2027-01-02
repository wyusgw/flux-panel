export interface GroupLabelSource {
  id: number;
  name?: string | null;
}

export function hasGroupName(name?: string | null): name is string {
  return !!name && /[^\s\u200b]/u.test(name);
}

// 未命名的分组只在显示时使用编号，编辑时仍使用原始名称。
export function groupLabel({ id, name }: GroupLabelSource): string {
  return hasGroupName(name) ? name : `#${id}`;
}

export function groupLabelWithId({ id, name }: GroupLabelSource): string {
  return hasGroupName(name) ? `${name} (#${id})` : `#${id}`;
}
