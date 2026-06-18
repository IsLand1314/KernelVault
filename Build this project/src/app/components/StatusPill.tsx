import { useTheme } from './ThemeContext';

interface StatusPillProps {
  status: 'ready' | 'missing' | 'fallback' | 'error' | 'info';
  label: string;
  detail?: string;
  mono?: boolean;
}

const DARK_COLORS: Record<string, string> = {
  ready:    '#9BFF85',
  missing:  '#FFD166',
  fallback: '#FFD166',
  error:    '#FF6B6B',
  info:     '#B8F3FF',
};

export function StatusPill({ status, label, detail, mono = false }: StatusPillProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  const lightColors: Record<string, string> = {
    ready:    t.accentSafe,
    missing:  t.accentWarn,
    fallback: t.accentWarn,
    error:    t.accentDanger,
    info:     t.accentInfo,
  };

  const color = isLight ? lightColors[status] : DARK_COLORS[status];

  return (
    <div style={{
      background: t.bgTerminal,
      border: `1px solid ${t.lineSubtle}`,
      borderRadius: 8,
      padding: '6px 12px',
      display: 'inline-flex',
      alignItems: 'center',
      gap: 8,
    }}>
      <div style={{
        width: 7, height: 7, borderRadius: '50%',
        background: color,
        boxShadow: isLight ? 'none' : `0 0 6px ${color}`,
        flexShrink: 0,
      }} />
      <span style={{
        color,
        fontSize: 12,
        fontWeight: 600,
        letterSpacing: '0.04em',
        fontFamily: mono ? 'JetBrains Mono, monospace' : undefined,
        lineHeight: 1,
      }}>
        {label}
      </span>
      {detail && (
        <span style={{
          color: t.textSecondary,
          fontSize: 11,
          fontFamily: 'JetBrains Mono, monospace',
          opacity: 0.75,
          lineHeight: 1,
        }}>
          {detail}
        </span>
      )}
    </div>
  );
}
