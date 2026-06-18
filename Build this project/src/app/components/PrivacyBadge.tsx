import { useTheme } from './ThemeContext';
import type { RiskLevel } from './mockData';

interface PrivacyBadgeProps {
  level: RiskLevel;
  small?: boolean;
}

export function PrivacyBadge({ level, small = false }: PrivacyBadgeProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  type Cfg = { color: string; bg: string; border: string };

  const darkConfig: Record<RiskLevel, Cfg> = {
    HIGH:   { color: '#FF6B6B', bg: 'rgba(255,107,107,0.12)', border: 'rgba(255,107,107,0.35)' },
    MEDIUM: { color: '#FFD166', bg: 'rgba(255,209,102,0.12)', border: 'rgba(255,209,102,0.35)' },
    LOW:    { color: '#7CFFB2', bg: 'rgba(124,255,178,0.10)', border: 'rgba(124,255,178,0.28)' },
  };

  const lightConfig: Record<RiskLevel, Cfg> = {
    HIGH:   { color: '#D93838', bg: '#FFEBEB', border: '#D93838' },
    MEDIUM: { color: '#B88200', bg: '#FFF7E6', border: '#B88200' },
    LOW:    { color: '#1AA160', bg: '#E6F9F0', border: '#1AA160' },
  };

  const cfg = isLight ? lightConfig[level] : darkConfig[level];

  return (
    <span style={{
      display: 'inline-flex',
      alignItems: 'center',
      padding: small ? '2px 7px' : '3px 9px',
      borderRadius: isLight ? 99 : 4,
      background: cfg.bg,
      border: `1px solid ${cfg.border}`,
      color: cfg.color,
      fontSize: small ? 10 : 11,
      fontWeight: 700,
      letterSpacing: '0.08em',
      fontFamily: 'JetBrains Mono, monospace',
      lineHeight: 1.4,
      flexShrink: 0,
    }}>
      {level}
    </span>
  );
}
