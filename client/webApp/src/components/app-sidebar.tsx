import { Briefcase, CalendarCheck, CalendarDays, Home, Network, Users as UsersIcon, Wallet } from 'lucide-react';
import { Link } from 'react-router-dom';
import AppLogo from '@/components/app-logo';
import { NavMain, type NavItem } from '@/components/nav-main';
import { NavUser } from '@/components/nav-user';
import { Sidebar, SidebarContent, SidebarFooter, SidebarHeader, SidebarMenu, SidebarMenuButton, SidebarMenuItem } from '@/components/ui/sidebar';
import { usePermissions } from '@/hooks/use-permissions';

export function AppSidebar() {
    const p = usePermissions();
    const me: NavItem[] = [
        { title: 'Inicio', to: '/', icon: Home },
        { title: 'Mis ausencias', to: '/me/leave', icon: CalendarDays },
        { title: 'Mis roles de pago', to: '/me/payslips', icon: Wallet },
    ];
    const hr: NavItem[] = [
        ...(p.leaveApprove ? [{ title: 'Aprobaciones', to: '/hr/approvals', icon: CalendarCheck }] : []),
        ...(p.employees ? [{ title: 'Colaboradores', to: '/hr/employees', icon: UsersIcon }] : []),
        ...(p.org ? [{ title: 'Estructura', to: '/hr/org', icon: Network }] : []),
        ...(p.payroll ? [{ title: 'Nómina', to: '/hr/payroll', icon: Briefcase }] : []),
    ];
    return (
        <Sidebar collapsible="icon" variant="sidebar">
            <SidebarHeader>
                <SidebarMenu>
                    <SidebarMenuItem>
                        <SidebarMenuButton size="lg" asChild>
                            <Link to="/">
                                <AppLogo />
                            </Link>
                        </SidebarMenuButton>
                    </SidebarMenuItem>
                </SidebarMenu>
            </SidebarHeader>
            <SidebarContent>
                <NavMain label="Mi espacio" items={me} />
                <NavMain label="Recursos humanos" items={hr} />
            </SidebarContent>
            <SidebarFooter><NavUser /></SidebarFooter>
        </Sidebar>
    );
}
