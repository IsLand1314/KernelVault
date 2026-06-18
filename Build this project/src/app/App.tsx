import { useState } from 'react';
import type { ReactNode } from 'react';
import { Home, Search, Archive, Shield, Sun, Moon } from 'lucide-react';
import { AnimatePresence, motion } from 'motion/react';
import { ThemeProvider, useTheme } from './components/ThemeContext';
import { OnboardingScreen } from './components/OnboardingScreen';
import { HomeTab } from './components/HomeTab';
import { SearchTab } from './components/SearchTab';
import { VaultTab } from './components/VaultTab';
import { GuardTab } from './components/GuardTab';
import { AssetDetail } from './components/AssetDetail';
import type { Asset } from './components/mockData';

type Tab = 'home' | 'search' | 'vault' | 'guard';

interface TabDef { key: Tab; label: string; icon: ReactNode }

function useTabs(): TabDef[] {
  return [
    { key: 'home', label: '内核总览', icon: <Home size={18} /> },
    { key: 'search', label: '语义搜索', icon: <Search size={18} /> },
    { key: 'vault', label: '保险箱', icon: <Archive size={18} /> },
    { key: 'guard', label: '防线', icon: <Shield size={18} /> },
  ];
}

function AppContent() {
  const { t, toggleTheme } = useTheme();
  const tabs = useTabs();
  const [onboarding, setOnboarding] = useState(true);
  const [activeTab, setActiveTab] = useState<Tab>('home');
  const [selectedAsset, setSelectedAsset] = useState<Asset | null>(null);

  const handleSelectAsset = (asset: Asset) => setSelectedAsset(asset);
  const handleCloseDetail = () => setSelectedAsset(null);

  const isLight = t.mode === 'light';

  const phoneWrapper = (children: ReactNode) => (
    <div style={{
      minHeight: '100vh',
      width: '100%',
      background: isLight ? '#E8EDEB' : '#030B07',
      display: 'flex',
      alignItems: 'center',
      justifyContent: 'center',
      transition: 'background 0.3s ease',
    }}>
      <div style={{
        width: '100%',
        maxWidth: 390,
        height: '100vh',
        maxHeight: 844,
        position: 'relative',
        overflow: 'hidden',
        background: t.bgKernel,
        transition: 'background 0.3s ease',
      }}>
        {children}
      </div>
    </div>
  );

  if (onboarding) {
    return phoneWrapper(
      <OnboardingScreen onGrant={() => setOnboarding(false)} />
    );
  }

  return phoneWrapper(
    <div style={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
      {/* Status bar */}
      <div style={{
        height: 44,
        background: t.bgKernel,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        padding: '0 16px 0 20px',
        flexShrink: 0,
        borderBottom: `1px solid ${t.lineDivider}`,
        transition: 'background 0.3s, border-color 0.3s',
      }}>
        <span style={{
          color: t.textSecondary,
          fontSize: 11,
          fontFamily: 'JetBrains Mono, monospace',
          letterSpacing: '0.05em',
        }}>
          KernelVault
        </span>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <div style={{
              width: 5, height: 5, borderRadius: '50%',
              background: t.accentSafe,
              boxShadow: isLight ? 'none' : `0 0 5px ${t.accentSafe}`,
              transition: 'box-shadow 0.3s',
            }} />
            <span style={{
              color: t.textMuted,
              fontSize: 10,
              fontFamily: 'JetBrains Mono, monospace',
              letterSpacing: '0.08em',
            }}>
              OFFLINE
            </span>
          </div>
          {/* Theme toggle */}
          <button
            onClick={toggleTheme}
            style={{
              background: 'none',
              border: `1px solid ${t.lineSubtle}`,
              borderRadius: 6,
              padding: '3px 6px',
              cursor: 'pointer',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              color: t.textSecondary,
              transition: 'border-color 0.2s, color 0.2s',
            }}
            title={isLight ? '切换黑夜模式' : '切换白天模式'}
          >
            {isLight
              ? <Moon size={13} />
              : <Sun size={13} />
            }
          </button>
        </div>
      </div>

      {/* Tab content */}
      <div style={{ flex: 1, position: 'relative', overflow: 'hidden' }}>
        <AnimatePresence mode="wait">
          <motion.div
            key={activeTab}
            initial={{ opacity: 0, x: 12 }}
            animate={{ opacity: 1, x: 0 }}
            exit={{ opacity: 0, x: -12 }}
            transition={{ duration: 0.18 }}
            style={{ position: 'absolute', inset: 0 }}
          >
            {activeTab === 'home' && <HomeTab onSelectAsset={handleSelectAsset} onGoToGuard={() => setActiveTab('guard')} />}
            {activeTab === 'search' && <SearchTab onSelectAsset={handleSelectAsset} />}
            {activeTab === 'vault' && <VaultTab onSelectAsset={handleSelectAsset} />}
            {activeTab === 'guard' && <GuardTab onSelectAsset={handleSelectAsset} />}
          </motion.div>
        </AnimatePresence>

        {/* Asset detail overlay */}
        <AnimatePresence>
          {selectedAsset && (
            <div style={{ position: 'absolute', inset: 0, zIndex: 50 }}>
              <AssetDetail asset={selectedAsset} onClose={handleCloseDetail} />
            </div>
          )}
        </AnimatePresence>
      </div>

      {/* Bottom tab bar */}
      <div style={{
        height: 64,
        background: t.bgPanel,
        borderTop: `1px solid ${t.lineSubtle}`,
        display: 'flex',
        alignItems: 'center',
        flexShrink: 0,
        transition: 'background 0.3s, border-color 0.3s',
      }}>
        {tabs.map(tab => {
          const isActive = tab.key === activeTab;
          const activeColor = isLight ? t.accentScan : '#B7FF4A';
          return (
            <button
              key={tab.key}
              onClick={() => setActiveTab(tab.key)}
              style={{
                flex: 1,
                height: '100%',
                background: 'none',
                border: 'none',
                cursor: 'pointer',
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                justifyContent: 'center',
                gap: 4,
                color: isActive ? activeColor : t.textSecondary,
                transition: 'color 0.15s',
                position: 'relative',
              }}
            >
              {isActive && (
                <motion.div
                  layoutId="tab-indicator"
                  style={{
                    position: 'absolute',
                    top: 0,
                    left: 0,
                    right: 0,
                    margin: '0 auto',
                    width: 28,
                    height: 2,
                    background: activeColor,
                    borderRadius: '0 0 2px 2px',
                  }}
                  transition={{ type: 'spring', stiffness: 400, damping: 30 }}
                />
              )}
              <div style={{ opacity: isActive ? 1 : 0.5 }}>{tab.icon}</div>
              <span style={{
                fontSize: 10,
                fontWeight: isActive ? 600 : 400,
                letterSpacing: '0.02em',
                opacity: isActive ? 1 : 0.5,
              }}>
                {tab.label}
              </span>
            </button>
          );
        })}
      </div>
    </div>
  );
}

export default function App() {
  return (
    <ThemeProvider>
      <AppContent />
    </ThemeProvider>
  );
}
