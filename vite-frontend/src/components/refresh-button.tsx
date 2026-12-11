import { SyncOutlined } from "@/components/ant-icons";
import { Button } from "@heroui/button";

interface RefreshButtonProps {
  onRefresh: () => Promise<unknown> | void;
  refreshing: boolean;
  onRefreshingChange: (refreshing: boolean) => void;
  isDisabled?: boolean;
  label?: string;
  className?: string;
}

const MIN_SPIN_MS = 700;

export default function RefreshButton({ onRefresh, refreshing, onRefreshingChange, isDisabled, label = "刷新", className }: RefreshButtonProps) {
  const handlePress = async () => {
    if (refreshing) return;
    onRefreshingChange(true);
    try {
      await Promise.all([Promise.resolve(onRefresh()), new Promise(resolve => setTimeout(resolve, MIN_SPIN_MS))]);
    } finally {
      onRefreshingChange(false);
    }
  };

  return (
    <Button
      size="sm"
      variant="bordered"
      className={className}
      isDisabled={isDisabled || refreshing}
      startContent={
        <SyncOutlined className="w-3.5 h-3.5 flex-shrink-0" />
      }
      onPress={handlePress}
    >
      {label}
    </Button>
  );
}
