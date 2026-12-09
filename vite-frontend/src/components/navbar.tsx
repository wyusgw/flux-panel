import { Link } from "@heroui/link";
import {
  Navbar as HeroUINavbar,
  NavbarBrand,
  NavbarContent,
} from "@heroui/navbar";
import { useNavigate } from "react-router-dom";

import { GuestMenu } from "@/components/user-menu";
import { ThemeSwitch } from "@/components/theme-switch";
import { useSiteName } from "@/config/site";

export const Navbar = () => {
  const navigate = useNavigate();
  const appName = useSiteName();

  return (
    <>
      <HeroUINavbar maxWidth="full" position="sticky" height="64px" isBlurred={false} className="app-topbar shrink-0" classNames={{ wrapper: 'px-4 sm:px-6' }}>
        <NavbarContent className="basis-1/5 sm:basis-full" justify="start">
          <NavbarBrand className="gap-2 max-w-fit">
            <Link
              className="flex justify-start items-center gap-2 max-w-[200px] sm:max-w-none"
              color="foreground"
              href="/"
            >
              <p className="app-topbar-brand text-inherit truncate">{appName}</p>
            </Link>
          </NavbarBrand>
        </NavbarContent>

        <NavbarContent className="basis-1/5 sm:basis-full" justify="end">
          {!localStorage.getItem('token') && <GuestMenu onLogin={() => navigate('/')} />}
          <ThemeSwitch />
        </NavbarContent>
      </HeroUINavbar>
    </>
  );
};
