import { resolveLayoutTier } from '../../shared/layoutPolicy.ts';
import React, { useEffect, useState } from 'react';
import { useAppState } from '../../context/AppStateContext.tsx';
import { useApp } from '../../context/AppContext.tsx';
import { ErrorState, LoadingState } from '../ui/Overlays.tsx';
import { DesktopSidebar } from './DesktopSidebar.tsx';
import { TopUtilityBar } from './TopUtilityBar.tsx';
import { MobileBottomNav } from './MobileBottomNav.tsx';
import { OperatorHelp } from './OperatorHelp.tsx';
import { SyncRecovery } from './SyncRecovery.tsx';
import { GlobalSearchModal } from './GlobalSearchModal.tsx';
import { DashboardModule } from '../../modules/dashboard/DashboardModule.tsx';
import { PosModule } from '../../modules/pos/PosModule.tsx';
import { PrintJobsModule } from '../../modules/jobs/PrintJobsModule.tsx';
import { ServicesModule } from '../../modules/services/ServicesModule.tsx';
import { InventoryModule } from '../../modules/inventory/InventoryModule.tsx';
import { CustomersModule } from '../../modules/customers/CustomersModule.tsx';
import { ExpensesReportsModule } from '../../modules/finance/ExpensesReportsModule.tsx';
import { ShiftsModule } from '../../modules/shifts/ShiftsModule.tsx';
import { DevicesModule } from '../../modules/devices/DevicesModule.tsx';
import { BusinessSetup } from '../../modules/settings/BusinessSetup.tsx';
import { SettingsModule } from '../../modules/settings/SettingsModule.tsx';

