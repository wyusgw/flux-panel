import { SimpleGroupPage } from "@/components/simple-group-page";
import {
  createNodeGroup,
  getNodeGroupNodes,
  getNodeGroupList,
  updateNodeGroup,
  deleteNodeGroup,
  batchDeleteNodeGroups,
  reorderNodeGroups
} from "@/api";

export default function NodeGroupPage() {
  return (
    <SimpleGroupPage
      label="节点组"
      countLabel="节点数量"
      countKey="nodeCount"
      loadNodes={getNodeGroupNodes}
      help={[
        '添加或编辑节点组时可选择多个节点，同一节点也可加入多个组。',
        '删除节点组只会解除分组关系，设备与转发规则仍会保留。',
      ]}
      api={{ list: getNodeGroupList, create: createNodeGroup, update: updateNodeGroup, remove: deleteNodeGroup, batchRemove: batchDeleteNodeGroups, reorder: reorderNodeGroups }}
    />
  );
}
