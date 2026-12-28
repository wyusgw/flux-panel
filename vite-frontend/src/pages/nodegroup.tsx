import { tr } from "../i18n/index.ts";
import { SimpleGroupPage } from "@/components/simple-group-page";
import {
  createNodeGroup,
  getNodeGroupList,
  updateNodeGroup,
  deleteNodeGroup,
  batchDeleteNodeGroups,
  reorderNodeGroups
} from "@/api";

export default function NodeGroupPage() {
  return (
    <SimpleGroupPage
      label={tr("节点组")}
      countLabel={tr("节点数量")}
      countKey="nodeCount"
      help={[
        tr("请在「设备组管理」中添加或编辑设备时选择节点组，同一节点可加入多个组。"),
        tr("删除节点组只会解除分组关系，设备与转发规则仍会保留。"),
      ]}
      api={{ list: getNodeGroupList, create: createNodeGroup, update: updateNodeGroup, remove: deleteNodeGroup, batchRemove: batchDeleteNodeGroups, reorder: reorderNodeGroups }}
    />
  );
}
