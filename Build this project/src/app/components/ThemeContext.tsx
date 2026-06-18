import { createContext, useContext, useState } from 'react';
import type { ReactNode } from 'react';

export type ThemeMode = 'dark' | 'light';

export interface ThemeTokens {
  mode: ThemeMode;
  bgKernel: string;
  bgPanel: string;
  bgPanelElevated: string;
  bgTerminal: string;
  bgInput: string;
  lineSubtle: string;
  lineDivider: string;
  textPrimary: string;
  textSecondary: string;
  textMuted: string;
  accentScan: string;
  accentSafe: string;
  accentWarn: string;
  accentDanger: string;
  accentInfo: string;
  // Gauges: NORMAL uses flat slate, THROTTLED switches to danger
  gaugeNormal: string;
  gaugeThrottle: string;
}

export const DARK: ThemeTokens = {
  mode: 'dark',
  bgKernel: '#07130F',
  bgPanel: '#0D1B14',
  bgPanelElevated: '#12241C',
  bgTerminal: '#0B1A13',
  bgInput: '#12241C',
  lineSubtle: '#244034',
  lineDivider: '#1a2e21',
  textPrimary: '#E8F8D8',
  textSecondary: '#A9C7AD',
  textMuted: '#4A7A5C',
  accentScan: '#B7FF4A',
  accentSafe: '#7CFFB2',
  accentWarn: '#FFD166',
  accentDanger: '#FF6B6B',
  accentInfo: '#B8F3FF',
  gaugeNormal: '#7CFFB2',
  gaugeThrottle: '#FF6B6B',
};

export const LIGHT: ThemeTokens = {
  mode: 'light',
  bgKernel: '#F4F6F5',
  bgPanel: '#FFFFFF',
  bgPanelElevated: '#EBF0EE',
  bgTerminal: '#F0F3F2',
  bgInput: '#EBF0EE',
  lineSubtle: '#D2DBD7',
  lineDivider: '#E4EBE8',
  textPrimary: '#16241F',
  textSecondary: '#61756C',
  textMuted: '#9AB0A8',
  accentScan: '#4A8B2C',
  accentSafe: '#1AA160',
  accentWarn: '#B88200',
  accentDanger: '#D93838',
  accentInfo: '#2A7B9B',
  gaugeNormal: '#61756C',
  gaugeThrottle: '#D93838',
};

interface ThemeContextValue {
  t: ThemeTokens;
  toggleTheme: () => void;
}

const ThemeContext = createContext<ThemeContextValue>({
  t: DARK,
  toggleTheme: () => {},
});

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [mode, setMode] = useState<ThemeMode>('dark');
  const t = mode === 'dark' ? DARK : LIGHT;
  return (
    <ThemeContext.Provider value={{ t, toggleTheme: () => setMode(m => m === 'dark' ? 'light' : 'dark') }}>
      {children}
    </ThemeContext.Provider>
  );
}

export function useTheme(): ThemeContextValue {
  return useContext(ThemeContext);
}