export const AppShell: React.FC = () => {
  const { settings } = useAppState();
  const {
    activeModule,
    session,
    setActiveModule,
    platformPreview,
    fullScreenCashier,
    setIsLocked,
    loadingData,
    dataError,
    categories,
    services,
    refreshBootstrap,
    refreshSyncQueue,
    toasts,
    dismissToast,
  } = useApp();

  const [setupOpen, setSetupOpen] = useState(false);
  const [moreSheetOpen, setMoreSheetOpen] = useState(false);
  const [searchOpen, setSearchOpen] = useState(false);
  const [workspace, setWorkspace] = useState<'suppliers' | 'recovery' | 'help' | null>(null);
  const canManageSuppliers = session?.user.role === 'admin' || session?.user.role === 'manager';
  const navigate = (m: Parameters<typeof setActiveModule>[0]) => {
    setWorkspace(null);
    setActiveModule(m);
  };
  const openRecovery = () => { setWorkspace('recovery'); void refreshSyncQueue(); };
  const [windowWidth, setWindowWidth] = useState(
    typeof window !== 'undefined' ? window.innerWidth : 1280,
  );

  useEffect(() => {
    const onResize = () => setWindowWidth(window.innerWidth);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        if (!searchOpen && document.querySelector('[aria-modal="true"]')) return;
        setSearchOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [searchOpen]);

  const layoutTier = resolveLayoutTier(windowWidth, platformPreview);
  const cashierFocus = fullScreenCashier && layoutTier === 'desktop' && activeModule === 'pos';

  const visibleModules = settings.moduleOrder.filter(
    (m) => !settings.hiddenModules.includes(m),
  );

  const renderModule = () => {
    if (loadingData && categories.length === 0 && services.length === 0) {
      return <LoadingState rows={6} />;
    }
    if (dataError) {
      return <ErrorState message={dataError} onRetry={() => void refreshBootstrap()} />;
    }
    switch (activeModule) {
      case 'dashboard':
        return <DashboardModule />;
      case 'pos':
        return <PosModule layoutTier={layoutTier} />;
      case 'jobs':
        return <PrintJobsModule />;
      case 'services':
        return <ServicesModule />;
      case 'inventory':
        return <InventoryModule supplierWorkspace={canManageSuppliers && workspace === 'suppliers'} onCloseSupplierWorkspace={() => setWorkspace(null)} />;
      case 'customers':
        return <CustomersModule />;
      case 'finance':
        return <ExpensesReportsModule />;
      case 'shifts':
        return <ShiftsModule />;
      case 'devices':
        return <DevicesModule />;
      case 'settings':
        return <SettingsModule />;
      default:
        return <PosModule layoutTier={layoutTier} />;
    }
  };

  const previewFrameStyle: React.CSSProperties =
    platformPreview === 'mobile'
      ? {
          maxWidth: '412px',
          margin: '0 auto',
          borderLeft: '1px solid var(--pos-border)',
          borderRight: '1px solid var(--pos-border)',
        }
      : platformPreview === 'tablet'
        ? {
            maxWidth: '900px',
            margin: '0 auto',
            borderLeft: '1px solid var(--pos-border)',
            borderRight: '1px solid var(--pos-border)',
          }
        : {};

  const showSidebar = !cashierFocus && layoutTier !== 'mobile';

  return (
    <div
      style={previewFrameStyle}
      data-layout-tier={layoutTier}
      className="min-h-dvh h-dvh flex bg-[var(--pos-bg)] text-[var(--pos-text)] overflow-hidden relative"
    >
      {showSidebar && (
        <DesktopSidebar
          layoutTier={layoutTier}
          visibleModules={visibleModules}
          activeModule={activeModule}
          onSelectModule={navigate}
          onLockTerminal={() => setIsLocked(true)}
          onOpenSuppliers={canManageSuppliers && visibleModules.includes('inventory') ? () => { setActiveModule('inventory'); setWorkspace('suppliers'); } : undefined}
          onOpenRecovery={openRecovery}
          onOpenHelp={() => setWorkspace('help')}
        />
      )}

      <div className="flex-1 min-w-0 flex flex-col h-full">
        <TopUtilityBar
          layoutTier={layoutTier}
          windowWidth={windowWidth}
          activeModule={activeModule}
          onOpenSearch={() => setSearchOpen(true)}
          onOpenDevices={() => navigate('devices')}
        />

        <main
          className={`flex-1 min-h-0 overflow-y-auto p-3 sm:p-5 ${
            layoutTier === 'mobile' ? activeModule === 'pos' ? 'pos-mobile-content pos-mobile-checkout' : 'pos-mobile-content' : ''
          }`}
        >
          {!loadingData && !dataError && (session?.user.role === 'admin' || session?.user.role === 'manager') && (!String(settings.branding.businessName ?? '').trim() || !String(settings.branding.address ?? '').trim()) && !setupOpen && (
            <section aria-label="Business setup" className="mb-3 rounded-lg border border-amber-400 bg-[var(--pos-surface)] p-3 text-sm">
              <p className="font-semibold">Complete your business profile</p>
              <p className="mt-1 text-[var(--pos-text-muted)]">Start with your shop name and address. Then open Services & Pricing to add your first service.</p>
              <button type="button" onClick={() => setSetupOpen(true)} className="mt-2 rounded-md bg-[var(--pos-primary)] px-3 py-2 text-white">Configure business profile</button>
            </section>
          )}
          {setupOpen && !loadingData && !dataError && (session?.user.role === 'admin' || session?.user.role === 'manager') && <BusinessSetup onClose={() => setSetupOpen(false)} />}
          {renderModule()}
        </main>
      </div>

      {layoutTier === 'mobile' && !cashierFocus && (
        <MobileBottomNav
          visibleModules={visibleModules}
          activeModule={activeModule}
          moreSheetOpen={moreSheetOpen}
          onSetMoreSheetOpen={setMoreSheetOpen}
          onSelectModule={navigate}
          onLockTerminal={() => setIsLocked(true)}
        />
      )}

      {workspace === 'recovery' && <SyncRecovery onClose={() => setWorkspace(null)} />}
      {workspace === 'help' && <OperatorHelp module={activeModule} onClose={() => setWorkspace(null)} />}

      <GlobalSearchModal
        open={searchOpen}
        onClose={() => setSearchOpen(false)}
        onNavigate={navigate}
      />

      <div aria-live="polite" aria-relevant="additions" className="fixed top-16 right-4 z-50 space-y-2 w-[calc(100%-2rem)] max-w-xs pointer-events-none">
          {toasts.map((t) => (
            <button
              type="button"
              aria-label={`Dismiss message: ${t.text}`}
              key={t.id}
              onClick={() => dismissToast(t.id)}
              style={{ borderRadius: 'var(--pos-radius)' }}
              className={`pointer-events-auto block w-full text-left break-words px-3.5 py-2.5 shadow-lg border text-xs font-medium cursor-pointer ${
                t.tone === 'error'
                  ? 'bg-[#DC2626] text-white border-[#B91C1C]'
                  : t.tone === 'success'
                    ? 'bg-[#15803D] text-white border-[#15803D]'
                    : 'bg-[var(--pos-nav-bg)] text-white border-white/15'
              }`}
            >
              {t.text}
            </button>
          ))}
      </div>
    </div>
  );
};
