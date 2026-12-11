import { DeleteOutlined, EditOutlined, EyeInvisibleOutlined, EyeOutlined, LockOutlined, PlusOutlined, SearchOutlined, SettingOutlined, TagsOutlined, UserOutlined } from "@/components/ant-icons";
import * as React from "react";

import { IconSvgProps } from "@/types";

export const Logo: React.FC<IconSvgProps> = ({
  size = 36,
  height,
  ...props
}) => (
  <svg
    fill="none"
    height={size || height}
    viewBox="0 0 32 32"
    width={size || height}
    {...props}
  >
    <path
      clipRule="evenodd"
      d="M17.6482 10.1305L15.8785 7.02583L7.02979 22.5499H10.5278L17.6482 10.1305ZM19.8798 14.0457L18.11 17.1983L19.394 19.4511H16.8453L15.1056 22.5499H24.7272L19.8798 14.0457Z"
      fill="currentColor"
      fillRule="evenodd"
    />
  </svg>
);

export const MoonFilledIcon = ({
  size = 24,
  width,
  height,
  ...props
}: IconSvgProps) => (
  <svg
    aria-hidden="true"
    focusable="false"
    height={size || height}
    role="presentation"
    viewBox="0 0 24 24"
    width={size || width}
    {...props}
  >
    <path
      d="M21.53 15.93c-.16-.27-.61-.69-1.73-.49a8.46 8.46 0 01-1.88.13 8.409 8.409 0 01-5.91-2.82 8.068 8.068 0 01-1.44-8.66c.44-1.01.13-1.54-.09-1.76s-.77-.55-1.83-.11a10.318 10.318 0 00-6.32 10.21 10.475 10.475 0 007.04 8.99 10 10 0 002.89.55c.16.01.32.02.48.02a10.5 10.5 0 008.47-4.27c.67-.93.49-1.519.32-1.79z"
      fill="currentColor"
    />
  </svg>
);

export const SunFilledIcon = ({
  size = 24,
  width,
  height,
  ...props
}: IconSvgProps) => (
  <svg
    aria-hidden="true"
    focusable="false"
    height={size || height}
    role="presentation"
    viewBox="0 0 24 24"
    width={size || width}
    {...props}
  >
    <g fill="currentColor">
      <path d="M19 12a7 7 0 11-7-7 7 7 0 017 7z" />
      <path d="M12 22.96a.969.969 0 01-1-.96v-.08a1 1 0 012 0 1.038 1.038 0 01-1 1.04zm7.14-2.82a1.024 1.024 0 01-.71-.29l-.13-.13a1 1 0 011.41-1.41l.13.13a1 1 0 010 1.41.984.984 0 01-.7.29zm-14.28 0a1.024 1.024 0 01-.71-.29 1 1 0 010-1.41l.13-.13a1 1 0 011.41 1.41l-.13.13a1 1 0 01-.7.29zM22 13h-.08a1 1 0 010-2 1.038 1.038 0 011.04 1 .969.969 0 01-.96 1zM2.08 13H2a1 1 0 010-2 1.038 1.038 0 011.04 1 .969.969 0 01-.96 1zm16.93-7.01a1.024 1.024 0 01-.71-.29 1 1 0 010-1.41l.13-.13a1 1 0 011.41 1.41l-.13.13a.984.984 0 01-.7.29zm-14.02 0a1.024 1.024 0 01-.71-.29l-.13-.14a1 1 0 011.41-1.41l.13.13a1 1 0 010 1.41.97.97 0 01-.7.3zM12 3.04a.969.969 0 01-1-.96V2a1 1 0 012 0 1.038 1.038 0 01-1 1.04z" />
    </g>
  </svg>
);

export const SearchIcon = (props: IconSvgProps) => <SearchOutlined {...props} />;

export const PlusIcon = (props: IconSvgProps) => <PlusOutlined {...props} />;

export const EditIcon = (props: IconSvgProps) => <EditOutlined {...props} />;

export const DeleteIcon = (props: IconSvgProps) => <DeleteOutlined {...props} />;

export const UserIcon = (props: IconSvgProps) => <UserOutlined {...props} />;

export const TicketIcon = (props: IconSvgProps) => <TagsOutlined {...props} />;

export const LockIcon = (props: IconSvgProps) => <LockOutlined {...props} />;

export const EyeIcon = (props: IconSvgProps) => <EyeOutlined {...props} />;

export const EyeOffIcon = (props: IconSvgProps) => <EyeInvisibleOutlined {...props} />;

export const SettingsIcon = (props: IconSvgProps) => <SettingOutlined {...props} />;

export const NoDataIcon = ({ loading = false, ...props }: React.SVGProps<SVGSVGElement> & { loading?: boolean }) => (
  <svg aria-hidden="true" focusable="false" role="presentation" viewBox="0 0 64 41" fill="none" {...props}>
    <ellipse cx="32" cy="34" rx="32" ry="7" className="fill-default-100 dark:fill-[#272727]" />
    <path d="M55 13.760 44.850 2.260C44.370 1.470 43.660 1 42.910 1H21.090c-.750 0-1.460.470-1.950 1.260L9 13.760V23h46v-9.240Z" className="stroke-default-200 dark:stroke-[#434343]" />
    {loading && (
      <g transform="translate(32 9)">
        <g className="origin-center [transform-box:fill-box] fill-[#1677ff] motion-safe:animate-spin">
          <circle cx="-5.6" cy="-5.6" r="3.5" opacity=".85" />
          <circle cx="5.6" cy="-5.6" r="3.5" />
          <circle cx="5.6" cy="5.6" r="3.5" opacity=".7" />
          <circle cx="-5.6" cy="5.6" r="3.5" opacity=".55" />
        </g>
      </g>
    )}
    <path d="M41.610 16.930c0-1.600 1-2.930 2.230-2.930H55v18.140C55 34.260 53.680 36 52.050 36h-40.100C10.320 36 9 34.260 9 32.140V14h11.160c1.230 0 2.230 1.320 2.230 2.930v.020c0 1.600 1 2.900 2.240 2.900h14.750c1.230 0 2.230-1.310 2.230-2.910v-.010Z" className="fill-default-50 stroke-default-200 dark:fill-[#1d1d1d] dark:stroke-[#434343]" />
  </svg>
);
