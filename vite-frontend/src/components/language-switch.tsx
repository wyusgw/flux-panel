import { Button } from "@heroui/button";
import { Dropdown, DropdownItem, DropdownMenu, DropdownTrigger } from "@/components/dropdown";
import { changeLanguage, languages, locale } from "@/i18n";

const labels = { en: "Language", "zh-CN": "语言", "zh-TW": "語言" };

export function LanguageSwitch() {
  return (
    <Dropdown
      placement="bottom-end"
      offset={4}
      classNames={{ content: "min-w-0 w-28 rounded-md p-0 shadow-lg dark:bg-[#252525]" }}
    >
      <DropdownTrigger>
        <Button
          isIconOnly
          disableRipple
          aria-label={labels[locale]}
          variant="light"
          className="theme-toggle language-trigger h-[38px] w-11 min-w-0 shrink-0 rounded border-0 text-gray-600 shadow-none !bg-transparent dark:text-gray-200"
        >
          <svg aria-hidden="true" width="20" height="12" viewBox="0 0 20 12" fill="currentColor">
            <path fillRule="evenodd" d="M0 1h9.5v10H0zM2 9h1.4l.45-1.4h1.8L6.1 9h1.4L5.45 3h-1.4zm2.2-2.5.55-1.8.55 1.8z" />
            <path fillRule="evenodd" d="M10.5 1H20v10h-9.5zM14.6 3h1.3v1h2.5v1.1h-1a7 7 0 0 1-1.3 2.2q.9.65 2.2 1l-.6 1.1a8 8 0 0 1-2.45-1.25A8 8 0 0 1 12.8 9.4l-.6-1.1q1.3-.35 2.2-1a7 7 0 0 1-1.3-2.2h-1V4h2.5zm-.25 2.1q.3.8.9 1.45.6-.65.9-1.45z" />
          </svg>
        </Button>
      </DropdownTrigger>
      <DropdownMenu
        aria-label={labels[locale]}
        className="w-full px-1 py-1"
        classNames={{ list: "gap-0" }}
        selectionMode="single"
        selectedKeys={[locale]}
        disallowEmptySelection
        hideSelectedIcon
        onAction={key => changeLanguage(String(key))}
        itemClasses={{
          base: "[&:focus:not(:hover)]:!bg-transparent h-[30px] rounded px-2.5 py-0 text-default-700 dark:text-[#c6c1ba] data-[selected=true]:!text-[#409eff]",
          title: "text-[13px] group-data-[selected=true]:font-semibold",
        }}
      >
        {Object.entries(languages).map(([code, label]) => (
          <DropdownItem key={code} textValue={label}><span lang={code}>{label}</span></DropdownItem>
        ))}
      </DropdownMenu>
    </Dropdown>
  );
}
