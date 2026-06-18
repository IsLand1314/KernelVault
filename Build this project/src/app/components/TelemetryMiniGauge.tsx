import type { ReactNode } from 'react';
import { useTheme } from './ThemeContext';

type Tone = 'safe' | 'warn' | 'danger' | 'info' | 'neutral';

interface TelemetryMiniGaugeProps {
  label: string;
  value: string;
  detail?: string;
  progress?: number; // 0-100
  tone?: Tone;
  unavailable?: boolean;
  icon?: ReactNode;
}

const DARK_DOT: Record<Tone, string> = {
  safe:    '#7CFFB2',
  warn:    '#FFD166',
  danger:  '#FF6B6B',
  info:    '#B8F3FF',
  neutral: '#6B8C7A',
};

const DARK_PROGRESS: Record<Tone, string> = {
  safe:    '#7CFFB2',
  warn:    '#FFD166',
  danger:  '#FF6B6B',
  info:    '#B8F3FF',
  neutral: '#4A6B58',
};

const DARK_BORDER: Record<Tone, string> = {
  safe:    'rgba(124,255,178,0.12)',
  warn:    'rgba(255,209,102,0.18)',
  danger:  'rgba(255,107,107,0.18)',
  info:    'rgba(184,243,255,0.12)',
  neutral: 'rgba(36,64,52,0.6)',
};

export function TelemetryMiniGauge({
  label,
  value,
  detail,
  progress,
  tone = 'neutral',
  unavailable = false,
  icon,
}: TelemetryMiniGaugeProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  // Light mode: all tones use gaugeNormal except danger uses gaugeThrottle
  const isDanger = tone === 'danger';
  const lightAccent = isDanger ? t.gaugeThrottle : t.gaugeNormal;

  const dotColor     = isLight ? (unavailable ? t.textMuted : lightAccent) : (unavailable ? '#3A5C48' : DARK_DOT[tone]);
  const progressColor = isLight ? lightAccent : DARK_PROGRESS[tone];
  const borderColor  = isLight ? t.lineSubtle : DARK_BORDER[tone];
  const valueColor   = isLight
    ? (unavailable ? t.textMuted : (isDanger ? t.accentDanger : t.textPrimary))
    : (unavailable ? '#3A5C48' : (tone === 'neutral' ? '#C8E8C0' : DARK_DOT[tone]));

  const displayValue  = unavailable ? '--' : value;
  const displayDetail = unavailable ? 'Limited by system' : detail;

  return (
    <div style={{
      background: t.bgTerminal,
      border: `1px solid ${borderColor}`,
      borderRadius: 8,
      padding: '10px 12px',
      display: 'flex',
      flexDirection: 'column',
      gap: 4,
      flex: 1,
      minWidth: 0,
    }}>
      {/* Label row */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 5 }}>
        <div style={{
          width: 5, height: 5, borderRadius: '50%',
          background: dotColor,
          boxShadow: isLight ? 'none' : (unavailable ? 'none' : `0 0 4px ${dotColor}`),
          flexShrink: 0,
        }} />
        {icon && (
          <span style={{ color: t.textMuted, display: 'flex', alignItems: 'center' }}>
            {icon}
          </span>
        )}
        <span style={{
          color: t.textMuted,
          fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace',
          fontWeight: 600,
          letterSpacing: '0.08em',
          textTransform: 'uppercase',
          lineHeight: 1,
          overflow: 'hidden',
          textOverflow: 'ellipsis',
          whiteSpace: 'nowrap',
        }}>
          {label}
        </span>
      </div>

      {/* Value */}
      <div style={{
        color: valueColor,
        fontSize: 16,
        fontFamily: 'JetBrains Mono, monospace',
        fontWeight: 700,
        lineHeight: 1,
        letterSpacing: '-0.02em',
      }}>
        {displayValue}
      </div>

      {/* Progress bar */}
      {progress !== undefined && !unavailable && (
        <div style={{
          height: 2,
          background: t.lineDivider,
          borderRadius: 1,
          overflow: 'hidden',
          marginTop: 2,
        }}>
          <div style={{
            height: '100%',
            width: `${Math.min(100, Math.max(0, progress))}%`,
            background: progressColor,
            borderRadius: 1,
            transition: 'width 0.6s ease',
            boxShadow: isLight ? 'none' : `0 0 4px ${progressColor}60`,
          }} />
        </div>
      )}

      {/* Detail */}
      {displayDetail && (
        <div style={{
          color: unavailable ? t.textMuted : t.textMuted,
          fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace',
          lineHeight: 1,
          marginTop: progress !== undefined ? 0 : 1,
          overflow: 'hidden',
          textOverflow: 'ellipsis',
          whiteSpace: 'nowrap',
          opacity: 0.7,
        }}>
          {displayDetail}
        </div>
      )}
    </div>
  );
}
